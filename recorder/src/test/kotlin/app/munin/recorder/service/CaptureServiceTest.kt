package app.munin.recorder.service

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.testing.TestDispatcherProvider
import app.munin.recorder.R
import app.munin.recorder.RecorderRepository
import com.google.common.truth.Truth.assertThat
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class CaptureServiceTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val shadowManager = shadowOf(manager)
    private val recorder = mockk<RecorderRepository>(relaxed = true)
    private val settings = mockk<SettingsDataStore>(relaxed = true)

    private fun service(): CaptureService =
        Robolectric.buildService(CaptureService::class.java).get().also {
            it.recorder = recorder
            it.logger = mockk(relaxed = true)
            it.settings = settings
            it.dispatchers = TestDispatcherProvider(UnconfinedTestDispatcher())
        }

    private fun intent(action: String? = null) = Intent(app, CaptureService::class.java).setAction(action)

    private fun started(): CaptureService = service().also { it.onStartCommand(intent(), 0, 1) }

    @Test
    fun `starting shows the notification and turns capture on`() {
        val service = started()

        assertThat(shadowOf(service).lastForegroundNotificationId).isEqualTo(CaptureNotification.NOTIFICATION_ID)
        assertThat(shadowOf(service).lastForegroundNotification).isNotNull()
        verify { recorder.setUserCaptureEnabled(true) }
        coVerify { settings.setCaptureEnabled(true) }
    }

    @Test
    fun `a start with notifications blocked never turns capture on`() {
        shadowManager.setNotificationsEnabled(false)

        val service = started()

        verify(exactly = 0) { recorder.setUserCaptureEnabled(true) }
        assertThat(shadowOf(service).isStoppedBySelf).isTrue()
    }

    @Test
    fun `the start request is refused while no notification can show`() {
        shadowManager.setNotificationsEnabled(false)

        assertThat(CaptureService.start(app)).isFalse()
        assertThat(shadowOf(app).nextStartedService).isNull()
    }

    @Test
    fun `a platform timeout stops capture, keeps the choice and offers a resume`() {
        val service = started()

        service.onTimeout(1, 0)

        verify { recorder.setUserCaptureEnabled(false) }
        coVerify(exactly = 0) { settings.setCaptureEnabled(false) }
        assertThat(shadowOf(service).isStoppedBySelf).isTrue()
        val paused = shadowManager.getNotification(CaptureNotification.PAUSED_NOTIFICATION_ID)
        assertThat(paused).isNotNull()
        assertThat(paused.contentIntent).isNotNull()
    }

    @Test
    fun `losing the notification while capturing stops capture and keeps the choice`() {
        val service = started()
        shadowManager.setNotificationsEnabled(false)

        service.onIndicatorStateChanged()

        verify { recorder.setUserCaptureEnabled(false) }
        coVerify(exactly = 0) { settings.setCaptureEnabled(false) }
        assertThat(shadowOf(service).isStoppedBySelf).isTrue()
    }

    @Test
    fun `a notification swiped away during capture comes back`() {
        val service = started()
        val first = shadowOf(service).lastForegroundNotification

        service.onStartCommand(intent(CaptureService.ACTION_REPOST_INDICATOR), 0, 2)

        assertThat(shadowOf(service).lastForegroundNotification).isNotSameInstanceAs(first)
        assertThat(shadowOf(service).isStoppedBySelf).isFalse()
    }

    @Test
    fun `a stale repost after capture ended does not start capture`() {
        val service = service()

        service.onStartCommand(intent(CaptureService.ACTION_REPOST_INDICATOR), 0, 1)

        verify(exactly = 0) { recorder.setUserCaptureEnabled(true) }
        assertThat(shadowOf(service).lastForegroundNotification).isNull()
        assertThat(shadowOf(service).isStoppedBySelf).isTrue()
    }

    @Test
    fun `a system restart does not stop a capture that is already running`() {
        val service = started()

        service.onStartCommand(null, 0, 2)

        assertThat(shadowOf(service).isStoppedBySelf).isFalse()
    }

    @Test
    fun `the notification opens Munin and offers Stop`() {
        val notification = CaptureNotification.build(app)

        assertThat(notification.contentIntent).isNotNull()
        assertThat(notification.deleteIntent).isNotNull()
        assertThat(notification.actions.map { it.title.toString() })
            .containsExactly(app.getString(R.string.capture_notification_stop))
    }
}
