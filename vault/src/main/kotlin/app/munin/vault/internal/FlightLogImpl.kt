package app.munin.vault.internal

import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.database.dao.AiEventDao
import app.munin.core.database.entity.AiEventEntity
import app.munin.core.database.entity.AiFlightFact
import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiTask
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.LedgerEventKind
import app.munin.core.routing.LedgerOutcome
import app.munin.core.routing.ReasonCode
import app.munin.vault.FlightFact
import app.munin.vault.FlightLog
import app.munin.vault.FlightRecord
import app.munin.vault.FlightTotals
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Reads the ledger rows [AiLedgerImpl] wrote. A value this build doesn't know reads as null, never as a guess. */
internal class FlightLogImpl
    @Inject
    constructor(
        private val dao: AiEventDao,
        private val clock: MuninClock,
        private val dispatchers: DispatcherProvider,
    ) : FlightLog {
        override fun observeFlights(limit: Int): Flow<List<FlightRecord>> =
            dao.observeFlights(limit).map { rows -> rows.map { it.toRecord() } }.flowOn(dispatchers.io)

        override fun observeStayed(limit: Int): Flow<List<FlightRecord>> =
            dao.observeStayedOnDevice(limit).map { rows -> rows.map { it.toRecord() } }.flowOn(dispatchers.io)

        override fun observeTotals(): Flow<FlightTotals> =
            dao
                .observeFlightFacts()
                .map { rows -> FlightTotals.of(rows.map { it.toFact() }, clock.now().toEpochMilli()) }
                .flowOn(dispatchers.io)

        private fun AiEventEntity.toRecord() =
            FlightRecord(
                seq = seq,
                occurredAtMs = occurredAt,
                kind = enumOrNull<LedgerEventKind>(kind),
                outcome = enumOrNull<LedgerOutcome>(outcome),
                task = enumOrNull<AiTask>(task),
                engine = enumOrNull<AiEngine>(engine),
                modelId = modelId,
                inferenceMode = inferenceMode,
                reasons = reasons(reasonCodes),
                origin = enumOrNull<DataOrigin>(dataOrigin),
                leftDevice = leftDevice,
                destination = destination,
                payload = payload,
                payloadBytes = payloadBytes,
                payloadSha256 = payloadSha256,
            )

        private fun AiFlightFact.toFact() =
            FlightFact(
                occurredAtMs = occurredAt,
                kind = enumOrNull<LedgerEventKind>(kind),
                task = enumOrNull<AiTask>(task),
                origin = enumOrNull<DataOrigin>(dataOrigin),
                reasons = reasons(reasonCodes),
                payloadBytes = payloadBytes,
            )

        private fun reasons(stored: String): List<ReasonCode> =
            stored.split(REASON_SEPARATOR).mapNotNull { name -> enumOrNull<ReasonCode>(name.trim()) }

        private inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? =
            name?.let { stored -> enumValues<E>().firstOrNull { it.name == stored } }
    }
