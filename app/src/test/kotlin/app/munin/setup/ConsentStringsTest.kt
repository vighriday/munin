package app.munin.setup

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * What Munin promises at the accessibility grant, in the capture notification and during setup must
 * stay true in every privacy mode. Sealed sends nothing; Balanced may send public captions to Gemini.
 * An unqualified "nothing leaves" is therefore false the moment someone picks Balanced.
 */
class ConsentStringsTest {
    private val recorderKeys = listOf("capture_notification_text", "accessibility_description")
    private val setupKeys = listOf("setup_scope_note", "setup_visual_note")
    private val homeKeys = listOf("home_empty")

    private val consentStrings: Map<String, List<String>> =
        mapOf(
            RECORDER_EN to recorderKeys,
            RECORDER_ES to recorderKeys,
            APP_EN to setupKeys,
            APP_ES to setupKeys,
            HOME_EN to homeKeys,
            HOME_ES to homeKeys,
        )

    private fun strings(path: String): Map<String, String> =
        STRING.findAll(File(path).readText()).associate { it.groupValues[1] to it.groupValues[2] }

    @Test
    fun `no consent string makes a promise that Balanced would break`() {
        val broken =
            consentStrings.flatMap { (path, keys) ->
                val values = strings(path)
                keys.flatMap { key ->
                    val unqualified =
                        values.getValue(key)
                            .split(". ", "; ")
                            .filterNot { sentence -> SEALED.any { it in sentence } }
                            .joinToString(" ")
                            .lowercase()
                    ABSOLUTE_CLAIMS.filter { it in unqualified }.map { claim -> "$path/$key: $claim" }
                }
            }

        assertThat(broken).isEmpty()
    }

    @Test
    fun `the grant screen explains the cloud path in English`() {
        val text = strings(RECORDER_EN).getValue("accessibility_description")

        listOf("Sealed", "Balanced", "Gemini", "ledger", "Images never leave").forEach {
            assertThat(text).contains(it)
        }
    }

    @Test
    fun `the grant screen explains the cloud path in Spanish`() {
        val text = strings(RECORDER_ES).getValue("accessibility_description")

        listOf("Sellado", "Equilibrado", "Gemini", "registro", "imágenes nunca salen").forEach {
            assertThat(text).contains(it)
        }
    }

    @Test
    fun `every capture string has a Spanish translation`() {
        assertThat(strings(RECORDER_ES).keys).containsExactlyElementsIn(strings(RECORDER_EN).keys)
    }

    private companion object {
        const val RECORDER_EN = "../recorder/src/main/res/values/strings.xml"
        const val RECORDER_ES = "../recorder/src/main/res/values-es/strings.xml"
        const val APP_EN = "src/main/res/values/strings.xml"
        const val APP_ES = "src/main/res/values-es/strings.xml"
        const val HOME_EN = "../feature-home/src/main/res/values/strings.xml"
        const val HOME_ES = "../feature-home/src/main/res/values-es/strings.xml"

        val STRING = Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

        /** A sentence naming Sealed mode may say nothing leaves, because in that mode it is true. */
        val SEALED = listOf("Sealed", "Sellado")

        val ABSOLUTE_CLAIMS =
            listOf(
                "ever leaves",
                "nothing leaves",
                "device only",
                "everything stays",
                "nada sale",
                "todo se queda",
                "solo en tu dispositivo",
            )
    }
}
