package app.munin.vault.internal

import app.munin.core.common.DispatcherProvider
import app.munin.core.crypto.VaultKeyLostException
import app.munin.core.crypto.VaultResetSignal
import app.munin.core.crypto.isVaultUnavailable
import app.munin.vault.MemoryRepository
import app.munin.vault.VaultCheck
import app.munin.vault.VaultHealth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** [VaultHealth] over the memory count query (the cheapest read that opens the database) and the reset signal. */
internal class VaultHealthImpl
    @Inject
    constructor(
        private val memories: MemoryRepository,
        private val resetSignal: VaultResetSignal,
        private val dispatchers: DispatcherProvider,
    ) : VaultHealth {
        override suspend fun check(): VaultCheck =
            withContext(dispatchers.io) {
                try {
                    memories.observeCount().first()
                    VaultCheck.Ready
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val lost =
                        generateSequence<Throwable>(e) { it.cause }
                            .filterIsInstance<VaultKeyLostException>()
                            .firstOrNull()
                    when {
                        lost != null -> VaultCheck.KeyLost(lost.reason)
                        e.isVaultUnavailable() -> VaultCheck.Locked
                        else -> throw e
                    }
                }
            }

        override val freshVaultStarted: StateFlow<Boolean> = resetSignal.wasReset

        override fun acknowledgeFreshVault() = resetSignal.acknowledge()
    }
