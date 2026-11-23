package app.munin.core.ai.di

import app.munin.core.ai.firebase.AppCheckInstaller
import app.munin.core.ai.firebase.FirebaseAppCheckInstaller
import app.munin.core.ai.firebase.FirebaseRemoteConfigSource
import app.munin.core.ai.firebase.RemoteConfigSource
import app.munin.core.ai.inference.BridgeDeviceStateProvider
import app.munin.core.ai.inference.DeviceStateProvider
import app.munin.core.ai.net.NetworkStateMonitor
import app.munin.core.ai.net.NetworkStateSource
import app.munin.core.ai.ondevice.OnDeviceBridge
import app.munin.core.ai.ondevice.OnDeviceEngineStates
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Binds the Firebase-backed implementations. The app module provides the project configuration and the
 * App Check mode from the build, so a library never reads build secrets.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class AiModule {
    @Binds
    abstract fun appCheckInstaller(impl: FirebaseAppCheckInstaller): AppCheckInstaller

    @Binds
    abstract fun remoteConfigSource(impl: FirebaseRemoteConfigSource): RemoteConfigSource

    @Binds
    abstract fun networkStateSource(impl: NetworkStateMonitor): NetworkStateSource

    @Binds
    abstract fun onDeviceEngineStates(impl: OnDeviceBridge): OnDeviceEngineStates

    @Binds
    abstract fun deviceStateProvider(impl: BridgeDeviceStateProvider): DeviceStateProvider
}
