package app.munin.observability.internal

import app.munin.observability.TelemetryBus
import app.munin.observability.model.TelemetryEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [TelemetryBus] over a [MutableSharedFlow] with a bounded replay buffer so a panel that
 * attaches mid-session still sees recent context. `tryEmit` is used so producers on hot
 * paths never suspend or throw; on buffer overflow the *oldest* event is dropped
 * ([BufferOverflow.DROP_OLDEST]) — telemetry is lossy under pressure by design, never
 * back-pressuring the pipeline it observes.
 */
@Singleton
internal class DefaultTelemetryBus
    @Inject
    constructor() : TelemetryBus {
        private val flow =
            MutableSharedFlow<TelemetryEvent>(
                replay = REPLAY,
                extraBufferCapacity = EXTRA_BUFFER,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )

        override fun emit(event: TelemetryEvent) {
            flow.tryEmit(event)
        }

        override val events: Flow<TelemetryEvent> = flow.asSharedFlow()

        private companion object {
            const val REPLAY = 256
            const val EXTRA_BUFFER = 1024
        }
    }
