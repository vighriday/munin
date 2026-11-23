package app.munin.core.ai.inference

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.munin.core.ai.firebase.AiRemoteValues
import app.munin.core.ai.ondevice.AttemptOutcome
import app.munin.core.ai.ondevice.EngineAttempt
import app.munin.core.ai.ondevice.EngineKind
import app.munin.core.ai.ondevice.RoutingContext
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.model.SensitivityCategory
import app.munin.core.routing.AiLedger
import app.munin.core.routing.DeviceState
import app.munin.core.routing.EngineAvailability
import app.munin.core.routing.LedgerEntry
import app.munin.core.routing.LedgerFinish
import app.munin.core.routing.PrivacyMode
import app.munin.core.routing.TextSensitivity
import com.google.firebase.ai.type.JsonSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Instant

internal const val NANO_4_FULL = "gemini-nano:nano-v4-full"

/** The prompts every test runs with: the real shared file. */
internal val realTaskSpecs: TaskSpecs by lazy {
    TaskSpecs.parse(File("../shared/prompts/tasks.json").readText())
}

/** What a scripted model does with one request. */
internal sealed interface Step {
    /** An on-device engine answers, and the bridge's trace says which. */
    data class Device(
        val value: Any?,
        val text: String = "",
        val kind: EngineKind = EngineKind.NANO_PREVIEW_FULL,
        val modelId: String = NANO_4_FULL,
    ) : Step

    data class Cloud(
        val value: Any?,
        val text: String = "",
    ) : Step

    /** The on-device engine fails first, and the SDK's own fallback gets the answer from the cloud. */
    data class DeviceFailsThenCloud(
        val value: Any?,
    ) : Step

    data class Fails(
        val error: Exception = IllegalStateException("the model failed"),
    ) : Step

    /** Streams [parts], then optionally fails. */
    data class Chunks(
        val parts: List<String>,
        val onDevice: Boolean,
        val thenFails: Exception? = null,
    ) : Step

    data object Hangs : Step

    /** The call is cancelled, and the SDK reports it wrapped in an exception of its own. */
    data object CancelledAndWrapped : Step
}

/** One request a model received. */
internal class RecordedCall(
    val mode: ModelMode,
    val user: String,
    val rowsAtSend: Int,
    val openRowsAtSend: Int,
)

/** Model handles that follow a script per inference mode and record what they were sent. */
internal class FakeHandles(
    private val ledger: FakeLedger,
) : ModelHandles {
    val calls = mutableListOf<RecordedCall>()
    val opened = mutableListOf<ModelMode>()
    var cloudFailsToOpen = false
    var onDeviceFailsToOpen = false

    /** Runs after routing and before the request is sent, for what can change in between. */
    var beforeCloudOpens: suspend () -> Unit = {}
    private val scripts = ModelMode.entries.associateWith { ArrayDeque<Step>() }

    fun script(
        mode: ModelMode,
        vararg steps: Step,
    ) {
        scripts.getValue(mode).addAll(steps)
    }

    fun next(mode: ModelMode): Step = scripts.getValue(mode).removeFirstOrNull() ?: Step.Fails()

    fun note(
        mode: ModelMode,
        prompt: TaskPrompt,
    ) {
        calls += RecordedCall(mode, prompt.user, ledger.rows.size, ledger.rows.count { it.finish == null })
    }

    override fun onDevice(spec: TaskSpec): OnDeviceModel {
        check(!onDeviceFailsToOpen) { "no sealed app" }
        opened += ModelMode.ONLY_ON_DEVICE
        return FakeModel(ModelMode.ONLY_ON_DEVICE, ON_DEVICE_NAME, this)
    }

    override suspend fun preferOnDevice(spec: TaskSpec): HybridModel = open(ModelMode.PREFER_ON_DEVICE)

    override suspend fun preferInCloud(spec: TaskSpec): HybridModel = open(ModelMode.PREFER_IN_CLOUD)

    override suspend fun onlyInCloud(spec: TaskSpec): CloudModel = open(ModelMode.ONLY_IN_CLOUD)

    private suspend fun open(mode: ModelMode): ModelHandle<CloudPrompt> {
        beforeCloudOpens()
        if (cloudFailsToOpen) throw CloudUnavailableException()
        opened += mode
        return FakeModel(mode, CLOUD_NAME, this)
    }

    companion object {
        const val ON_DEVICE_NAME = "gemini-on-device"
        const val CLOUD_NAME = "gemini-test"
    }
}

