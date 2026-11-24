package app.munin.setup

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.core.common.DispatcherProvider
import app.munin.core.ml.provision.InstallOutcome
import app.munin.core.ml.provision.InstallableModel
import app.munin.core.ml.provision.ModelInstaller
import app.munin.core.ml.provision.ModelStatus
import app.munin.observability.AuditTrail
import app.munin.observability.TelemetryBus
import app.munin.observability.lifecycle
import app.munin.observability.model.AuditRecord
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.recorder.RecorderRepository
import app.munin.recorder.projection.ProjectionController
import app.munin.recorder.service.CaptureService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import javax.inject.Inject

/**
 * Backs the one control surface that turns Munin on, and the running account of what it did.
 *
 * Every reading here is taken from the subsystem that owns it — the capture service's own flow, the
 * projection controller's own token state, the provisioner's own on-disk verification. Nothing is
 * remembered in a preference and replayed, because a preference can disagree with reality and this
 * panel exists precisely to be the thing that does not. The same rule the God View is held to.
 *
 * The activity log is the real audit trail, not a second one written for the UI. Actions taken here
 * are emitted onto the same [TelemetryBus] every other subsystem uses, so they appear in the log by
 * the ordinary path rather than by being appended locally.
 */
@HiltViewModel
class SetupConsoleViewModel
    @Inject
    constructor(
        recorder: RecorderRepository,
        projection: ProjectionController,
        auditTrail: AuditTrail,
        private val modelInstaller: ModelInstaller,
        private val telemetry: TelemetryBus,
        private val dispatchers: DispatcherProvider,
        @ApplicationContext private val context: Context,
    ) : ViewModel() {
        /**
         * The accessibility grant lives in `Settings.Secure`, not in our process, and has no
         * callback — so it is pushed in from the composable's resume hook rather than observed.
         */
        private val accessibilityGranted = MutableStateFlow(false)

        /** Read from the system on every resume, for the same reason: it has no callback either. */
        private val notificationsAllowed = MutableStateFlow(CaptureService.canShowIndicator(context))

        /**
         * Null until the model list has actually been read. The plan turns this into
         * [StageState.CHECKING] rather than guessing, because an empty list and "this tier runs no
         * models" are different facts and only one of them is knowable before the read completes.
         */
        private val models = MutableStateFlow<List<InstallableModel>?>(null)
        private val installing = MutableStateFlow(false)

        /**
         * Serializes model work. Two things needed it: a double-tapped install could run the picker
         * stream twice against the same destination, and a refresh racing an install could publish
         * a pre-install snapshot after the install finished, leaving the row reading "Not set up"
         * for a file that is on disk.
         */
        private val modelMutex = Mutex()

        private val _lastOutcome = MutableStateFlow<InstallOutcome?>(null)

        /** Result of the most recent model install, so the console can report it and then clear it. */
        val lastOutcome: StateFlow<InstallOutcome?> = _lastOutcome.asStateFlow()

        /** The whole ordered picture, recomputed whenever any underlying signal moves. */
        val plan: StateFlow<SetupPlan> =
            combine(
                combine(accessibilityGranted, notificationsAllowed, ::Pair),
                recorder.isCapturing,
                models,
                installing,
                projection.isProjecting,
            ) { (granted, notifications), capturing, required, busy, projecting ->
                setupPlan(
                    SetupSignals(
                        accessibilityGranted = granted,
                        notificationsAllowed = notifications,
                        capturing = capturing,
                        modelsKnown = required != null,
                        modelsRequired = required?.size ?: 0,
                        modelsReady = required?.count { it.status == ModelStatus.READY } ?: 0,
                        installInProgress = busy,
                        visualCaptureOn = projecting,
                    ),
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = setupPlan(SetupSignals()),
            )

        /** The tail of the real audit trail — what Munin has been doing, in its own words. */
        val activity: StateFlow<List<AuditRecord>> =
            auditTrail.observeRecent(LOG_LINES)
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                    initialValue = emptyList(),
                )

        init {
            refreshModels()
        }

        /**
         * Re-read the accessibility grant. Called from the composable on every resume, because the
         * user leaves the app to change it and there is no other way to learn that they did.
         */
        fun onAccessibilityChanged(granted: Boolean) {
            accessibilityGranted.value = granted
        }

        /** Re-read whether Android will show the capture notification. Called on every resume. */
        fun refreshNotifications() {
            notificationsAllowed.value = CaptureService.canShowIndicator(context)
        }

        /**
         * Re-read which models are present and verified.
         *
         * Called on every resume, not only at construction. Settings keeps its own model card, and
         * Home's back-stack entry survives tab switches for the whole session — so a model installed
         * in Settings would otherwise leave this console offering to install a file already on disk
         * for as long as the app stayed open.
         */
        fun refreshModels() {
            viewModelScope.launch {
                val fresh = modelMutex.withLock { withContext(dispatchers.io) { modelInstaller.requiredModels() } }
                models.value = fresh
            }
        }

        /**
         * The next model file to ask the user for, or null when the tier needs none or all are
         * ready. Driving the picker from this rather than from a row the user tapped is what lets
         * one button stand in for a list.
         */
        fun nextModelFileName(): String? = models.value?.firstOrNull { it.status != ModelStatus.READY }?.fileName

        /**
         * Install a user-picked file as [fileName]. The bytes go through the provisioner's ordinary
         * copy-verify-publish path, so a hand-supplied file is treated no more leniently than any
         * other source.
         *
         * [failedMessage] and [outcomeMessage] are supplied by the caller already localized: this
         * class has no business formatting user-visible text, and the audit trail is read by a person
         * on the console rather than only by a developer in a log.
         */
        fun install(
            fileName: String,
            uri: Uri,
            failedMessage: String,
            outcomeMessage: (InstallOutcome) -> String,
        ) {
            if (installing.value) return
            viewModelScope.launch {
                installing.value = true
                _lastOutcome.value = null
                val outcome =
                    try {
                        modelMutex.withLock {
                            withContext(dispatchers.io) {
                                context.contentResolver.openInputStream(uri)?.use { stream ->
                                    modelInstaller.install(fileName, stream)
                                } ?: InstallOutcome.UNREADABLE
                            }
                        }
                    } catch (e: CancellationException) {
                        // Leaving `installing` true here would strand the console on a progress row
                        // for the rest of the process's life.
                        installing.value = false
                        throw e
                    } catch (e: Exception) {
                        // A picker URI can be revoked between selection and read, and a copy of a
                        // large file can fail for reasons the provisioner never sees. Report it as
                        // unreadable rather than letting the console hang on "installing".
                        note(failedMessage, HealthState.FAILED)
                        InstallOutcome.UNREADABLE
                    }
                installing.value = false
                _lastOutcome.value = outcome
                note(
                    outcomeMessage(outcome),
                    if (outcome == InstallOutcome.INSTALLED) HealthState.HEALTHY else HealthState.FAILED,
                )
                refreshModels()
            }
        }

        /** Clear the install result once the user has seen it. */
        fun dismissOutcome() {
            _lastOutcome.value = null
        }

        /**
         * Record a console action on the shared bus so it reaches the audit trail like anything else.
         *
         * [state] is load-bearing rather than decorative. `lifecycle` maps ONLY
         * [HealthState.FAILED] to [app.munin.observability.model.Severity.ERROR] — every other
         * state, DEGRADED included, lands on INFO. So a failure reported as DEGRADED would render
         * identically to a success, which is why failures here are FAILED.
         */
        fun note(
            message: String,
            state: HealthState = HealthState.HEALTHY,
        ) {
            telemetry.lifecycle(
                component = ComponentType.ML_ENGINE,
                label = "setup",
                state = state,
                now = Instant.now(),
                message = message,
            )
        }

        private companion object {
            /** How many audit lines the console shows. Enough to see a session, short enough to scan. */
            const val LOG_LINES = 40

            /** Keep the flows warm briefly across a rotation instead of restarting them. */
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }
