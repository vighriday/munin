package app.munin.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.ml.provision.InstallOutcome
import app.munin.core.model.SourceApp
import app.munin.core.routing.PrivacyMode
import app.munin.core.ui.component.MuninTopBar
import app.munin.core.ui.component.Panel
import app.munin.core.ui.theme.MuninTheme

/**
 * Settings / Privacy Center. Every control here changes a setting that is genuinely
 * enforced elsewhere — there are no decorative switches. Copy states plainly what each one does,
 * including the honest limits (e.g. app lock protects the vault key, not the whole OS).
 *
 * [appLockSupported] comes from `:app`, which owns the biometric APIs: on a device with no biometric
 * and no device credential the toggle is shown disabled with the reason, rather than offering a lock
 * the user could never satisfy.
 */
@Composable
fun SettingsScreen(
    appLockSupported: Boolean,
    onOpenFlights: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
    samplesViewModel: SampleReelsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val samples by samplesViewModel.state.collectAsStateWithLifecycle()
    val backup by viewModel.backup.collectAsStateWithLifecycle()
    val model by viewModel.model.collectAsStateWithLifecycle()
    val modelOutcome by viewModel.modelOutcome.collectAsStateWithLifecycle()
    val nano by viewModel.nano.collectAsStateWithLifecycle()
    val gemma by viewModel.gemma.collectAsStateWithLifecycle()
    val erase by viewModel.erase.collectAsStateWithLifecycle()
    // The install state is read from disk, so refresh on entry rather than trusting a stale snapshot.
    LaunchedEffect(Unit) {
        viewModel.refreshModels()
        viewModel.refreshNano()
    }
    SettingsContent(
        state = state,
        backup = backup,
        model = model,
        modelOutcome = modelOutcome,
        nano = nano,
        onDownloadNano = viewModel::downloadNano,
        gemma = gemma,
        onDownloadGemma = viewModel::downloadGemma,
        onCancelGemma = viewModel::cancelGemmaDownload,
        onGemmaMobileData = viewModel::setGemmaMobileData,
        appLockSupported = appLockSupported,
        onAppLockChange = viewModel::setAppLockEnabled,
        onScreenCaptureChange = viewModel::setScreenCaptureAllowed,
        onPersonalContextChange = viewModel::setPersonalContextEnabled,
        onAppCaptureChange = viewModel::setAppCaptureEnabled,
        onExport = viewModel::export,
        onRestore = viewModel::restore,
        onDismissBackupMessage = viewModel::dismissBackupMessage,
        onBackupError = viewModel::reportBackupError,
        onRetentionChange = viewModel::setRetentionDays,
        erase = erase,
        onRequestErase = viewModel::requestErase,
        onCancelErase = viewModel::cancelErase,
        onConfirmErase = viewModel::confirmErase,
        onInstallModel = viewModel::installModel,
        onPrivacyModeChange = viewModel::setPrivacyMode,
        onOpenFlights = onOpenFlights,
        samples = samples,
        onLoadSamples = samplesViewModel::load,
        onRemoveSamples = samplesViewModel::remove,
    )
}

