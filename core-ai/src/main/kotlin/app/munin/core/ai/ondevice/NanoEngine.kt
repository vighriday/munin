package app.munin.core.ai.ondevice

import app.munin.core.routing.EngineAvailability
import app.munin.core.routing.GeminiNanoModel
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceGenerativeModelFactory
import com.google.firebase.ai.ondevice.interop.GenerationConfig
import com.google.firebase.ai.ondevice.interop.GenerativeModel
import com.google.firebase.ai.ondevice.interop.ModelConfig
import com.google.firebase.ai.ondevice.interop.ModelPreference
import com.google.firebase.ai.ondevice.interop.ModelReleaseStage
import com.google.firebase.ai.ondevice.interop.OnDeviceModelStatusInterop
import com.google.mlkit.genai.common.GenAiException
import kotlinx.coroutines.CancellationException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * One configuration of Gemini Nano, through Google's own Firebase AI Logic implementation, which wraps
 * the ML Kit Prompt API and AICore. Everything else about the model passes straight through; this adds
 * what the bridge needs to choose it: whether it is usable now, and what its failures mean.
 */
internal class NanoEngine(
    private val model: GenerativeModel,
    private val quota: NanoQuotaTracker,
    private val enabled: () -> Boolean,
    override val kind: EngineKind = EngineKind.NANO_STABLE,
) : SlotEngine,
    GenerativeModel by model {
    /** The Prompt API takes at most one image per request. */
    override val maxImages: Int = 1

    /** This configuration's state, read from AICore. A phone without AICore simply has no Nano. */
    suspend fun status(): NanoStatus =
        when {
            !enabled() -> NanoStatus.UNAVAILABLE
            quota.isExhausted -> NanoStatus.EXHAUSTED
            else ->
                try {
                    when (model.checkStatus()) {
                        OnDeviceModelStatusInterop.AVAILABLE -> NanoStatus.READY
                        OnDeviceModelStatusInterop.DOWNLOADING -> NanoStatus.DOWNLOADING
                        OnDeviceModelStatusInterop.DOWNLOADABLE -> NanoStatus.DOWNLOADABLE
                        else -> NanoStatus.UNAVAILABLE
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    NanoStatus.UNAVAILABLE
                }
        }

    override suspend fun availability(): EngineAvailability = status().availability

    /**
     * The model AICore runs for this configuration, read each time because AICore can change it while
     * the app is running. Failing to read a name must never cost an answer the model already produced,
     * and an unread name is recorded as plain Gemini Nano.
     */
    override suspend fun modelId(): String =
        try {
            GeminiNanoModel.idFor(model.getBaseModelName())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            GeminiNanoModel.UNIDENTIFIED_ID
        }

    override fun classify(failure: Throwable): AttemptOutcome = NanoFailures.classify(failure)

    override fun onQuotaExhausted() = quota.markExhausted()
}

/** What a Nano status means to the router. Only a model that can answer now counts as usable. */
internal val NanoStatus.availability: EngineAvailability
    get() =
        when (this) {
            NanoStatus.READY -> EngineAvailability.READY
            NanoStatus.DOWNLOADING -> EngineAvailability.DOWNLOADING
            NanoStatus.EXHAUSTED -> EngineAvailability.EXHAUSTED
            NanoStatus.DOWNLOADABLE, NanoStatus.UNAVAILABLE -> EngineAvailability.ABSENT
        }

/** One configuration of Gemini Nano to ask AICore for. */
internal class NanoRung(
    val kind: EngineKind,
    val config: GenerationConfig,
)

/** Where Gemini Nano stands across its configurations. */
internal class NanoLadderState(
    /** What to report for the phone's Nano, preferring Nano 4. */
    val status: NanoStatus,
    /** What the router should count on right now, whichever configuration provides it. */
    val availability: EngineAvailability,
    /** The best configuration that can be fetched, if any. */
    val downloadTarget: NanoEngine?,
)

/**
 * Gemini Nano's configurations, best first: Nano 4 Full, Nano 4 Fast, then the stable model, which is
 * the revert Google's documentation asks for when a preview configuration isn't available. All of them
 * share one quota, because AICore counts it per app.
 */
internal class NanoLadder(
    private val component: () -> FirebaseAIOnDeviceGenerativeModelFactory?,
    private val quota: NanoQuotaTracker,
    private val enabled: () -> Boolean,
) {
    private val engines = ConcurrentHashMap<EngineKind, NanoEngine>()

    /**
     * The configurations for [requested], best first. A request for one of them starts there, and any
     * other request gets the whole ladder. Cheap after the first call, because the SDK builds a model
     * twice per handle.
     */
    fun engines(requested: GenerationConfig? = null): List<NanoEngine> {
        val factory = component() ?: return emptyList()
        val rungs = RUNGS.dropWhile { requested != null && it.config != requested }.ifEmpty { RUNGS }
        return rungs.map { rung ->
            engines.getOrPut(rung.kind) {
                NanoEngine(factory.newGenerativeModel(rung.config), quota, enabled, rung.kind)
            }
        }
    }

    suspend fun state(): NanoLadderState {
        val engines = engines()
        val statuses = engines.map { it.status() }
        return NanoLadderState(
            status = reportedStatus(engines, statuses),
            availability = bestAvailability(statuses),
            downloadTarget = engines.getOrNull(statuses.indexOf(NanoStatus.DOWNLOADABLE)),
        )
    }

    /**
     * A ready preview model is the answer. Otherwise the best configuration that exists speaks, so a
     * phone running the stable model while Nano 4 can be fetched reports the download that gets it.
     */
    private fun reportedStatus(
        engines: List<NanoEngine>,
        statuses: List<NanoStatus>,
    ): NanoStatus {
        val previewReady =
            engines.indices.any { engines[it].kind != EngineKind.NANO_STABLE && statuses[it] == NanoStatus.READY }
        if (previewReady) return NanoStatus.READY
        return statuses.firstOrNull { it != NanoStatus.UNAVAILABLE } ?: NanoStatus.UNAVAILABLE
    }

    private fun bestAvailability(statuses: List<NanoStatus>): EngineAvailability {
        val availabilities = statuses.map { it.availability }
        return AVAILABILITY_PREFERENCE.firstOrNull { it in availabilities } ?: EngineAvailability.ABSENT
    }

    internal companion object {
        /** What every Munin on-device handle asks for: Gemini Nano 4 Full. */
        val PREFERRED_CONFIG = GenerationConfig(ModelConfig(ModelReleaseStage.PREVIEW, ModelPreference.FULL))

        val RUNGS =
            listOf(
                NanoRung(EngineKind.NANO_PREVIEW_FULL, PREFERRED_CONFIG),
                NanoRung(
                    EngineKind.NANO_PREVIEW_FAST,
                    GenerationConfig(ModelConfig(ModelReleaseStage.PREVIEW, ModelPreference.FAST)),
                ),
                NanoRung(
                    EngineKind.NANO_STABLE,
                    GenerationConfig(ModelConfig(ModelReleaseStage.STABLE, ModelPreference.FULL)),
                ),
            )

        private val AVAILABILITY_PREFERENCE =
            listOf(EngineAvailability.READY, EngineAvailability.DOWNLOADING, EngineAvailability.EXHAUSTED)
    }
}

/**
 * Reads the AICore error code behind a failure. Firebase's wrapper keeps the original exception as the
 * cause, so the code survives even where the wrapper reports a generic error.
 */
internal object NanoFailures {
    private const val MAX_CAUSE_DEPTH = 8

    fun classify(failure: Throwable): AttemptOutcome {
        val code =
            generateSequence(failure) { it.cause }
                .take(MAX_CAUSE_DEPTH)
                .filterIsInstance<GenAiException>()
                .firstOrNull()
                ?.errorCode
        return when (code) {
            GenAiException.ErrorCode.BUSY -> AttemptOutcome.BUSY
            GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> AttemptOutcome.QUOTA_EXHAUSTED
            GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> AttemptOutcome.BLOCKED_IN_BACKGROUND
            GenAiException.ErrorCode.NOT_AVAILABLE,
            GenAiException.ErrorCode.NOT_SUPPORTED,
            GenAiException.ErrorCode.AICORE_INCOMPATIBLE,
            GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE,
            -> AttemptOutcome.UNAVAILABLE

            else -> AttemptOutcome.FAILED
        }
    }
}

/**
 * Remembers that AICore refused Munin for its daily quota, so the bridge stops asking until the next
 * local midnight. Held in memory: after a restart, one refused call sets it again.
 */
internal class NanoQuotaTracker(
    private val clock: Clock,
) {
    @Volatile private var exhaustedUntil: Instant? = null

    val isExhausted: Boolean
        get() = exhaustedUntil?.let { clock.instant().isBefore(it) } ?: false

    fun markExhausted() {
        exhaustedUntil = LocalDate.now(clock).plusDays(1).atStartOfDay(clock.zone).toInstant()
    }
}
