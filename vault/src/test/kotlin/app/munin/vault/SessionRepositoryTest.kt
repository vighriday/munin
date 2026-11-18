package app.munin.vault

import app.cash.turbine.test
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.vault.fakes.FakeCaptureSessionDao
import app.munin.vault.internal.SessionRepositoryImpl
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SessionRepositoryTest {
    private val dao = FakeCaptureSessionDao()
    private val repo = SessionRepositoryImpl(dao)

    private fun session(
        id: String,
        startedAt: Long = 1_000,
    ) = CaptureSession(
        id = SessionId("0198000$id-0000-7000-8000-000000000000"),
        sourceApp = SourceApp.INSTAGRAM_REELS,
        packageName = "com.instagram.android",
        startedAtMs = startedAt,
        endedAtMs = null,
        reelCount = 0,
    )

    @Test
    fun `start persists an active session`() =
        runTest {
            val s = session("1")
            repo.start(s)
            assertThat(dao.getById(s.id.value)?.endedAt).isNull()
            assertThat(repo.count()).isEqualTo(1)
        }

    @Test
    fun `end sets the end timestamp`() =
        runTest {
            val s = session("1")
            repo.start(s)
            repo.end(s.id, endedAtMs = 5_000)
            assertThat(dao.getById(s.id.value)?.endedAt).isEqualTo(5_000)
        }

    @Test
    fun `incrementReelCount bumps the tally`() =
        runTest {
            val s = session("1")
            repo.start(s)
            repo.incrementReelCount(s.id)
            repo.incrementReelCount(s.id)
            assertThat(dao.getById(s.id.value)?.reelCount).isEqualTo(2)
        }

    @Test
    fun `observeRecent returns sessions newest-first as domain models`() =
        runTest {
            repo.start(session("1", startedAt = 1_000))
            repo.start(session("2", startedAt = 9_000))
            repo.observeRecent().test {
                val list = awaitItem()
                assertThat(list.first().startedAtMs).isEqualTo(9_000)
                assertThat(list.first().sourceApp).isEqualTo(SourceApp.INSTAGRAM_REELS)
                assertThat(list.first().isActive).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }
}
