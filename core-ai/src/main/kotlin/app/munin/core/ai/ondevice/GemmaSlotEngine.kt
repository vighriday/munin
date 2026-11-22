package app.munin.core.ai.ondevice

import android.graphics.Bitmap
import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmService
import app.munin.core.ml.gemma.GemmaEngine
import app.munin.core.ml.gemma.GemmaRequest
import app.munin.core.ml.gemma.GemmaUnavailableException
import app.munin.core.ml.gemma.LiteRtGemmaEngine
import app.munin.core.routing.EngineAvailability
import app.munin.core.routing.TokenEstimator
import com.google.firebase.ai.ondevice.interop.Candidate
import com.google.firebase.ai.ondevice.interop.CountTokensResponse
import com.google.firebase.ai.ondevice.interop.DownloadStatusInterop
import com.google.firebase.ai.ondevice.interop.FinishReason
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceInvalidRequestException
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceNotAvailableException
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceUnknownException
import com.google.firebase.ai.ondevice.interop.GenerateContentRequest
import com.google.firebase.ai.ondevice.interop.GenerateContentResponse
import com.google.firebase.ai.ondevice.interop.GenerateObjectResponse
import com.google.firebase.ai.ondevice.interop.ImagePart
import com.google.firebase.ai.ondevice.interop.OnDeviceModelStatusInterop
import com.google.firebase.ai.ondevice.interop.TextPart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.io.ByteArrayOutputStream
import kotlin.reflect.KClass

/** What the slot needs from the model's download, which runs as background work. */
internal interface SlotDownloads {
    val isDownloading: Boolean

    /** Whether this phone can fetch the model at all right now. */
    val canDownload: Boolean

    fun download(): Flow<DownloadStatusInterop>
}

/**
 * A Gemma engine in Firebase AI Logic's on-device slot. It turns the SDK's request into Gemma's, and for
 * structured output constrains the model to the class's schema and validates the answer, asking once
 * more with the error if the first answer doesn't fit.
 */
