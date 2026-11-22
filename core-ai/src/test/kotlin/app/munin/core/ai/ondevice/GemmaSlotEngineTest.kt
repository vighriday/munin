package app.munin.core.ai.ondevice

import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmResult
import app.munin.core.ml.LlmService
import app.munin.core.ml.gemma.GemmaEngine
import app.munin.core.ml.gemma.GemmaRequest
import app.munin.core.ml.gemma.GemmaUnavailableException
import app.munin.core.routing.EngineAvailability
import com.google.common.truth.Truth.assertThat
import com.google.firebase.ai.ondevice.interop.DownloadStatusInterop
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceInvalidRequestException
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceUnknownException
import com.google.firebase.ai.ondevice.interop.GenerateContentRequest
import com.google.firebase.ai.ondevice.interop.OnDeviceModelStatusInterop
import com.google.firebase.ai.ondevice.interop.TextPart
import com.google.firebase.ai.type.JsonSchema
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class GemmaSlotEngineTest {
    @Serializable
    data class Recipe(
        val title: String,
        val minutes: Int,
    )

    private val recipeSchema =
        JsonSchema.obj(
            properties =
                mapOf(
                    "title" to JsonSchema.string(),
                    "minutes" to JsonSchema.integer(),
                ),
            clazz = Recipe::class,
        )

    private class FakeGemma(
        private val answers: ArrayDeque<String> = ArrayDeque(listOf("plain answer")),
        var installed: Boolean = true,
    ) : GemmaEngine {
        val requests = mutableListOf<GemmaRequest>()

        override val modelId = "gemma-test"
        override val isInstalled get() = installed

        override suspend fun generate(request: GemmaRequest): String {
            requests += request
            return answers.removeFirst()
        }

        override fun stream(request: GemmaRequest): Flow<String> {
            requests += request
            return flowOf("streamed ", "text")
        }

        override suspend fun warmup() = Unit
    }

    private class FakeDownloads(
        override var isDownloading: Boolean = false,
        override var canDownload: Boolean = false,
    ) : SlotDownloads {
        var started = 0

        override fun download(): Flow<DownloadStatusInterop> {
            started++
            return emptyFlow()
        }
    }

    private val registry = SchemaRegistry().apply { register(recipeSchema) }

    private val request =
        GenerateContentRequest(
            parts = listOf(TextPart("Read this caption."), TextPart("Pasta in ten minutes.")),
            temperature = 0.2f,
            topK = 20,
            seed = 7,
            maxOutputTokens = 128,
            systemInstruction = TextPart("Use only the evidence."),
        )

    private fun slot(
        gemma: GemmaEngine,
        downloads: SlotDownloads? = null,
    ) = GemmaSlotEngine(EngineKind.GEMMA_LITERTLM, gemma, registry, downloads)

    @Test
    fun `the sdk's request reaches gemma with its settings`() =
        runTest {
            val gemma = FakeGemma()

            val response = slot(gemma).generateContent(request)

            val sent = gemma.requests.single()
            assertThat(sent.text).isEqualTo("Read this caption.\nPasta in ten minutes.")
            assertThat(sent.system).isEqualTo("Use only the evidence.")
            assertThat(sent.temperature).isEqualTo(0.2f)
            assertThat(sent.topK).isEqualTo(20)
            assertThat(sent.seed).isEqualTo(7)
            assertThat(sent.maxOutputTokens).isEqualTo(128)
            assertThat(sent.jsonSchema).isNull()
            assertThat(response.candidates.single().text).isEqualTo("plain answer")
            assertThat(response.modelVersion).isEqualTo("gemma-test")
        }

    @Test
    fun `an object is constrained to its schema and decoded`() =
        runTest {
            val gemma = FakeGemma(ArrayDeque(listOf("""{"title":"Pasta","minutes":10}""")))

            val response = slot(gemma).generateObject(request, Recipe::class)

            assertThat(response.instances).containsExactly(Recipe("Pasta", 10))
            val schema = Json.parseToJsonElement(gemma.requests.single().jsonSchema!!).jsonObject
            assertThat(schema.getValue("type").jsonPrimitive.content).isEqualTo("object")
            assertThat(schema.getValue("required").jsonArray.map { it.jsonPrimitive.content })
                .containsExactly("title", "minutes")
        }

    @Test
    fun `json inside a code fence is still read`() =
        runTest {
            val fenced = "```json\n{\"title\":\"Pasta\",\"minutes\":10}\n```"
            val gemma = FakeGemma(ArrayDeque(listOf(fenced)))

            val response = slot(gemma).generateObject(request, Recipe::class)

            assertThat(response.instances).containsExactly(Recipe("Pasta", 10))
        }

    @Test
    fun `a bad answer gets exactly one repair attempt`() =
        runTest {
            val gemma = FakeGemma(ArrayDeque(listOf("not json at all", """{"title":"Pasta","minutes":10}""")))

            val response = slot(gemma).generateObject(request, Recipe::class)

            assertThat(response.instances).containsExactly(Recipe("Pasta", 10))
            assertThat(gemma.requests).hasSize(2)
            assertThat(gemma.requests.last().text).contains("not json at all")
            assertThat(gemma.requests.last().jsonSchema).isNotNull()
        }

    @Test
    fun `two bad answers fail instead of guessing`() =
        runTest {
            val gemma = FakeGemma(ArrayDeque(listOf("nope", "still nope")))

            val thrown = runCatching { slot(gemma).generateObject(request, Recipe::class) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(FirebaseAIOnDeviceUnknownException::class.java)
            assertThat(gemma.requests).hasSize(2)
        }

    @Test
    fun `a class with no registered schema is an invalid request`() =
        runTest {
            val thrown = runCatching { slot(FakeGemma()).generateObject(request, String::class) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(FirebaseAIOnDeviceInvalidRequestException::class.java)
        }

    @Test
    fun `streaming passes chunks and names the model`() =
        runTest {
            val chunks = slot(FakeGemma()).generateContentStream(request).toList()

            assertThat(chunks.map { it.candidates.single().text }).containsExactly("streamed ", "text").inOrder()
            assertThat(chunks.map { it.modelVersion }.toSet()).containsExactly("gemma-test")
        }

    @Test
    fun `availability and status follow the install and the download`() =
        runTest {
            val gemma = FakeGemma(installed = false)
            val downloads = FakeDownloads()
            val engine = slot(gemma, downloads)

            assertThat(engine.availability()).isEqualTo(EngineAvailability.ABSENT)
            assertThat(engine.checkStatus()).isEqualTo(OnDeviceModelStatusInterop.UNAVAILABLE)

            downloads.canDownload = true
            assertThat(engine.checkStatus()).isEqualTo(OnDeviceModelStatusInterop.DOWNLOADABLE)

            downloads.isDownloading = true
            assertThat(engine.availability()).isEqualTo(EngineAvailability.DOWNLOADING)
            assertThat(engine.checkStatus()).isEqualTo(OnDeviceModelStatusInterop.DOWNLOADING)

            gemma.installed = true
            assertThat(engine.availability()).isEqualTo(EngineAvailability.READY)
            assertThat(engine.checkStatus()).isEqualTo(OnDeviceModelStatusInterop.AVAILABLE)
        }

    @Test
    fun `an engine that cannot load counts as unavailable`() {
        val engine = slot(FakeGemma())

        assertThat(engine.classify(GemmaUnavailableException("no memory"))).isEqualTo(AttemptOutcome.UNAVAILABLE)
        assertThat(engine.classify(IllegalStateException("other"))).isEqualTo(AttemptOutcome.FAILED)
    }

    @Test
    fun `litert gemma takes an image and mediapipe does not`() {
        assertThat(GemmaSlotEngine(EngineKind.GEMMA_LITERTLM, FakeGemma(), registry).maxImages).isEqualTo(1)
        assertThat(GemmaSlotEngine(EngineKind.GEMMA_MEDIAPIPE, FakeGemma(), registry).maxImages).isEqualTo(0)
    }

    @Test
    fun `nullable fields and enums reach the json schema`() {
        val schema =
            JsonSchema.obj(
                properties =
                    mapOf(
                        "kind" to JsonSchema.enumeration(listOf("recipe", "place")),
                        "note" to JsonSchema.string(nullable = true),
                        "steps" to JsonSchema.array(JsonSchema.string()),
                    ),
                optionalProperties = listOf("note"),
            )

        val encoded = Json.parseToJsonElement(JsonSchemaEncoder.encode(schema)).jsonObject
        val properties = encoded.getValue("properties").jsonObject

        assertThat(properties.getValue("kind").jsonObject.getValue("enum").jsonArray.map { it.jsonPrimitive.content })
            .containsExactly("recipe", "place")
        assertThat(properties.getValue("note").jsonObject.getValue("type").jsonArray.map { it.jsonPrimitive.content })
            .containsExactly("string", "null")
        val items = properties.getValue("steps").jsonObject.getValue("items").jsonObject
        assertThat(items.getValue("type").jsonPrimitive.content).isEqualTo("string")
        assertThat(encoded.getValue("required").jsonArray.map { it.jsonPrimitive.content })
            .containsExactly("kind", "steps")
    }

    @Test
    fun `mediapipe puts the schema in the prompt and reports an empty answer as a failure`() =
        runTest {
            var sentPrompt = ""
            var answer = "from mediapipe"
            val llm =
                object : LlmService {
                    override val isAvailable = true

                    override suspend fun generate(
                        prompt: String,
                        budget: LlmBudget,
                    ): LlmResult {
                        sentPrompt = prompt
                        return LlmResult(text = answer, confidence = 0.7f)
                    }
                }
            val engine = MediaPipeGemma(llm, "gemma-mediapipe")

            val text = engine.generate(GemmaRequest("caption", system = "rules", jsonSchema = "{\"type\":\"object\"}"))

            assertThat(text).isEqualTo("from mediapipe")
            assertThat(sentPrompt).contains("rules")
            assertThat(sentPrompt).contains("caption")
            assertThat(sentPrompt).contains("{\"type\":\"object\"}")

            answer = "  "
            val thrown = runCatching { engine.generate(GemmaRequest("caption")) }.exceptionOrNull()
            assertThat(generateSequence(thrown) { it.cause }.any { it is GemmaUnavailableException }).isTrue()
        }
}
