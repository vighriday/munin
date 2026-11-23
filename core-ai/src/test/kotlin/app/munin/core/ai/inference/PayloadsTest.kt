package app.munin.core.ai.inference

import app.munin.core.routing.AiTask
import app.munin.core.routing.DataOrigin
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * The privacy boundary is in the types. These tests hold the shape that makes private text unable to
 * reach a cloud-capable model: the assignments in them compile only while the boundary is right.
 */
class PayloadsTest {
    private val answerSpec = realTaskSpecs[AiTask.ANSWER]
    private val summarySpec = realTaskSpecs[AiTask.REEL_SUMMARY]

    @Test
    fun `private text is device text and never cloud text`() {
        assertThat(DeviceText::class.java.isAssignableFrom(PrivateText::class.java)).isTrue()
        assertThat(CloudText::class.java.isAssignableFrom(PrivateText::class.java)).isFalse()
    }

    @Test
    fun `public and minimized text may go to a cloud-capable model`() {
        val public: CloudText = PublicText("a caption")
        val minimized: CloudText = MinimizedText.totals(mapOf("recipes" to 4))

        assertThat(public.origin).isEqualTo(DataOrigin.CREATOR_TEXT)
        assertThat(minimized.origin).isEqualTo(DataOrigin.USER_AGGREGATE)
    }

    @Test
    fun `only the factories can make private or minimized text`() {
        listOf(PrivateText::class.java, MinimizedText::class.java).forEach { type ->
            val open = type.declaredConstructors.filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic }
            assertThat(open).isEmpty()
        }
    }

    @Test
    fun `a prompt can only be built by its own factory`() {
        listOf(DevicePrompt::class.java, CloudPrompt::class.java).forEach { type ->
            val open = type.declaredConstructors.filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic }
            assertThat(open).isEmpty()
        }
    }

    @Test
    fun `neither prompt type converts into the other`() {
        assertThat(CloudPrompt::class.java.isAssignableFrom(DevicePrompt::class.java)).isFalse()
        assertThat(DevicePrompt::class.java.isAssignableFrom(CloudPrompt::class.java)).isFalse()
    }

    @Test
    fun `the on-device handle takes every prompt and the others only cloud prompts`() {
        val ledger = FakeLedger()
        val handles: ModelHandles = FakeHandles(ledger)
        val onDevice: OnDeviceModel = handles.onDevice(summarySpec)

        // An on-device model can stand in for a cloud-capable one, because it accepts more, never the reverse.
        val widened: HybridModel = onDevice

        assertThat(widened.mode).isEqualTo(ModelMode.ONLY_ON_DEVICE)
    }

    @Test
    fun `a cloud prompt holds exactly the public and minimized text it was given`() {
        val prompt =
            CloudPrompt.of(
                answerSpec,
                mapOf("question" to PublicText("what is in it"), "memories" to MinimizedText.noHistory()),
            )

        assertThat(prompt.user).contains("what is in it")
        assertThat(prompt.user).contains("(none)")
        assertThat(prompt.sentText).startsWith(answerSpec.system)
        assertThat(prompt.image).isNull()
    }

    @Test
    fun `totals carry only labels and whole numbers`() {
        val totals = MinimizedText.totals(linkedMapOf("recipes" to 4, "gym_days" to 2.6))

        assertThat(totals.text).isEqualTo("recipes: 4\ngym_days: 3")
        assertThat(totals.origin).isEqualTo(DataOrigin.USER_AGGREGATE)
    }

    @Test
    fun `a totals label holding anything but a label is rejected`() {
        listOf("my diagnosis: cancer", "a\nb", "x".repeat(41), "").forEach { label ->
            assertThrows(IllegalArgumentException::class.java) {
                MinimizedText.totals(mapOf(label to 1))
            }
        }
    }

    @Test
    fun `a total that isn't a finite number is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            MinimizedText.totals(mapOf("recipes" to Double.NaN))
        }
    }

    @Test
    fun `the question minimizer carries only the question`() {
        val minimized = MinimizedText.question(PrivateText.of("what was that recipe"))

        assertThat(minimized.text).isEqualTo("what was that recipe")
        assertThat(minimized.origin).isEqualTo(DataOrigin.USER_PRIVATE)
    }

    @Test
    fun `card fields stay the creator's words`() {
        val minimized = MinimizedText.cardFields(PublicText("Dal: lentils, cumin"))

        assertThat(minimized.text).isEqualTo("Dal: lentils, cumin")
        assertThat(minimized.origin).isEqualTo(DataOrigin.CREATOR_TEXT)
    }

    @Test
    fun `aggregates and private text keep their own origin`() {
        assertThat(PrivateText.of("q").origin).isEqualTo(DataOrigin.USER_PRIVATE)
        assertThat(PrivateText.aggregate("recipes: 4").origin).isEqualTo(DataOrigin.USER_AGGREGATE)
    }
}