/** State-hoisted body. `internal` so accessibility tests can drive it without a ViewModel. */
@Composable
internal fun SettingsContent(
    state: SettingsUiState,
    backup: BackupUiState,
    model: ModelUiState,
    modelOutcome: InstallOutcome?,
    appLockSupported: Boolean,
    onAppLockChange: (Boolean) -> Unit,
    onPersonalContextChange: (Boolean) -> Unit,
    onAppCaptureChange: (SourceApp, Boolean) -> Unit,
    onExport: (android.net.Uri, String) -> Unit,
    onRestore: (android.net.Uri, String) -> Unit,
    onDismissBackupMessage: () -> Unit,
    onBackupError: (String) -> Unit,
    onRetentionChange: (Int?) -> Unit,
    erase: EraseUiState,
    onRequestErase: () -> Unit,
    onCancelErase: () -> Unit,
    onConfirmErase: () -> Unit,
    onInstallModel: (String, android.net.Uri) -> Unit,
    onPrivacyModeChange: (PrivacyMode) -> Unit,
    nano: NanoUiState = NanoUiState(),
    onDownloadNano: () -> Unit = {},
    gemma: GemmaUiState = GemmaUiState(),
    onDownloadGemma: () -> Unit = {},
    onCancelGemma: () -> Unit = {},
    onGemmaMobileData: (Boolean) -> Unit = {},
    onScreenCaptureChange: (Boolean) -> Unit = {},
    onOpenFlights: (() -> Unit)? = null,
    samples: SampleReelsUiState = SampleReelsUiState(),
    onLoadSamples: () -> Unit = {},
    onRemoveSamples: () -> Unit = {},
) {
    Scaffold(topBar = { MuninTopBar(stringResource(R.string.settings_title)) }) { padding ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    // Lets accessibility tests scroll to a setting the way a user would; a lazy list
                    // only composes what is on screen, so an off-screen row otherwise cannot be
                    // asserted at all.
                    .testTag(SETTINGS_LIST_TAG),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                // First: it decides what, if anything, may leave the phone.
                PrivacyModeCard(
                    mode = state.privacyMode,
                    cloudStatus = state.cloudStatus,
                    onSelect = onPrivacyModeChange,
                    onOpenFlights = onOpenFlights,
                )
            }

            item {
                SettingsCard(stringResource(R.string.settings_capture_title)) {
                    Body(stringResource(R.string.settings_capture_body))
                    CAPTURABLE_APPS.forEach { app ->
                        val name = stringResource(app.displayNameRes())
                        SettingRow(
                            title = name,
                            description = stringResource(R.string.settings_capture_app_description, name),
                            checked = state.isAppCaptureEnabled(app),
                            onCheckedChange = { onAppCaptureChange(app, it) },
                        )
                    }
                    Body(stringResource(R.string.settings_capture_enforcement))
                }
            }

            item {
                // Beside capture: the other way memories enter the vault, for a phone with nothing to capture.
                SampleReelsCard(state = samples, onLoad = onLoadSamples, onRemove = onRemoveSamples)
            }

            item {
                BackupCard(
                    state = backup,
                    onExport = onExport,
                    onRestore = onRestore,
                    onDismissMessage = onDismissBackupMessage,
                    onError = onBackupError,
                )
            }

            item {
                ModelCard(
                    state = model,
                    outcome = modelOutcome,
                    nano = nano,
                    sealed = state.privacyMode == PrivacyMode.SEALED,
                    onDownloadNano = onDownloadNano,
                    gemma = gemma,
                    onDownloadGemma = onDownloadGemma,
                    onCancelGemma = onCancelGemma,
                    onGemmaMobileData = onGemmaMobileData,
                    onInstall = onInstallModel,
                )
            }

            item {
                // Between Backup and Erase: the user meets "keep a copy" before either way of losing
                // data, and the timed one before the immediate one.
                RetentionCard(retentionDays = state.retentionDays, onRetentionChange = onRetentionChange)
            }

            item {
                // Last on the screen, and after Backup on purpose: the way out should sit below the
                // way to keep a copy, so the user meets "back up first" before "erase everything".
                // Confirmation is NOT wired here: the dialog is hoisted to the screen below, so its
                // lifetime is not tied to whether this list item happens to be scrolled into view.
                EraseCard(state = erase, onRequest = onRequestErase)
            }

            item {
                SettingsCard(stringResource(R.string.settings_security_title)) {
                    SettingRow(
                        title = stringResource(R.string.settings_app_lock_title),
                        description =
                            stringResource(
                                if (appLockSupported) {
                                    R.string.settings_app_lock_available
                                } else {
                                    R.string.settings_app_lock_unavailable
                                },
                            ),
                        checked = state.appLockEnabled,
                        enabled = appLockSupported,
                        onCheckedChange = onAppLockChange,
                    )
                    SettingRow(
                        title = stringResource(R.string.settings_screen_capture_title),
                        description = stringResource(R.string.settings_screen_capture_description),
                        checked = state.screenCaptureAllowed,
                        onCheckedChange = onScreenCaptureChange,
                    )
                }
            }

            item {
                SettingsCard(stringResource(R.string.settings_sharing_title)) {
                    SettingRow(
                        title = stringResource(R.string.settings_personal_context_title),
                        description = stringResource(R.string.settings_personal_context_description),
                        checked = state.personalContextEnabled,
                        onCheckedChange = onPersonalContextChange,
                    )
                }
            }

            item {
                SettingsCard(stringResource(R.string.settings_storage_title)) {
                    Body(stringResource(R.string.settings_storage_body))
                }
            }
        }

        // Hosted at the screen rather than inside the list item that launches it — a lazy list
        // composes only what is on screen, so a dialog declared in the last item would exist only
        // while that item happens to be scrolled into view.
        EraseConfirmationDialog(state = erase, onCancel = onCancelErase, onConfirm = onConfirmErase)
    }
}

/** Test handle for the settings list — see the scroll note on the LazyColumn above. */
internal const val SETTINGS_LIST_TAG = "settings_list"

/** A titled section. Shared with [BackupCard] so every section renders identically. */
@Composable
internal fun SettingsCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Panel(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}

/**
 * One switch with its explanation. The switch carries the setting's title as its accessibility label —
 * without it TalkBack announces a bare unlabeled toggle, since the text sits in a sibling node
 * Labelling rather than clearing semantics keeps the switch's role and on/off state
 * intact, so it stays operable by TalkBack.
 */
@Composable
internal fun SettingRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Body(description)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
internal fun Body(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MuninTheme.colors.inkSoft,
    )
}

/**
 * Human-facing app name — the enum constant is not user copy. The product names themselves are marked
 * `translatable="false"`: "Instagram Reels" is a brand, not a phrase to translate.
 */
@StringRes
private fun SourceApp.displayNameRes(): Int =
    when (this) {
        SourceApp.INSTAGRAM_REELS -> R.string.app_instagram_reels
        SourceApp.YOUTUBE_SHORTS -> R.string.app_youtube_shorts
        SourceApp.TIKTOK -> R.string.app_tiktok
        SourceApp.SNAPCHAT_SPOTLIGHT -> R.string.app_snapchat_spotlight
        SourceApp.FACEBOOK_REELS -> R.string.app_facebook_reels
        SourceApp.GENERIC -> R.string.app_other
        SourceApp.UNKNOWN -> R.string.app_unknown
        SourceApp.SAMPLE -> R.string.app_sample
    }
