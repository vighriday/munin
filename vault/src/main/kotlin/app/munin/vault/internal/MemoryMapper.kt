package app.munin.vault.internal

import app.munin.core.database.entity.MemoryFtsEntity
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.PersistedProvenance
import app.munin.core.model.Asserted
import app.munin.core.model.Confidence
import app.munin.core.model.CreatorId
import app.munin.core.model.CreatorRef
import app.munin.core.model.ExtractionKind
import app.munin.core.model.MediaRef
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.Modality
import app.munin.core.model.ObservationMode
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SensitivityCategory
import app.munin.core.model.SessionId
import app.munin.core.model.SignalState
import app.munin.core.model.SourceApp
import java.time.Instant

// Boundary mapping between the domain `MemoryObject` and the Room entity. The domain never sees a
// `@Entity`. Per-field provenance is now PERSISTED as an @Embedded envelope per
// asserted field and read back truthfully — the Vault no longer discards provenance on write and
// fabricates a fixed stub on read.

internal fun MemoryObject.toEntity(): MemoryObjectEntity =
    MemoryObjectEntity(
        id = id.value,
        contentFingerprint = contentFingerprint,
        watchCount = watchCount,
        sourceApp = sourceApp.name,
        capturedAt = capturedAt.toEpochMilli(),
        observationMode = observationMode.name,
        sessionId = sessionId?.value,
        creatorId = creator?.id?.value,
        creatorHandle = creator?.handle,
        summary = summary?.value,
        summaryProvenance = summary.toPersisted(),
        transcript = transcript?.value,
        transcriptProvenance = transcript.toPersisted(),
        onScreenText = onScreenText?.value,
        onScreenTextProvenance = onScreenText.toPersisted(),
        topic = topic?.value,
        topicProvenance = topic.toPersisted(),
        extractionKind = extractionKind.name,
        sensitivityCategory = sensitivity.name,
        mediaBlobId = media?.blobId,
        mediaMime = media?.mimeType,
        mediaSize = media?.sizeBytes,
        mediaDurationMs = media?.durationMs,
        createdAt = createdAt.toEpochMilli(),
        updatedAt = updatedAt.toEpochMilli(),
    )

internal fun MemoryObjectEntity.toDomain(): MemoryObject =
    MemoryObject(
        id = MemoryId(id),
        contentFingerprint = contentFingerprint,
        watchCount = watchCount,
        sourceApp = enumOr(sourceApp, SourceApp.UNKNOWN),
        capturedAt = Instant.ofEpochMilli(capturedAt),
        observationMode = enumOr(observationMode, ObservationMode.UNKNOWN),
        sessionId = sessionId?.let { SessionId(it) },
        creator =
            creatorHandle?.let { handle ->
                CreatorRef(id = creatorId?.let(::CreatorId) ?: CreatorId.new(), handle = handle)
            },
        summary = summary?.let { asserted(it, summaryProvenance) },
        transcript = transcript?.let { asserted(it, transcriptProvenance) },
        onScreenText = onScreenText?.let { asserted(it, onScreenTextProvenance) },
        topic = topic?.let { asserted(it, topicProvenance) },
        extractionKind = enumOr(extractionKind, ExtractionKind.OTHER),
        sensitivity = enumOr(sensitivityCategory, SensitivityCategory.NONE),
        media =
            mediaBlobId?.let { blob ->
                MediaRef(
                    blobId = blob,
                    mimeType = mediaMime ?: "application/octet-stream",
                    sizeBytes = mediaSize ?: 0L,
                    durationMs = mediaDurationMs,
                )
            },
        createdAt = Instant.ofEpochMilli(createdAt),
        updatedAt = Instant.ofEpochMilli(updatedAt),
    )

/**
 * The FTS row mirroring a Memory Object's searchable text (Recall lexical leg).
 *
 * Row identity is enforced by the DAO deleting any prior FTS row for this memory_id inside the atomic
 * upsert, so the rowid value no longer has to be collision-free to be correct. The rowid is still
 * derived deterministically from the memory id (a rewrite maps to the same rowid), but now over the
 * FULL 64-bit hash rather than the old 31-bit fold — belt-and-suspenders against any path
 * that still keys on rowid, since a 31-bit space collides with ~50% probability at only ~54k memories.
 */
internal fun MemoryObject.toFtsEntity(): MemoryFtsEntity =
    MemoryFtsEntity(
        rowId = ftsRowId(id.value),
        memoryId = id.value,
        summary = summary?.value,
        transcript = transcript?.value,
        onScreenText = onScreenText?.value,
        topic = topic?.value,
    )

/**
 * Deterministic positive 64-bit rowid from a memory id — same id always maps to the same FTS row.
 * Uses a full 64-bit FNV-1a fold (not String.hashCode, which is 31-bit) so the rowid space is
 * collision-resistant at any realistic corpus size; the top bit is cleared to keep it positive.
 */
internal fun ftsRowId(memoryId: String): Long {
    var hash = -0x340d631b7bdddcdbL // FNV-1a 64-bit offset basis
    for (c in memoryId) {
        hash = hash xor c.code.toLong()
        hash *= 0x100000001b3L // FNV-1a 64-bit prime
    }
    return hash and 0x7FFF_FFFF_FFFF_FFFFL // clear sign bit → positive
}

/** Flatten an asserted field's real provenance for storage. Absent field ⇒ ABSENT (claims nothing). */
private fun Asserted<String>?.toPersisted(): PersistedProvenance {
    val a = this ?: return PersistedProvenance.ABSENT
    val p = a.provenance
    return PersistedProvenance(
        modality = p.modality.name,
        modelId = p.modelId,
        runnerTier = p.runnerTier.name,
        extractorVersion = p.extractorVersion,
        confidence = a.confidence.value,
        signalState = a.signalState.name,
        capturedAt = p.capturedAt.toEpochMilli(),
    )
}

/** Rehydrate an asserted field from its PERSISTED provenance — the real stored origin, not a stub. */
private fun asserted(
    value: String,
    prov: PersistedProvenance,
): Asserted<String> =
    Asserted(
        value = value,
        confidence = Confidence(prov.confidence ?: 1f),
        signalState = enumOr(prov.signalState ?: SignalState.OK.name, SignalState.OK),
        provenance =
            Provenance(
                modality = enumOr(prov.modality ?: Modality.FUSED.name, Modality.FUSED),
                modelId = prov.modelId,
                // Honest floor when a persisted provenance carries no runner tier: a missing
                // tier must not be silently promoted to HIGH.
                runnerTier = enumOr(prov.runnerTier ?: RunnerTier.ON_DEVICE_LOW.name, RunnerTier.ON_DEVICE_LOW),
                evidenceSpan = null,
                extractorVersion = prov.extractorVersion ?: "unknown",
                capturedAt = prov.capturedAt?.let(Instant::ofEpochMilli) ?: Instant.EPOCH,
            ),
    )

private inline fun <reified T : Enum<T>> enumOr(
    name: String,
    default: T,
): T = runCatching { enumValueOf<T>(name) }.getOrDefault(default)
