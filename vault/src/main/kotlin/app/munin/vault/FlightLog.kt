package app.munin.vault

import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiTask
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.LedgerEventKind
import app.munin.core.routing.LedgerOutcome
import app.munin.core.routing.ReasonCode
import kotlinx.coroutines.flow.Flow

/**
 * One row of the AI ledger, as the Flights screen shows it. A row that [leftDevice] names its
 * [destination], and a cloud AI call also keeps [payload]: the prompt Munin handed to Firebase AI Logic
 * (its system instruction, a blank line, then the user prompt), with its UTF-8 size and SHA-256 digest.
 * It is that logical prompt, not the HTTP body the SDK serialized around it.
 */
data class FlightRecord(
    val seq: Long,
    val occurredAtMs: Long,
    val kind: LedgerEventKind?,
    val outcome: LedgerOutcome?,
    val task: AiTask?,
    val engine: AiEngine?,
    val modelId: String?,
    /** The Firebase AI Logic inference mode the request ran under, when it had one. */
    val inferenceMode: String?,
    val reasons: List<ReasonCode>,
    val origin: DataOrigin?,
    val leftDevice: Boolean,
    val destination: String?,
    val payload: String?,
    val payloadBytes: Long,
    val payloadSha256: String?,
)

/** The facts about one request that left the phone that the totals need, without its text. */
data class FlightFact(
    val occurredAtMs: Long,
    val kind: LedgerEventKind?,
    val task: AiTask?,
    val origin: DataOrigin?,
    val reasons: List<ReasonCode>,
    val payloadBytes: Long,
)

/**
 * What left the phone, added up from the ledger rows rather than asserted, so "0 B of your history" is
 * a measurement that would stop being zero if the code ever broke the promise. The same totals the web
 * shows.
 */
data class FlightTotals(
    /** Bytes of the user's own history or habits sent whole. By design always 0. */
    val historyBytes: Long = 0,
    /** Image frames sent. By design always 0. */
    val imagesSent: Int = 0,
    /** Requests that carried a creator's words in the last seven days. */
    val captionsThisWeek: Int = 0,
    /** Reduced personal requests Boost sent: totals, or a typed question on its own. */
    val minimizedRequests: Int = 0,
    val totalRequests: Int = 0,
) {
    companion object {
        private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

        fun of(
            flights: List<FlightFact>,
            nowMs: Long,
        ): FlightTotals {
            val aiCalls = flights.filter { it.kind == LedgerEventKind.AI_CALL }
            return FlightTotals(
                historyBytes =
                    aiCalls
                        .filter { it.origin.isUsers() && ReasonCode.CLOUD_MINIMIZED_BOOST !in it.reasons }
                        .sumOf { it.payloadBytes },
                imagesSent = aiCalls.count { it.task == AiTask.FRAME_DESCRIBE || it.origin == DataOrigin.PIXELS },
                captionsThisWeek =
                    aiCalls.count { it.origin == DataOrigin.CREATOR_TEXT && nowMs - it.occurredAtMs < WEEK_MS },
                minimizedRequests = aiCalls.count { ReasonCode.CLOUD_MINIMIZED_BOOST in it.reasons },
                totalRequests = flights.size,
            )
        }

        private fun DataOrigin?.isUsers(): Boolean =
            this == DataOrigin.USER_PRIVATE || this == DataOrigin.USER_AGGREGATE
    }
}

/** Reads the AI ledger for the Flights screen. Writing it is [app.munin.core.routing.AiLedger]'s job. */
interface FlightLog {
    /** Every request that left the phone, newest first. */
    fun observeFlights(limit: Int = DEFAULT_LIMIT): Flow<List<FlightRecord>>

    /** AI calls that stayed on the phone, newest first. */
    fun observeStayed(limit: Int = DEFAULT_LIMIT): Flow<List<FlightRecord>>

    /** The totals over every request that left the phone, recomputed as the ledger changes. */
    fun observeTotals(): Flow<FlightTotals>

    companion object {
        const val DEFAULT_LIMIT = 200
    }
}
