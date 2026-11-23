package app.munin.core.routing

import app.munin.core.model.RunnerTier
import java.security.MessageDigest

/** What actually produced an answer. The ledger stores it and provenance chips show it. */
enum class AiEngine(
    val runnerTier: RunnerTier,
) {
    NANO(RunnerTier.ON_DEVICE_HIGH),
    GEMMA(RunnerTier.ON_DEVICE_HIGH),
    CLOUD(RunnerTier.CLOUD_OPTIN),
    RULES(RunnerTier.ON_DEVICE_LOW),
    ;

    companion object {
        private const val NANO_MODEL_PREFIX = "gemini-nano"

        /** The engine behind a stored field, from the tier and model id its provenance recorded. */
        fun of(
            tier: RunnerTier,
            modelId: String?,
        ): AiEngine =
            when (tier) {
                RunnerTier.CLOUD_OPTIN -> CLOUD
                RunnerTier.ON_DEVICE_LOW -> RULES
                RunnerTier.ON_DEVICE_HIGH -> if (modelId?.startsWith(NANO_MODEL_PREFIX) == true) NANO else GEMMA
            }
    }
}

/** What a ledger row records. */
enum class LedgerEventKind {
    /** One AI task, on the device or in the cloud. */
    AI_CALL,

    /** A request for a public model file. */
    MODEL_DOWNLOAD,

    /** A Remote Config fetch. */
    CONFIG_FETCH,

    /** A card the user chose to share. */
    CARD_SHARE,
}

/**
 * How an event ended. A row is written as [REQUESTED] before anything is sent, so a request the app died
 * during still shows as sent.
 */
enum class LedgerOutcome {
    REQUESTED,
    SERVED,
    FAILED,

    /** The rules gave an interim answer and the work waits for the app to be open. */
    DEFERRED,

    /** Excluded content: nothing processed it. */
    REFUSED,
}

/** The exact text that left the phone, with its size in bytes and its SHA-256 digest. */
data class SentPayload(
    val text: String,
) {
    val byteCount: Long
    val sha256: String

    init {
        val bytes = text.toByteArray(Charsets.UTF_8)
        byteCount = bytes.size.toLong()
        sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

/**
 * One event for the AI ledger. [destination] names where a request went, and an event without one stayed
 * on the phone. Only a cloud AI call carries [sent].
 */
data class LedgerEntry(
    val kind: LedgerEventKind,
    val destination: String? = null,
    val outcome: LedgerOutcome = LedgerOutcome.REQUESTED,
    val task: AiTask? = null,
    val route: Route? = null,
    val engine: AiEngine? = null,
    val modelId: String? = null,
    val inferenceMode: String? = null,
    val reasons: List<ReasonCode> = emptyList(),
    val latencyMs: Long? = null,
    val estimatedTokens: Int? = null,
    val origin: DataOrigin? = null,
    val sent: SentPayload? = null,
    val memoryId: String? = null,
) {
    val leftDevice: Boolean get() = destination != null

    companion object {
        /** A request for a public model file. It carries nothing about the user. */
        fun modelDownload(
            modelId: String,
            destination: String,
        ) = LedgerEntry(kind = LedgerEventKind.MODEL_DOWNLOAD, destination = destination, modelId = modelId)

        /** A Remote Config fetch. It carries nothing from the user's memories. */
        fun configFetch(destination: String) =
            LedgerEntry(kind = LedgerEventKind.CONFIG_FETCH, destination = destination)
    }
}

/**
 * How a call that was recorded before it ran ended. [stayedOnDevice] means an on-device engine answered
 * and nothing was sent, so the row stops counting as a request that left and its stored payload is
 * erased. Otherwise the row keeps its destination and payload, because the data may have left.
 */
data class LedgerFinish(
    val outcome: LedgerOutcome,
    val engine: AiEngine?,
    val modelId: String?,
    val inferenceMode: String?,
    val reasons: List<ReasonCode>,
    val latencyMs: Long,
    val stayedOnDevice: Boolean,
)

/**
 * The record of what Munin's AI did and of everything that left the phone. A request that leaves the
 * phone is recorded first, and a request the ledger can't record is not sent, so the record has no gaps.
 */
interface AiLedger {
    /** Stores [entry] and returns its row id, or null if it could not be stored. */
    suspend fun record(entry: LedgerEntry): Long?

    /** Completes the row [rowId] with how the call ended. Returns false if it could not be stored. */
    suspend fun finish(
        rowId: Long,
        result: LedgerFinish,
    ): Boolean
}
