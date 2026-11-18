package app.munin.extractor.typed

import app.munin.core.model.ExtractionKind
import app.munin.extractor.model.FusedSignals
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ContentTypeClassifierTest {
    private val classifier = ContentTypeClassifier()

    @Test
    fun `recipe text classifies as RECIPE`() {
        val signals = FusedSignals(caption = "easy pasta recipe with 2 cups of flour, serves 4")
        assertThat(classifier.classify(signals)).isEqualTo(ExtractionKind.RECIPE)
    }

    @Test
    fun `workout text classifies as WORKOUT`() {
        val signals = FusedSignals(caption = "full body workout: 3 sets of 12 reps, squat and push-up")
        assertThat(classifier.classify(signals)).isEqualTo(ExtractionKind.WORKOUT)
    }

    @Test
    fun `unrelated text classifies as OTHER`() {
        assertThat(
            classifier.classify(FusedSignals(caption = "a lovely sunset over the hills")),
        ).isEqualTo(ExtractionKind.OTHER)
    }

    @Test
    fun `blank signals classify as OTHER`() {
        assertThat(classifier.classify(FusedSignals())).isEqualTo(ExtractionKind.OTHER)
    }
}
