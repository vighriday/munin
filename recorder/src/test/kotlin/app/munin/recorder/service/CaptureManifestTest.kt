package app.munin.recorder.service

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/** Android 15 limits `dataSync` services to six hours a day, which a capture service cannot live with. */
class CaptureManifestTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test
    fun `the capture service is not a time-limited service type`() {
        assertThat(manifest).doesNotContain("android:foregroundServiceType=\"dataSync\"")
        assertThat(manifest).contains("android:foregroundServiceType=\"specialUse\"")
    }

    @Test
    fun `the special use type is declared with its permission and subtype`() {
        assertThat(manifest).contains("android.permission.FOREGROUND_SERVICE_SPECIAL_USE")
        assertThat(manifest).contains("android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE")
    }
}
