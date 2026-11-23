package app.munin.core.ai.inference

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.ai.firebase.AiRemoteValues
import app.munin.core.ai.firebase.AppCheckMode
import app.munin.core.ai.firebase.FirebaseBootstrap
import app.munin.core.ai.firebase.FirebaseBootstrapTest
import app.munin.core.ai.firebase.FirebaseProjectConfig
import app.munin.core.ai.ondevice.EngineKind
import app.munin.core.ai.ondevice.FakeEngine
import app.munin.core.ai.ondevice.MuninOnDeviceModel
import app.munin.core.ai.ondevice.MuninOnDeviceRegistrar
import app.munin.core.ai.ondevice.NanoLadder
import app.munin.core.ai.ondevice.RoutingContext
import app.munin.core.routing.AiTask
import app.munin.core.routing.PrivacyMode
import com.google.common.truth.Truth.assertThat
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceGenerativeModelFactory
import com.google.firebase.ai.ondevice.interop.GenerationConfig
import com.google.firebase.ai.ondevice.interop.GenerativeModel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The handles, through the real Firebase AI Logic SDK and Munin's registrar. Only the engine is fake. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FirebaseModelHandlesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val summary = ReelSummary("A quick dal.", listOf("cooking"))
    private val engine = FakeEngine(EngineKind.GEMMA_LITERTLM, objectAnswer = summary)
    private val requested = mutableListOf<GenerationConfig?>()
    private val settings = FakeSettings()

    private fun handles(config: FirebaseProjectConfig = FirebaseBootstrapTest.CONFIGURED) =
        FirebaseModelHandles(FirebaseBootstrap(context, config, AppCheckMode.DEBUG) { _, _ -> }, settings)

    private val spec = realTaskSpecs[AiTask.REEL_SUMMARY]
    private val prompt = DevicePrompt.of(spec, mapOf("caption" to PublicText("Quick dal")))

    @Before
    fun setUp() {
        MuninOnDeviceRegistrar.factoryOverride =
            object : FirebaseAIOnDeviceGenerativeModelFactory {
                @Deprecated("Use newGenerativeModel(GenerationConfig?) instead")
                override fun newGenerativeModel(): GenerativeModel = newGenerativeModel(null)

                override fun newGenerativeModel(generationConfig: GenerationConfig?): GenerativeModel {
                    requested += generationConfig
                    return MuninOnDeviceModel(listOf(engine), foreground = { true })
                }
            }
    }

    @After
    fun tearDown() {
        MuninOnDeviceRegistrar.factoryOverride = null
        FirebaseApp.clearInstancesForTest()
    }

    @Test
    fun `the on-device handle asks for gemini nano 4 full`() {
        handles().onDevice(spec)

        assertThat(requested).isNotEmpty()
        assertThat(requested.toSet()).containsExactly(NanoLadder.PREFERRED_CONFIG)
    }

    @Test
    fun `every mode that can use the device asks for gemini nano 4 full`() =
        runTest {
            val handles = handles()

            handles.preferOnDevice(spec)
            handles.preferInCloud(spec)

            assertThat(requested).isNotEmpty()
            assertThat(requested.toSet()).containsExactly(NanoLadder.PREFERRED_CONFIG)
        }

    @Test
    fun `the on-device handle runs on the sealed app, with no cloud app created`() =
        runTest {
            settings.privacyMode = PrivacyMode.SEALED

            val reply = handles().onDevice(spec).generateText(prompt)

            assertThat(reply.onDevice).isTrue()
            assertThat(reply.value).isEqualTo("answer from ${engine.id}")
            assertThat(FirebaseApp.getApps(context).map { it.name })
                .containsExactly(FirebaseBootstrap.SEALED_APP_NAME)
        }

    @Test
    fun `structured output reaches the engine and comes back typed`() =
        runTest {
            val routing = RoutingContext("r1")

            val reply =
                withContext(routing) {
                    handles().onDevice(spec).generateObject(prompt, AiTasks.reelSummary.schema)
                }

            assertThat(reply.value).isEqualTo(summary)
            assertThat(reply.onDevice).isTrue()
            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
            assertThat(routing.served?.modelId).isEqualTo(engine.id)
        }

    @Test
    fun `a stream reports each chunk as on-device`() =
        runTest {
            val chunks = handles().onDevice(spec).streamText(prompt).toList()

            assertThat(chunks.map { it.text })
                .containsExactly("first from ${engine.id}", "second from ${engine.id}")
                .inOrder()
            assertThat(chunks.all { it.onDevice }).isTrue()
        }

    @Test
    fun `sealed mode can't open a cloud-capable handle`() {
        settings.privacyMode = PrivacyMode.SEALED

        assertThrows(CloudUnavailableException::class.java) {
            kotlinx.coroutines.test.runTest { handles().preferOnDevice(spec) }
        }
        assertThat(FirebaseApp.getApps(context).map { it.name })
            .doesNotContain(FirebaseApp.DEFAULT_APP_NAME)
    }

    @Test
    fun `a build with no project can't open a cloud-capable handle`() {
        assertThrows(CloudUnavailableException::class.java) {
            kotlinx.coroutines.test.runTest {
                handles(FirebaseBootstrapTest.UNCONFIGURED).onlyInCloud(spec)
            }
        }
    }

    @Test
    fun `the cloud handles use the real project and the remote model names`() =
        runTest {
            settings.values = AiRemoteValues.DEFAULTS.copy(cloudModel = "cloud-a", chatModel = "chat-b")
            val handles = handles()

            val summaryModel = handles.onlyInCloud(spec)
            val chatModel = handles.onlyInCloud(realTaskSpecs[AiTask.CARD_CHAT])

            assertThat(summaryModel.mode).isEqualTo(ModelMode.ONLY_IN_CLOUD)
            assertThat(summaryModel.modelName).isEqualTo("cloud-a")
            assertThat(chatModel.modelName).isEqualTo("chat-b")
            assertThat(FirebaseApp.getApps(context).map { it.name }).contains(FirebaseApp.DEFAULT_APP_NAME)
        }

    @Test
    fun `each mode opens with its own inference mode`() =
        runTest {
            val handles = handles()

            assertThat(handles.onDevice(spec).mode).isEqualTo(ModelMode.ONLY_ON_DEVICE)
            assertThat(handles.preferOnDevice(spec).mode).isEqualTo(ModelMode.PREFER_ON_DEVICE)
            assertThat(handles.preferInCloud(spec).mode).isEqualTo(ModelMode.PREFER_IN_CLOUD)
            assertThat(handles.onlyInCloud(spec).mode).isEqualTo(ModelMode.ONLY_IN_CLOUD)
        }
}
