package app.munin.core.ai.ondevice

import app.munin.core.routing.EngineAvailability
import com.google.firebase.ai.ondevice.interop.Candidate
import com.google.firebase.ai.ondevice.interop.CountTokensResponse
import com.google.firebase.ai.ondevice.interop.DownloadStatusInterop
import com.google.firebase.ai.ondevice.interop.FinishReason
import com.google.firebase.ai.ondevice.interop.GenerateContentRequest
import com.google.firebase.ai.ondevice.interop.GenerateContentResponse
import com.google.firebase.ai.ondevice.interop.GenerateObjectResponse
import com.google.firebase.ai.ondevice.interop.OnDeviceModelStatusInterop
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.reflect.KClass

/** A failure a [FakeEngine] classifies as [outcome]. */
internal class FakeFailure(
    val outcome: AttemptOutcome,
) : RuntimeException(outcome.name)

/** A scripted engine: throws [failures] in order, one per call, then answers with its own name. */
internal class FakeEngine(
    override val kind: EngineKind,
    var available: EngineAvailability = EngineAvailability.READY,
    var status: OnDeviceModelStatusInterop = OnDeviceModelStatusInterop.AVAILABLE,
    override val maxImages: Int = 1,
    private val failures: ArrayDeque<Throwable> = ArrayDeque(),
    private val streamedBeforeFailure: Int = 0,
    private val nameFailure: Throwable? = null,
    /** What AICore would report as the base model; defaults to [id]. */
    private val baseModelName: String? = null,
    /** What `generateObject` returns; defaults to a string naming this engine. */
    private val objectAnswer: Any? = null,
) : SlotEngine {
    var calls = 0
        private set
    var quotaExhausted = false
        private set
    var downloads = 0
        private set
    var statusChecks = 0
        private set

    val id: String = "fake-${kind.name.lowercase()}"

    override suspend fun availability(): EngineAvailability = available

    override suspend fun modelId(): String = id

    override fun classify(failure: Throwable): AttemptOutcome =
        (failure as? FakeFailure)?.outcome ?: AttemptOutcome.FAILED

    override fun onQuotaExhausted() {
        quotaExhausted = true
    }

    override suspend fun isAvailable(): Boolean = available.usable

    override suspend fun isThinkingModeAvailable(): Boolean = false

    override suspend fun isFunctionCallingAvailable(): Boolean = false

    override suspend fun generateContent(request: GenerateContentRequest): GenerateContentResponse {
        calls++
        failures.removeFirstOrNull()?.let { throw it }
        return answer("answer from $id")
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : Any> generateObject(
        request: GenerateContentRequest,
        schemaClass: KClass<T>,
    ): GenerateObjectResponse<T> {
        calls++
        failures.removeFirstOrNull()?.let { throw it }
        return GenerateObjectResponse((objectAnswer ?: "object from $id") as T)
    }

    override suspend fun countTokens(request: GenerateContentRequest) = CountTokensResponse(TOKENS)

    override fun generateContentStream(request: GenerateContentRequest): Flow<GenerateContentResponse> =
        flow {
            calls++
            val failure = failures.removeFirstOrNull()
            if (failure != null) {
                repeat(streamedBeforeFailure) { emit(answer("partial $it from $id")) }
                throw failure
            }
            emit(answer("first from $id"))
            emit(answer("second from $id"))
        }

    override suspend fun getBaseModelName(): String = nameFailure?.let { throw it } ?: baseModelName ?: id

    override suspend fun getTokenLimit(): Int = TOKEN_LIMIT

    override suspend fun warmup() = Unit

    override suspend fun checkStatus(): OnDeviceModelStatusInterop {
        statusChecks++
        return status
    }

    override fun download(): Flow<DownloadStatusInterop> =
        flow {
            downloads++
            emit(DownloadStatusInterop.DownloadCompleted())
        }

    private fun answer(text: String) = GenerateContentResponse(listOf(Candidate(text, FinishReason.STOP)), id)

    companion object {
        const val TOKENS = 7
        const val TOKEN_LIMIT = 4_000
    }
}
