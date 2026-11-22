package app.munin.core.ai.ondevice

import app.munin.core.routing.EngineAvailability
import com.google.firebase.ai.ondevice.interop.GenerativeModel
import com.google.firebase.ai.ondevice.interop.OnDeviceModelStatusInterop
import com.google.mlkit.genai.common.GenAiException
import kotlinx.coroutines.CancellationException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * Gemini Nano through Google's own Firebase AI Logic implementation, which wraps the ML Kit Prompt API
 * and AICore. Everything else about the model passes straight through; this adds what the bridge needs
 * to choose it: whether it is usable now, and what its failures mean.
 */
internal class NanoEngine(
    private val model: GenerativeModel,
    private val quota: NanoQuotaTracker,
    private val enabled: () -> Boolean,
) : SlotEngine,
    GenerativeModel by model {
    override val kind: EngineKind = EngineKind.NANO

    /** The Prompt API takes at most one image per request. */
    override val maxImages: Int = 1

    @Volatile private var cachedModelId: String? = null

    override suspend fun availability(): EngineAvailability =
        when {
            !enabled() -> EngineAvailability.ABSENT
            quota.isExhausted -> EngineAvailability.EXHAUSTED
            else ->
                try {
                    when (model.checkStatus()) {
                        OnDeviceModelStatusInterop.AVAILABLE -> EngineAvailability.READY
                        OnDeviceModelStatusInterop.DOWNLOADING -> EngineAvailability.DOWNLOADING
                        else -> EngineAvailability.ABSENT
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A phone without AICore can fail the status call itself. That is simply "no Nano".
                    EngineAvailability.ABSENT
                }
        }

    /** Read once. Failing to read a name must never cost an answer the model already produced. */
    override suspend fun modelId(): String =
        cachedModelId ?: try {
            "$MODEL_ID:${model.getBaseModelName()}".also { cachedModelId = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MODEL_ID
        }

    override fun classify(failure: Throwable): AttemptOutcome = NanoFailures.classify(failure)

    override fun onQuotaExhausted() = quota.markExhausted()

    private companion object {
        const val MODEL_ID = "gemini-nano"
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
