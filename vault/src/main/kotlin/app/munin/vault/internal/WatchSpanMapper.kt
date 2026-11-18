package app.munin.vault.internal

import app.munin.core.database.entity.WatchSpanEntity
import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import app.munin.core.model.InteractionKind
import app.munin.core.model.MemoryId
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId

// Boundary mapping between the domain `WatchSpan` and its Room entity. Interactions are a
// CSV of enum names; frame bytes are never persisted (only the count) — frames are ephemeral.

internal fun WatchSpan.toEntity(memoryId: String? = null): WatchSpanEntity =
    WatchSpanEntity(
        id = id.value,
        sessionId = sessionId.value,
        memoryId = memoryId,
        sourceApp = sourceApp.name,
        enterAt = enterAt.toEpochMilli(),
        exitAt = exitAt.toEpochMilli(),
        dwellMs = dwellMs,
        loopCount = loopCount,
        wasReplayed = wasReplayed,
        interacted = interacted,
        interactions = interactions.joinToString(",") { it.name },
        exitVelocity = exitVelocity,
        contentHash = contentHash,
        creatorHandle = creatorHandle,
        captionText = captionText,
        isAd = isAd,
        frameCount = frames.size,
        dwellBucket = attention.dwellBucket.name,
        deviceStillness = attention.deviceStillness,
        attentionScore = attention.score,
    )

internal fun WatchSpanEntity.toDomain(): WatchSpan =
    WatchSpan(
        id = WatchSpanId(id),
        sessionId = SessionId(sessionId),
        sourceApp = enumOrWatch(sourceApp, SourceApp.UNKNOWN),
        enterAt = java.time.Instant.ofEpochMilli(enterAt),
        exitAt = java.time.Instant.ofEpochMilli(exitAt),
        dwellMs = dwellMs,
        loopCount = loopCount,
        wasReplayed = wasReplayed,
        interacted = interacted,
        interactions = parseInteractions(interactions),
        exitVelocity = exitVelocity,
        contentHash = contentHash,
        creatorHandle = creatorHandle,
        captionText = captionText,
        isAd = isAd,
        // frame bytes are ephemeral; only the count was persisted, so no refs on read
        frames = emptyList(),
        attention =
            AttentionSignals(
                dwellBucket = enumOrWatch(dwellBucket, DwellBucket.SKIPPED),
                wasReplayed = wasReplayed,
                interacted = interacted,
                deviceStillness = deviceStillness,
                exitVelocity = exitVelocity,
                score = attentionScore,
            ),
        memoryId = memoryId?.let(::MemoryId),
    )

private fun parseInteractions(csv: String): Set<InteractionKind> =
    csv.split(",")
        .filter { it.isNotBlank() }
        .mapNotNull { name -> runCatching { enumValueOf<InteractionKind>(name) }.getOrNull() }
        .toSet()

private inline fun <reified T : Enum<T>> enumOrWatch(
    name: String,
    default: T,
): T = runCatching { enumValueOf<T>(name) }.getOrDefault(default)
