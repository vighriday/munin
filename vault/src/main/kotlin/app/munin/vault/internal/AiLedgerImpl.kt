package app.munin.vault.internal

import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.database.dao.AiEventDao
import app.munin.core.database.entity.AiEventEntity
import app.munin.core.routing.AiLedger
import app.munin.core.routing.LedgerEntry
import app.munin.core.routing.LedgerFinish
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

/**
 * Writes the AI ledger into the encrypted vault. A failed write, for example while the phone is locked,
 * returns null instead of throwing, and the caller then doesn't send the request.
 */
internal class AiLedgerImpl
    @Inject
    constructor(
        private val dao: AiEventDao,
        private val clock: MuninClock,
        private val logger: MuninLogger,
    ) : AiLedger {
        override suspend fun record(entry: LedgerEntry): Long? =
            try {
                dao.insert(entry.toEntity(clock.now().toEpochMilli()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w(TAG, "The AI ledger could not store an event: ${e::class.java.simpleName}")
                null
            }

        override suspend fun finish(
            rowId: Long,
            result: LedgerFinish,
        ): Boolean =
            try {
                dao.finish(
                    seq = rowId,
                    outcome = result.outcome.name,
                    engine = result.engine?.name,
                    modelId = result.modelId,
                    inferenceMode = result.inferenceMode,
                    reasonCodes = result.reasons.joinToString(REASON_SEPARATOR) { it.name },
                    latencyMs = result.latencyMs,
                    stayedOnDevice = result.stayedOnDevice,
                ) == 1
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w(TAG, "The AI ledger could not complete an event: ${e::class.java.simpleName}")
                false
            }

        private fun LedgerEntry.toEntity(now: Long) =
            AiEventEntity(
                occurredAt = now,
                kind = kind.name,
                outcome = outcome.name,
                task = task?.name,
                route = route?.name,
                engine = engine?.name,
                modelId = modelId,
                inferenceMode = inferenceMode,
                reasonCodes = reasons.joinToString(REASON_SEPARATOR) { it.name },
                latencyMs = latencyMs,
                estimatedTokens = estimatedTokens,
                dataOrigin = origin?.name,
                leftDevice = leftDevice,
                destination = destination,
                payload = sent?.text,
                payloadBytes = sent?.byteCount ?: 0,
                payloadSha256 = sent?.sha256,
                memoryObjectId = memoryId,
            )

        private companion object {
            const val TAG = "AiLedger"
        }
    }
