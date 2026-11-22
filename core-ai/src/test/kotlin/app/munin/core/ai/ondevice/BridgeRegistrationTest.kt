package app.munin.core.ai.ondevice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.routing.EngineAvailability
import com.google.common.truth.Truth.assertThat
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.InferenceSource
import com.google.firebase.ai.OnDeviceConfig
import com.google.firebase.ai.OnDeviceModelStatus
import com.google.firebase.ai.ai
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceGenerativeModelFactory
import com.google.firebase.ai.ondevice.interop.GenerationConfig
import com.google.firebase.ai.type.FirebaseAIException
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.PublicPreviewAPI
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import com.google.firebase.ai.ondevice.interop.GenerativeModel as InteropModel

/**
 * Proves the bridge end to end through the real SDK: a plain Firebase AI Logic call in `ONLY_ON_DEVICE`
 * mode reaches Munin's engine through the registrar in this module's manifest, the SDK reports the answer
 * as on-device, and the routing context survives the trip.
 */
@OptIn(PublicPreviewAPI::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BridgeRegistrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val engine = FakeEngine(EngineKind.GEMMA_LITERTLM)
    private lateinit var app: FirebaseApp

    @Before
    fun setUp() {
        MuninOnDeviceRegistrar.factoryOverride =
            object : FirebaseAIOnDeviceGenerativeModelFactory {
                @Deprecated("Use newGenerativeModel(GenerationConfig?) instead")
                override fun newGenerativeModel(): InteropModel = newGenerativeModel(null)

                override fun newGenerativeModel(generationConfig: GenerationConfig?): InteropModel =
                    MuninOnDeviceModel(listOf(engine), foreground = { true })
            }
        app =
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions
                    .Builder()
                    .setApiKey("munin-sealed")
                    .setApplicationId("1:000000000000:android:0000000000000000")
                    .setProjectId("munin-sealed")
                    .build(),
                "bridge-test",
            )
    }

    @After
    fun tearDown() {
        app.delete()
        MuninOnDeviceRegistrar.factoryOverride = null
    }

    private fun onDeviceModel(): GenerativeModel =
        Firebase
            .ai(app = app, backend = GenerativeBackend.googleAI())
            .generativeModel(
                modelName = "gemini-on-device",
                onDeviceConfig = OnDeviceConfig(InferenceMode.ONLY_ON_DEVICE),
            )

    @Test
    fun `an sdk call reaches munin's engine and reports on-device`() =
        runTest {
            val routing = RoutingContext("r1")

            val response = withContext(routing) { onDeviceModel().generateContent("hello") }

            assertThat(response.text).isEqualTo("answer from ${engine.id}")
            assertThat(response.inferenceSource).isEqualTo(InferenceSource.ON_DEVICE)
            assertThat(response.modelVersion).isEqualTo(engine.id)
            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
        }

    @Test
    fun `a streamed sdk call reaches the engine and keeps the routing context`() =
        runTest {
            val routing = RoutingContext("r1")

            val chunks = withContext(routing) { onDeviceModel().generateContentStream("hello").toList() }

            assertThat(chunks.map { it.text }).containsExactly("first from ${engine.id}", "second from ${engine.id}")
            assertThat(chunks.map { it.inferenceSource }.toSet()).containsExactly(InferenceSource.ON_DEVICE)
            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
        }

    @Test
    fun `the sdk's on-device extension reads the bridge's status`() =
        runTest {
            assertThat(onDeviceModel().onDeviceExtension?.checkStatus()).isEqualTo(OnDeviceModelStatus.AVAILABLE)
        }

    @Test
    fun `an unavailable engine surfaces as an sdk error and never as an answer`() =
        runTest {
            engine.available = EngineAvailability.ABSENT

            val thrown = runCatching { onDeviceModel().generateContent("hello") }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(FirebaseAIException::class.java)
            assertThat(engine.calls).isEqualTo(0)
        }
}
