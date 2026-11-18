package app.munin.capture

import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.munin.recorder.service.MuninAccessibilityService

/**
 * Whether Munin's accessibility service is currently enabled in system settings.
 *
 * The grant lives in the OS, not our process — there is no callback and no permission API for it, so
 * the only truthful answer is to read `Settings.Secure` at the moment we're asked. Shared by the
 * capture bar and onboarding so both report the same state from one implementation.
 */
fun isAccessibilityGranted(context: Context): Boolean {
    val expected = "${context.packageName}/${MuninAccessibilityService::class.java.name}"
    val enabled =
        Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
    val splitter = TextUtils.SimpleStringSplitter(':')
    splitter.setString(enabled)
    while (splitter.hasNext()) {
        if (splitter.next().equals(expected, ignoreCase = true)) return true
    }
    return false
}

/**
 * The live accessibility-grant state, re-read every time the screen resumes. The user leaves the app
 * to grant it, so without the resume hook the UI would stay stuck on "not granted" after they come
 * back — re-reading on ON_RESUME is what makes the grant register the instant they return.
 */
@Composable
fun rememberAccessibilityGranted(): State<Boolean> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val granted = remember { mutableStateOf(isAccessibilityGranted(context)) }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    granted.value = isAccessibilityGranted(context)
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return granted
}