internal class GemmaSlotEngine(
    override val kind: EngineKind,
    private val engine: GemmaEngine,
    private val schemas: SchemaRegistry,
    private val downloads: SlotDownloads? = null,
) : SlotEngine {
    /** Gemma on LiteRT-LM has a vision backend; the older MediaPipe path is text only. */
    override val maxImages: Int = if (kind == EngineKind.GEMMA_LITERTLM) 1 else 0

    override suspend fun availability(): EngineAvailability =
        when {
            engine.isInstalled -> EngineAvailability.READY
            downloads?.isDownloading == true -> EngineAvailability.DOWNLOADING
            else -> EngineAvailability.ABSENT
        }

    override suspend fun modelId(): String = engine.modelId

    override suspend fun isAvailable(): Boolean = engine.isInstalled

    override suspend fun isThinkingModeAvailable(): Boolean = false

    override suspend fun isFunctionCallingAvailable(): Boolean = false

    override fun classify(failure: Throwable): AttemptOutcome =
        if (failure is GemmaUnavailableException) AttemptOutcome.UNAVAILABLE else AttemptOutcome.FAILED

    override suspend fun generateContent(request: GenerateContentRequest): GenerateContentResponse =
        response(engine.generate(request.toGemma()))

    override suspend fun <T : Any> generateObject(
        request: GenerateContentRequest,
        schemaClass: KClass<T>,
    ): GenerateObjectResponse<T> {
        val entry =
            schemas.entryFor(schemaClass)
                ?: throw FirebaseAIOnDeviceInvalidRequestException(
                    IllegalArgumentException("No schema registered for ${schemaClass.simpleName}"),
                )
        val gemmaRequest = request.toGemma().withJsonSchema(entry.jsonSchema)
        val first = engine.generate(gemmaRequest)
        val value =
            entry.decode(first)
                ?: entry.decode(engine.generate(gemmaRequest.withText(repairPrompt(gemmaRequest.text, first))))
                ?: throw FirebaseAIOnDeviceUnknownException("The model's answer did not match the schema", null)
        return GenerateObjectResponse(value)
    }

    override suspend fun countTokens(request: GenerateContentRequest): CountTokensResponse =
        CountTokensResponse(TokenEstimator.estimate(request.text()))

    override fun generateContentStream(request: GenerateContentRequest): Flow<GenerateContentResponse> =
        engine.stream(request.toGemma()).map(::response)

    override suspend fun getBaseModelName(): String = engine.modelId

    override suspend fun getTokenLimit(): Int = LiteRtGemmaEngine.MAX_TOKENS

    override suspend fun warmup() = engine.warmup()

    override suspend fun checkStatus(): OnDeviceModelStatusInterop =
        when {
            engine.isInstalled -> OnDeviceModelStatusInterop.AVAILABLE
            downloads?.isDownloading == true -> OnDeviceModelStatusInterop.DOWNLOADING
            downloads?.canDownload == true -> OnDeviceModelStatusInterop.DOWNLOADABLE
            else -> OnDeviceModelStatusInterop.UNAVAILABLE
        }

    override fun download(): Flow<DownloadStatusInterop> =
        downloads?.download()
            ?: flow { throw FirebaseAIOnDeviceNotAvailableException("This model cannot be downloaded") }

    private fun response(text: String) =
        GenerateContentResponse(listOf(Candidate(text, FinishReason.STOP)), engine.modelId)

    private fun GenerateContentRequest.toGemma() =
        GemmaRequest(
            text = text(),
            system = systemInstruction?.text,
            image = parts.filterIsInstance<ImagePart>().firstOrNull()?.bitmap?.toJpeg(),
            maxOutputTokens = maxOutputTokens,
            temperature = temperature,
            topK = topK,
            seed = seed,
        )

    private fun GenerateContentRequest.text(): String =
        parts.filterIsInstance<TextPart>().joinToString(separator = "\n") { it.text }

    private fun Bitmap.toJpeg(): ByteArray =
        ByteArrayOutputStream().use { out ->
            compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }

    private fun repairPrompt(
        original: String,
        badAnswer: String,
    ): String =
        buildString {
            append(original)
            append("\n\nYour previous answer was not valid JSON for the required schema:\n")
            append(badAnswer.take(MAX_ECHOED_ANSWER))
            append("\n\nAnswer again with only valid JSON.")
        }

    private companion object {
        const val JPEG_QUALITY = 90

        /** Keeps a rambling first answer from pushing the prompt past the model's budget. */
        const val MAX_ECHOED_ANSWER = 600
    }
}

/**
 * The older MediaPipe `.task` Gemma as a [GemmaEngine]. Text only, one answer at a time, and with no
 * constrained decoding, so the schema goes in the prompt and [GemmaSlotEngine] validates the result.
 */
internal class MediaPipeGemma(
    private val llm: LlmService,
    override val modelId: String,
) : GemmaEngine {
    override val isInstalled: Boolean get() = llm.isAvailable

    override suspend fun generate(request: GemmaRequest): String {
        val result = llm.generate(prompt(request), LlmBudget(MAX_TOKENS, MAX_LATENCY_MS))
        if (result.text.isBlank()) throw GemmaUnavailableException("The MediaPipe model produced nothing")
        return result.text
    }

    override fun stream(request: GemmaRequest): Flow<String> = flow { emit(generate(request)) }

    override suspend fun warmup() = Unit

    override fun releaseNativeMemory() = llm.releaseNativeMemory()

    private fun prompt(request: GemmaRequest): String =
        buildString {
            request.system?.let {
                append(it)
                append("\n\n")
            }
            append(request.text)
            request.jsonSchema?.let {
                append("\n\nAnswer with only JSON matching this schema:\n")
                append(it)
            }
        }

    private companion object {
        /** MediaPipe's limit covers the prompt and the answer together. */
        const val MAX_TOKENS = 2_048
        const val MAX_LATENCY_MS = 60_000L
    }
}
