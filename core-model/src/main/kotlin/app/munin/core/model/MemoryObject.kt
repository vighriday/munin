package app.munin.core.model

import java.time.Instant

/**
 * The atomic record of Munin: one watched-content event. Directly-observed system
 * facts (capture timing, source app) are certain; extracted/inferred fields are
 * wrapped in [Asserted] so every one carries confidence + provenance.
 *
 * This is the domain model. Room entities in `:core-database` mirror it and map
 * across the boundary — the domain never sees a `@Entity`.
 */
data class MemoryObject(
    val id: MemoryId,
    val sourceApp: SourceApp,
    val capturedAt: Instant,
    val observationMode: ObservationMode = ObservationMode.UNKNOWN,
    val sessionId: SessionId? = null,
    val creator: CreatorRef? = null,
    val summary: Asserted<String>? = null,
    val transcript: Asserted<String>? = null,
    val onScreenText: Asserted<String>? = null,
    val topic: Asserted<String>? = null,
    val extractionKind: ExtractionKind = ExtractionKind.OTHER,
    val sensitivity: SensitivityCategory = SensitivityCategory.NONE,
    val media: MediaRef? = null,
    /**
     * Content fingerprint used for deduplication. The canonical Memory Object for a
     * given reel is keyed by this, so re-watching the same content upserts the SAME object and
     * increments [watchCount] rather than minting a duplicate. Null when the capture surface
     * exposed no stable content hash (then dedup falls back to the span id).
     */
    val contentFingerprint: String? = null,
    /** How many times this canonical content has been watched. Starts at 1, incremented on rewatch. */
    val watchCount: Int = 1,
    val createdAt: Instant = capturedAt,
    val updatedAt: Instant = capturedAt,
) {
    /** Derived gating level for retention/egress decisions. */
    val sensitivityLevel: SensitivityLevel get() = sensitivity.level
}

/** A reference to the content's creator/author. */
data class CreatorRef(
    val id: CreatorId,
    val handle: String,
    val displayName: String? = null,
)

/**
 * Pointer to the encrypted media blob owned by the Vault. The domain holds only a
 * reference — raw bytes live behind the Vault's encrypted [MediaBlobStore] and
 * never leave the device (hard invariant: 0 bytes raw-media egress).
 */
data class MediaRef(
    val blobId: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long? = null,
)

/**
 * A raw capture event emitted by the Recorder before extraction — the ingestion
 * unit that becomes (or augments) a [MemoryObject].
 */
data class CaptureEvent(
    val id: CaptureEventId,
    val sourceApp: SourceApp,
    val occurredAt: Instant,
    val sessionId: SessionId,
    val onScreenText: String? = null,
    val captionText: String? = null,
    val creatorHandle: String? = null,
    val mediaBlobId: String? = null,
)
