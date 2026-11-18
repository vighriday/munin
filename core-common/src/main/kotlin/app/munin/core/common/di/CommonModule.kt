package app.munin.core.common.di

import app.munin.core.common.AndroidLogger
import app.munin.core.common.DefaultDispatcher
import app.munin.core.common.DefaultDispatcherProvider
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.IoDispatcher
import app.munin.core.common.MainDispatcher
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.common.SystemClock
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class CommonBindingsModule {
    @Binds
    @Singleton
    abstract fun clock(impl: SystemClock): MuninClock

    @Binds
    @Singleton
    abstract fun logger(impl: AndroidLogger): MuninLogger

    @Binds
    @Singleton
    abstract fun dispatchers(impl: DefaultDispatcherProvider): DispatcherProvider
}

@Module
@InstallIn(SingletonComponent::class)
object DispatchersModule {
    @Provides
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @DefaultDispatcher
    fun provideDefaultDispatcher(): CoroutineDispatcher = Dispatchers.Default

    @Provides
    @MainDispatcher
    fun provideMainDispatcher(): CoroutineDispatcher = Dispatchers.Main
}
