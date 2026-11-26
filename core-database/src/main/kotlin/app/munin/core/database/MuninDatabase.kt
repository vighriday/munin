package app.munin.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.munin.core.database.dao.AiEventDao
import app.munin.core.database.dao.AuditDao
import app.munin.core.database.dao.CaptureEventDao
import app.munin.core.database.dao.CaptureSessionDao
import app.munin.core.database.dao.CardFieldDao
import app.munin.core.database.dao.EmbeddingDao
import app.munin.core.database.dao.FieldRedactionDao
import app.munin.core.database.dao.GraphEdgeDao
import app.munin.core.database.dao.GraphNodeDao
import app.munin.core.database.dao.IngestionJobDao
import app.munin.core.database.dao.MediaSignalDao
import app.munin.core.database.dao.MemoryDao
import app.munin.core.database.dao.RevisitDao
import app.munin.core.database.dao.UnlinkedSpanDao
import app.munin.core.database.dao.VectorEmbeddingDao
import app.munin.core.database.dao.WatchSpanDao
import app.munin.core.database.entity.AiEventEntity
import app.munin.core.database.entity.AuditEntity
import app.munin.core.database.entity.CaptureEventEntity
import app.munin.core.database.entity.CaptureSessionEntity
import app.munin.core.database.entity.CardFieldEntity
import app.munin.core.database.entity.EmbeddingEntity
import app.munin.core.database.entity.FieldRedactionEntity
import app.munin.core.database.entity.GraphEdgeEntity
import app.munin.core.database.entity.GraphNodeEntity
import app.munin.core.database.entity.IngestionJobEntity
import app.munin.core.database.entity.MediaSignalEntity
import app.munin.core.database.entity.MemoryFtsEntity
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.RevisitStateEntity
import app.munin.core.database.entity.VectorEmbeddingEntity
import app.munin.core.database.entity.WatchSpanEntity

/**
 * The encrypted system-of-record database. Opened over SQLCipher (see
 * `DatabaseModule`), so the file on disk is ciphertext. Derived structures (the
 * FTS5 index, the vector index) are rebuildable from these source tables.
 */
