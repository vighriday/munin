package app.munin.capture

import app.munin.core.common.DispatcherProvider
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.model.SourceApp
import app.munin.recorder.CaptureAppPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The `:app` [CaptureAppPolicy]: the user's per-app capture choices from [SettingsDataStore], cached in
 * memory so the accessibility hot path never blocks on disk.
 *
 * [isEnabled] is called on every capture-relevant accessibility event, so it must be a plain field read;
 * a DataStore flow is `suspend`/IO-backed and cannot be consulted there. A collector keeps [disabled] in
 * sync, and reads see updates promptly because the field is `@Volatile`.
 *
 * Fail-safe direction: until the setting has loaded, every app counts as switched off, because the
 * cache cannot yet know the user's choice and reading an app they turned off is the worse mistake. The
 * first read lands within moments of the process starting. A user's switch-off lands as soon as the
 * setting is written — and capture as a whole still requires the accessibility grant plus a Start.
 */
@Singleton
class SettingsCaptureAppPolicy
    @Inject
    constructor(
        settings: SettingsDataStore,
        dispatchers: DispatcherProvider,
    ) : CaptureAppPolicy {
        /** The apps the user switched off. Null until the setting has been read. */
        @Volatile private var disabled: Set<String>? = null

        private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)

        init {
            settings.disabledSourceApps
                .onEach { disabled = it }
                .launchIn(scope)
        }

        override fun isEnabled(app: SourceApp): Boolean = disabled?.let { app.name !in it } ?: false
    }
