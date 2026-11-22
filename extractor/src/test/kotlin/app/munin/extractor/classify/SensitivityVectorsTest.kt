package app.munin.extractor.classify

import app.munin.core.model.SensitivityCategory
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File

/**
 * Every case in `shared/sensitivity-vectors.json` must get exactly its expected category. The web
 * classifier runs the same file, so the two word lists can't drift apart without one suite failing.
 */
class SensitivityVectorsTest {
    private val classifier = KeywordSensitivityClassifier()
    private val cases =
        Json
            .parseToJsonElement(File(System.getProperty("munin.sharedDir"), "sensitivity-vectors.json").readText())
            .jsonObject
            .getValue("cases")
            .jsonArray
            .map { it.jsonObject }

    @Test
    fun `the shared file holds the cases`() {
        assertThat(cases.size).isAtLeast(30)
    }

    @Test
    fun `every shared case gets its category`() {
        cases.forEach { case ->
            val text = case.getValue("text").jsonPrimitive.content
            val expected = SensitivityCategory.valueOf(case.getValue("category").jsonPrimitive.content)

            assertWithMessage(text).that(classifier.classify(text)).isEqualTo(expected)
        }
    }
}
