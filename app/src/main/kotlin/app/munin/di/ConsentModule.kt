package app.munin.di

import app.munin.core.datastore.SettingsDataStore
import app.munin.vault.ExportConsent
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import javax.inject.Singleton

/**
 * Bridges the export **setting** (`SettingsDataStore`, in `:core-datastore`) to the vault's
 * [ExportConsent] gate (in `:vault`) — `:app` is the composition root that sees both, so the two
 * modules stay decoupled (the same seam as [AppLockModule]).
 *
 * Unlike the app-lock gate this is NOT on a hot path (it fronts a query API, not the DEK-unwrap), so
 * it reads the latest setting value per call via `first()` rather than mirroring into an AtomicBoolean.
 * `personal_context_export_enabled` is off by default, so with no user opt-in the gate denies and the
 * [app.munin.vault.PersonalContextApi] returns nothing.
 */
@Module
@InstallIn(SingletonComponent::class)
object ConsentModule {
    @Provides
    @Singleton
    fun exportConsent(settings: SettingsDataStore): ExportConsent =
        ExportConsent { settings.personalContextExportEnabled.first() }
}
