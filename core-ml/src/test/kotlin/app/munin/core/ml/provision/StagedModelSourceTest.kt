package app.munin.core.ml.provision

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The staged (adb-pushable) source is pure java.io — prove canProvide + copyInto directly. */
class StagedModelSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `canProvide is false for a missing or empty file, true for a real one`() =
        runTest {
            val staging = tmp.newFolder("staging")
            val source = StagedModelSource(staging)

            assertThat(source.canProvide("gemma.task")).isFalse()
            File(staging, "empty.task").createNewFile()
            assertThat(source.canProvide("empty.task")).isFalse() // zero-length is not providable
            File(staging, "gemma.task").writeBytes("weights".toByteArray())
            assertThat(source.canProvide("gemma.task")).isTrue()
        }

    @Test
    fun `copyInto copies the staged bytes verbatim`() =
        runTest {
            val staging = tmp.newFolder("staging")
            val bytes = "GEMMA-E4B-WEIGHTS".toByteArray()
            File(staging, "gemma.task").writeBytes(bytes)
            val dest = File(tmp.newFolder("out"), "gemma.task")

            StagedModelSource(staging).copyInto("gemma.task", dest)

            assertThat(dest.readBytes()).isEqualTo(bytes)
        }
}