private class FakeModel<in P : TaskPrompt>(
    override val mode: ModelMode,
    override val modelName: String,
    private val handles: FakeHandles,
) : ModelHandle<P> {
    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : Any> generateObject(
        prompt: P,
        schema: JsonSchema<T>,
    ): ModelReply<T> = reply(prompt) as ModelReply<T>

    @Suppress("UNCHECKED_CAST")
    override suspend fun generateText(prompt: P): ModelReply<String> = reply(prompt) as ModelReply<String>

    override fun streamText(prompt: P): Flow<ModelChunk> =
        flow {
            handles.note(mode, prompt)
            when (val step = handles.next(mode)) {
                is Step.Chunks -> {
                    step.parts.forEach { emit(ModelChunk(it, step.onDevice)) }
                    step.thenFails?.let { throw it }
                    if (step.onDevice) served(EngineKind.NANO_PREVIEW_FULL, NANO_4_FULL)
                }
                is Step.Fails -> throw step.error
                Step.Hangs -> awaitCancellation()
                else -> error("Not a streaming step: $step")
            }
        }

    private suspend fun reply(prompt: P): ModelReply<Any?> {
        handles.note(mode, prompt)
        return when (val step = handles.next(mode)) {
            is Step.Device -> {
                served(step.kind, step.modelId)
                ModelReply(step.value, step.text, onDevice = true)
            }
            is Step.Cloud -> ModelReply(step.value, step.text, onDevice = false)
            is Step.DeviceFailsThenCloud -> {
                currentCoroutineContext()[RoutingContext]?.record(
                    EngineAttempt(EngineKind.NANO_PREVIEW_FULL, AttemptOutcome.FAILED, detail = "GenAiException"),
                )
                ModelReply(step.value, "", onDevice = false)
            }
            is Step.Fails -> throw step.error
            Step.Hangs -> awaitCancellation()
            Step.CancelledAndWrapped -> {
                currentCoroutineContext().cancel()
                throw IllegalStateException("wrapped by the SDK", CancellationException("stopped"))
            }
            is Step.Chunks -> error("A streaming step needs a stream")
        }
    }

    private suspend fun served(
        kind: EngineKind,
        modelId: String,
    ) {
        currentCoroutineContext()[RoutingContext]?.record(EngineAttempt(kind, AttemptOutcome.SERVED, modelId))
    }
}

/** A ledger in memory. [refuse] makes every new row fail to store, as a locked vault does. */
internal class FakeLedger : AiLedger {
    class Row(
        val id: Long,
        val entry: LedgerEntry,
    ) {
        var finish: LedgerFinish? = null

        /** Whether the row still counts as a request that left the phone. */
        val leftDevice: Boolean get() = entry.leftDevice && finish?.stayedOnDevice != true

        /** The stored payload, which a call served on the device erases. */
        val payload: String? get() = entry.sent?.text.takeUnless { finish?.stayedOnDevice == true }
    }

    val rows = mutableListOf<Row>()
    var refuse = false

    override suspend fun record(entry: LedgerEntry): Long? {
        if (refuse) return null
        val id = rows.size + 1L
        rows += Row(id, entry)
        return id
    }

    override suspend fun finish(
        rowId: Long,
        result: LedgerFinish,
    ): Boolean {
        rows.first { it.id == rowId }.finish = result
        return true
    }
}

internal class FakeSettings(
    var privacyMode: PrivacyMode = PrivacyMode.BALANCED,
    var values: AiRemoteValues = AiRemoteValues.DEFAULTS,
    override var cloudConfigured: Boolean = true,
) : InferenceSettings {
    override suspend fun mode(): PrivacyMode = privacyMode

    override fun remote(): AiRemoteValues = values
}

internal class FakeDevice(
    var state: DeviceState =
        DeviceState(
            nano = EngineAvailability.READY,
            gemma = EngineAvailability.ABSENT,
            foreground = true,
            online = true,
            metered = false,
        ),
) : DeviceStateProvider {
    override suspend fun current(): DeviceState = state
}

/** Reads a few fixed phrases, and can't read Korean or German, as the real lexicons can't. */
internal object FakeSensitivity : TextSensitivity {
    override fun classify(text: String): SensitivityCategory =
        when {
            "my daughter" in text -> SensitivityCategory.MINOR
            "diabetes" in text -> SensitivityCategory.HEALTH
            "my address" in text -> SensitivityCategory.PERSONAL
            else -> SensitivityCategory.NONE
        }

    override fun reads(
        text: String,
        languageCode: String,
    ): Boolean = languageCode in setOf("en", "hi", "hi-Latn", "es") && "Ich habe" !in text
}

internal class FakeClock(
    var nowMs: Long = Instant.parse("2026-11-23T10:00:00Z").toEpochMilli(),
) : MuninClock {
    override fun now(): Instant = Instant.ofEpochMilli(nowMs)
}

internal object SilentLogger : MuninLogger {
    override fun d(
        tag: String,
        message: String,
    ) = Unit

    override fun i(
        tag: String,
        message: String,
    ) = Unit

    override fun w(
        tag: String,
        message: String,
        throwable: Throwable?,
    ) = Unit

    override fun e(
        tag: String,
        message: String,
        throwable: Throwable?,
    ) = Unit
}

/** A Preferences store in memory, with the same one-writer-at-a-time rule as the real one. */
internal class MemoryDataStore : DataStore<Preferences> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(emptyPreferences())

    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
        mutex.withLock { transform(state.value).also { state.value = it } }
}