@Database(
    entities = [
        MemoryObjectEntity::class,
        CaptureEventEntity::class,
        GraphEdgeEntity::class,
        GraphNodeEntity::class,
        AuditEntity::class,
        WatchSpanEntity::class,
        IngestionJobEntity::class,
        EmbeddingEntity::class,
        MemoryFtsEntity::class,
        CaptureSessionEntity::class,
        VectorEmbeddingEntity::class,
        MediaSignalEntity::class,
        CardFieldEntity::class,
        RevisitStateEntity::class,
        FieldRedactionEntity::class,
        AiEventEntity::class,
    ],
    version = 12,
    exportSchema = true,
)
abstract class MuninDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao

    abstract fun captureEventDao(): CaptureEventDao

    abstract fun graphEdgeDao(): GraphEdgeDao

    abstract fun graphNodeDao(): GraphNodeDao

    abstract fun auditDao(): AuditDao

    abstract fun watchSpanDao(): WatchSpanDao

    abstract fun ingestionJobDao(): IngestionJobDao

    abstract fun embeddingDao(): EmbeddingDao

    abstract fun captureSessionDao(): CaptureSessionDao

    abstract fun vectorEmbeddingDao(): VectorEmbeddingDao

    abstract fun mediaSignalDao(): MediaSignalDao

    abstract fun cardFieldDao(): CardFieldDao

    abstract fun fieldRedactionDao(): FieldRedactionDao

    abstract fun revisitDao(): RevisitDao

    abstract fun aiEventDao(): AiEventDao

    abstract fun unlinkedSpanDao(): UnlinkedSpanDao

    companion object {
        const val NAME = "munin.db"

        /**
         * v1 → v2: add the append-only `audit_log` table (observability trail) and its
         * indices. Column set + index names match [AuditEntity] exactly so Room's schema
         * validation passes. Additive only — no existing data is touched.
         */
        val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `audit_log` (" +
                            "`seq` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`occurredAt` INTEGER NOT NULL, " +
                            "`kind` TEXT NOT NULL, " +
                            "`component` TEXT NOT NULL, " +
                            "`label` TEXT NOT NULL, " +
                            "`state` TEXT NOT NULL, " +
                            "`severity` TEXT NOT NULL, " +
                            "`message` TEXT, " +
                            "`sessionId` TEXT, " +
                            "`correlationId` TEXT, " +
                            "`attributes` TEXT NOT NULL)",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_log_occurredAt` ON `audit_log` (`occurredAt`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_log_component` ON `audit_log` (`component`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_log_severity` ON `audit_log` (`severity`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_log_sessionId` ON `audit_log` (`sessionId`)")
                }
            }

        /**
         * v2 → v3: add the Recorder/Vault tables — `watch_span` (per-reel attention record),
         * `ingestion_job` (durable enrichment queue), and `memory_embedding` (vector index).
         * Column sets, types (Boolean→INTEGER, Float→REAL, ByteArray→BLOB), and index names
         * mirror the entities exactly so Room's schema validation passes. Additive only.
         */
        val MIGRATION_2_3 =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // watch_span
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `watch_span` (" +
                            "`id` TEXT NOT NULL, `session_id` TEXT NOT NULL, `memory_id` TEXT, " +
                            "`source_app` TEXT NOT NULL, `enter_at` INTEGER NOT NULL, " +
                            "`exit_at` INTEGER NOT NULL, `dwell_ms` INTEGER NOT NULL, " +
                            "`loop_count` INTEGER NOT NULL, `was_replayed` INTEGER NOT NULL, " +
                            "`interacted` INTEGER NOT NULL, `interactions` TEXT NOT NULL, " +
                            "`exit_velocity` REAL NOT NULL, `content_hash` TEXT, `creator_handle` TEXT, " +
                            "`caption_text` TEXT, `is_ad` INTEGER NOT NULL, `frame_count` INTEGER NOT NULL, " +
                            "`dwell_bucket` TEXT NOT NULL, `device_stillness` REAL NOT NULL, " +
                            "`attention_score` REAL NOT NULL, PRIMARY KEY(`id`))",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_watch_span_session_id` ON `watch_span` (`session_id`)",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_watch_span_memory_id` ON `watch_span` (`memory_id`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_watch_span_enter_at` ON `watch_span` (`enter_at`)")

                    // ingestion_job
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `ingestion_job` (" +
                            "`id` TEXT NOT NULL, `idempotency_key` TEXT NOT NULL, " +
                            "`watch_span_id` TEXT, `memory_id` TEXT, " +
                            "`status` TEXT NOT NULL, `attempts` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, " +
                            "`updated_at` INTEGER NOT NULL, `next_attempt_at` INTEGER NOT NULL, `last_error` TEXT, " +
                            "PRIMARY KEY(`id`))",
                    )
                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_ingestion_job_idempotency_key` " +
                            "ON `ingestion_job` (`idempotency_key`)",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_ingestion_job_status` ON `ingestion_job` (`status`)")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_ingestion_job_next_attempt_at` " +
                            "ON `ingestion_job` (`next_attempt_at`)",
                    )

                    // memory_embedding
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `memory_embedding` (" +
                            "`memory_id` TEXT NOT NULL, `dims` INTEGER NOT NULL, `model_id` TEXT NOT NULL, " +
                            "`vector` BLOB NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`memory_id`))",
                    )

                    // FTS index becomes Room-managed (was an unmanaged fts5 created in a DB
                    // callback). Drop the old virtual table and recreate it as the FTS4 shape
                    // Room now owns, so the query verifier and runtime schema agree. The index
                    // is derived — dropping loses no source data; the indexer repopulates it.
                    db.execSQL("DROP TABLE IF EXISTS `memory_object_fts`")
                    db.execSQL(CREATE_FTS_MANAGED)
                }
            }

        /**
         * The Room-managed FTS4 virtual table DDL for [MemoryFtsEntity]. Mirrors what Room
         * generates on a fresh create, so a migrated DB matches a freshly-created one exactly.
         */
        const val CREATE_FTS_MANAGED =
            "CREATE VIRTUAL TABLE IF NOT EXISTS `memory_object_fts` USING FTS4(" +
                "`memory_id` TEXT NOT NULL, `summary` TEXT, `transcript` TEXT, " +
                "`on_screen_text` TEXT, `topic` TEXT)"

        /**
         * v3 → v4: add the `capture_session` table (God View grouping) + its indices. Column
         * set/types/index names mirror [CaptureSessionEntity] exactly. Additive only.
         */
        val MIGRATION_3_4 =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `capture_session` (" +
                            "`id` TEXT NOT NULL, `source_app` TEXT NOT NULL, `package_name` TEXT NOT NULL, " +
                            "`started_at` INTEGER NOT NULL, `ended_at` INTEGER, `reel_count` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`))",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_capture_session_source_app` " +
                            "ON `capture_session` (`source_app`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_capture_session_started_at` " +
                            "ON `capture_session` (`started_at`)",
                    )
                }
            }

        /**
         * v4 → v5: add `content_fingerprint` + `watch_count` to `memory_object` for
         * content-fingerprint dedup, plus the fingerprint index Room expects. Additive only —
         * existing rows get NULL fingerprint and watch_count = 1 (their historical default).
         */
        val MIGRATION_4_5 =
            object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `memory_object` ADD COLUMN `content_fingerprint` TEXT")
                    db.execSQL("ALTER TABLE `memory_object` ADD COLUMN `watch_count` INTEGER NOT NULL DEFAULT 1")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_memory_object_content_fingerprint` " +
                            "ON `memory_object` (`content_fingerprint`)",
                    )
                }
            }

        /**
         * v5 → v6: persist per-field provenance. The single `summary_confidence`
         * column is replaced by a full `@Embedded(prefix)` provenance envelope for each of the four
         * asserted fields (summary / transcript / on_screen_text / topic), so a field's real origin
         * (modality, model, runner tier, extractor version, confidence, signal state, captured-at) is
         * stored and read back truthfully instead of fabricated on read.
         *
         * SQLite has no "drop column", so this is a table REBUILD that COPIES every existing row —
         * no data is lost (contrast the old FTS drop). The legacy `summary_confidence` is carried
         * forward into `summary_prov_confidence`; other new provenance columns are NULL for historical
         * rows (honest: their exact origin was never recorded).
         */
        val MIGRATION_5_6 =
            object : Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(CREATE_MEMORY_OBJECT_V6)
                    db.execSQL(
                        "INSERT INTO `memory_object_new` (" +
                            "`id`, `content_fingerprint`, `watch_count`, `source_app`, `captured_at`, " +
                            "`observation_mode`, `session_id`, `creator_id`, `creator_handle`, " +
                            "`summary`, `summary_prov_confidence`, `transcript`, `on_screen_text`, `topic`, " +
                            "`extraction_kind`, `sensitivity_category`, `media_blob_id`, `media_mime`, " +
                            "`media_size`, `media_duration_ms`, `created_at`, `updated_at`) " +
                            "SELECT " +
                            "`id`, `content_fingerprint`, `watch_count`, `source_app`, `captured_at`, " +
                            "`observation_mode`, `session_id`, `creator_id`, `creator_handle`, " +
                            "`summary`, `summary_confidence`, `transcript`, `on_screen_text`, `topic`, " +
                            "`extraction_kind`, `sensitivity_category`, `media_blob_id`, `media_mime`, " +
                            "`media_size`, `media_duration_ms`, `created_at`, `updated_at` " +
                            "FROM `memory_object`",
                    )
                    db.execSQL("DROP TABLE `memory_object`")
                    db.execSQL("ALTER TABLE `memory_object_new` RENAME TO `memory_object`")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_memory_object_content_fingerprint` " +
                            "ON `memory_object` (`content_fingerprint`)",
                    )
                }
            }

        /**
         * v6 → v7: add the explicit `graph_node` table — promotes graph nodes from
         * implicit edge endpoints to first-class queryable rows (creators/topics/sessions/content).
         * Additive only: existing `graph_edge` rows are untouched, and nodes are backfilled naturally
         * as the graph builder re-runs on new memories. Column set + index names mirror
         * [app.munin.core.database.entity.GraphNodeEntity] exactly so a migrated DB matches a fresh one.
         */
        val MIGRATION_6_7 =
            object : Migration(6, 7) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `graph_node` (" +
                            "`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `label` TEXT NOT NULL, " +
                            "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_graph_node_kind` ON `graph_node` (`kind`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_graph_node_label` ON `graph_node` (`label`)")
                }
            }

        /**
         * v7 → v8: the pixel tier. Adds the multi-space `vector_embedding` table
         * and the derived-content `media_signal` table, then copies every existing
         * `memory_embedding` row forward into `vector_embedding` as space=TEXT_256 so nothing is lost.
         * Additive only: `memory_embedding` is left in place (the text read-path keeps using it until a
         * later phase migrates it over). Column set + index names mirror
         * [app.munin.core.database.entity.VectorEmbeddingEntity] / [MediaSignalEntity] exactly so a
         * migrated DB matches a freshly-created one and Room's schema validation passes.
         */
        val MIGRATION_7_8 =
            object : Migration(7, 8) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // vector_embedding — the multi-space vector table. Additive.
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `vector_embedding` (" +
                            "`id` TEXT NOT NULL, `memory_object_id` TEXT NOT NULL, `space` TEXT NOT NULL, " +
                            "`dim` INTEGER NOT NULL, `vector` BLOB NOT NULL, `source_signal_id` TEXT, " +
                            "`extractor_version` TEXT NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_vector_embedding_memory_object_id` " +
                            "ON `vector_embedding` (`memory_object_id`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_vector_embedding_space` ON `vector_embedding` (`space`)",
                    )
                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS " +
                            "`index_vector_embedding_memory_object_id_space_extractor_version` " +
                            "ON `vector_embedding` (`memory_object_id`, `space`, `extractor_version`)",
                    )

                    // Copy existing 256-d text vectors forward (data-preserving; drops nothing).
                    db.execSQL(
                        "INSERT OR IGNORE INTO `vector_embedding` " +
                            "(`id`, `memory_object_id`, `space`, `dim`, `vector`, `source_signal_id`, " +
                            "`extractor_version`, `updated_at`) " +
                            "SELECT `memory_id`, `memory_id`, 'TEXT_256', `dims`, `vector`, NULL, " +
                            "`model_id`, `updated_at` FROM `memory_embedding`",
                    )

                    // media_signal — one typed table for derived content signals. Additive.
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `media_signal` (" +
                            "`id` TEXT NOT NULL, `memory_object_id` TEXT NOT NULL, `modality` TEXT NOT NULL, " +
                            "`signal_type` TEXT NOT NULL, `value_text` TEXT, `value_num` REAL, `value_json` TEXT, " +
                            "`ref_entity_id` TEXT, `ts_start_ms` INTEGER, `ts_end_ms` INTEGER, " +
                            "`prov_confidence` REAL NOT NULL, `prov_extractor_version` TEXT NOT NULL, " +
                            "`prov_captured_at` INTEGER, PRIMARY KEY(`id`))",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_media_signal_memory_object_id_signal_type` " +
                            "ON `media_signal` (`memory_object_id`, `signal_type`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_media_signal_prov_confidence` " +
                            "ON `media_signal` (`prov_confidence`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_media_signal_ref_entity_id` " +
                            "ON `media_signal` (`ref_entity_id`)",
                    )
                }
            }

        /**
         * v8 → v9: knowledge surfaces. Adds `card_field` (the persisted per-field typed extraction
         * that closes the discard gap) and two indices on the existing `memory_object` columns
         * (`creator_handle`, `topic`) so the Creator/Topic pages can query by them. Additive — the
         * memory_object columns already exist; only the indices + the new table are added. Column set +
         * index names mirror [app.munin.core.database.entity.CardFieldEntity] exactly.
         */
        val MIGRATION_8_9 =
            object : Migration(8, 9) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `card_field` (" +
                            "`id` TEXT NOT NULL, `memory_object_id` TEXT NOT NULL, `card_kind` TEXT NOT NULL, " +
                            "`field_key` TEXT NOT NULL, `value_text` TEXT, `value_num` REAL, " +
                            "`list_index` INTEGER NOT NULL, `prov_confidence` REAL NOT NULL, " +
                            "`prov_modality` TEXT, `prov_model_id` TEXT, `prov_extractor_version` TEXT NOT NULL, " +
                            "`prov_signal_state` TEXT NOT NULL, `prov_captured_at` INTEGER, PRIMARY KEY(`id`))",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_card_field_memory_object_id_card_kind` " +
                            "ON `card_field` (`memory_object_id`, `card_kind`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_card_field_prov_confidence` " +
                            "ON `card_field` (`prov_confidence`)",
                    )
                    // New indices on the existing memory_object columns (query-by-creator/topic).
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_memory_object_creator_handle` " +
                            "ON `memory_object` (`creator_handle`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_memory_object_topic` ON `memory_object` (`topic`)",
                    )
                }
            }

        /**
         * v9 → v10: automation. Adds `revisit_state` — the user's per-memory override of the
         * auto-built Revisit queue (DISMISSED/REVIEWED). Additive; column set mirrors
         * [app.munin.core.database.entity.RevisitStateEntity].
         */
        val MIGRATION_9_10 =
            object : Migration(9, 10) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `revisit_state` (" +
                            "`memory_object_id` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                            "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`memory_object_id`))",
                    )
                }
            }

        /**
         * v10 → v11: per-value data control. Adds `field_redaction` — the user's rejection of an individual
         * extracted Card VALUE. Additive, and deliberately a new table rather than a
         * column on `card_field`: the extraction and its provenance stay exactly as recorded, and
         * this says only that the user disagreed. Column set mirrors
         * [app.munin.core.database.entity.FieldRedactionEntity].
         */
        val MIGRATION_10_11 =
            object : Migration(10, 11) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `field_redaction` (" +
                            "`memory_object_id` TEXT NOT NULL, `field_key` TEXT NOT NULL, " +
                            "`value_text` TEXT NOT NULL, `redacted_at` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`memory_object_id`, `field_key`, `value_text`))",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_field_redaction_memory_object_id` " +
                            "ON `field_redaction` (`memory_object_id`)",
                    )
                }
            }

        /**
         * v11 → v12: add the AI ledger (`ai_event`) and record which engine wrote each card field and
         * why it ran there. Additive: existing fields keep NULL in the new columns, which reads as the
         * deterministic rules that wrote them.
         */
        val MIGRATION_11_12 =
            object : Migration(11, 12) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `card_field` ADD COLUMN `prov_runner_tier` TEXT")
                    db.execSQL("ALTER TABLE `card_field` ADD COLUMN `prov_reason_codes` TEXT")
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `ai_event` (" +
                            "`seq` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`occurred_at` INTEGER NOT NULL, `kind` TEXT NOT NULL, " +
                            "`outcome` TEXT NOT NULL, `task` TEXT, `route` TEXT, `engine` TEXT, " +
                            "`model_id` TEXT, `inference_mode` TEXT, `reason_codes` TEXT NOT NULL, " +
                            "`latency_ms` INTEGER, `estimated_tokens` INTEGER, `data_origin` TEXT, " +
                            "`left_device` INTEGER NOT NULL, `destination` TEXT, `payload` TEXT, " +
                            "`payload_bytes` INTEGER NOT NULL, `payload_sha256` TEXT, " +
                            "`memory_object_id` TEXT)",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_event_occurred_at` ON `ai_event` (`occurred_at`)")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_ai_event_left_device_occurred_at` " +
                            "ON `ai_event` (`left_device`, `occurred_at`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_ai_event_memory_object_id` " +
                            "ON `ai_event` (`memory_object_id`)",
                    )
                }
            }

        /**
         * The v6 `memory_object` schema (built into a `_new` table for the rebuild migration). Mirrors
         * what Room generates for [app.munin.core.database.entity.MemoryObjectEntity] so a migrated DB
         * matches a freshly-created one exactly; the four `*_prov_*` blocks are the @Embedded envelopes.
         */
        private const val CREATE_MEMORY_OBJECT_V6 =
            "CREATE TABLE IF NOT EXISTS `memory_object_new` (" +
                "`id` TEXT NOT NULL, `content_fingerprint` TEXT, `watch_count` INTEGER NOT NULL, " +
                "`source_app` TEXT NOT NULL, `captured_at` INTEGER NOT NULL, " +
                "`observation_mode` TEXT NOT NULL, `session_id` TEXT, `creator_id` TEXT, `creator_handle` TEXT, " +
                "`summary` TEXT, " +
                "`summary_prov_modality` TEXT, `summary_prov_model_id` TEXT, `summary_prov_runner_tier` TEXT, " +
                "`summary_prov_extractor_version` TEXT, `summary_prov_confidence` REAL, " +
                "`summary_prov_signal_state` TEXT, `summary_prov_captured_at` INTEGER, " +
                "`transcript` TEXT, " +
                "`transcript_prov_modality` TEXT, `transcript_prov_model_id` TEXT, " +
                "`transcript_prov_runner_tier` TEXT, " +
                "`transcript_prov_extractor_version` TEXT, `transcript_prov_confidence` REAL, " +
                "`transcript_prov_signal_state` TEXT, `transcript_prov_captured_at` INTEGER, " +
                "`on_screen_text` TEXT, " +
                "`on_screen_text_prov_modality` TEXT, `on_screen_text_prov_model_id` TEXT, " +
                "`on_screen_text_prov_runner_tier` TEXT, `on_screen_text_prov_extractor_version` TEXT, " +
                "`on_screen_text_prov_confidence` REAL, `on_screen_text_prov_signal_state` TEXT, " +
                "`on_screen_text_prov_captured_at` INTEGER, " +
                "`topic` TEXT, " +
                "`topic_prov_modality` TEXT, `topic_prov_model_id` TEXT, `topic_prov_runner_tier` TEXT, " +
                "`topic_prov_extractor_version` TEXT, `topic_prov_confidence` REAL, " +
                "`topic_prov_signal_state` TEXT, `topic_prov_captured_at` INTEGER, " +
                "`extraction_kind` TEXT NOT NULL, `sensitivity_category` TEXT NOT NULL, " +
                "`media_blob_id` TEXT, `media_mime` TEXT, `media_size` INTEGER, `media_duration_ms` INTEGER, " +
                "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    }
}
