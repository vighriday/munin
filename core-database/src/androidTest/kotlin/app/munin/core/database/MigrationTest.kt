package app.munin.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented migration tests. Runs on a device/emulator: opens the
 * DB at each historical schema version from the exported JSON, applies the real migrations,
 * and lets Room validate that the resulting schema matches the entities exactly. A round-trip
 * (write a row pre-migration, read it post-migration) proves data is preserved.
 *
 * Uses the framework SQLite factory (not SQLCipher) — migrations are schema DDL, independent
 * of the cipher layer; this keeps the test about migration correctness only.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val dbName = "migration-test.db"

    @get:Rule
    val helper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            MuninDatabase::class.java,
            emptyList(),
            FrameworkSQLiteOpenHelperFactory(),
        )

    @Test
    fun migrate1To2To3_schemaValidates() {
        // Create v1 and seed a memory row.
        helper.createDatabase(dbName, 1).use { db ->
            db.execSQL(
                "INSERT INTO memory_object (id, source_app, captured_at, observation_mode, session_id, " +
                    "creator_id, creator_handle, summary, summary_confidence, transcript, on_screen_text, topic, " +
                    "extraction_kind, sensitivity_category, media_blob_id, media_mime, media_size, " +
                    "media_duration_ms, created_at, updated_at) VALUES " +
                    "('m1','TIKTOK',1,'UNKNOWN',NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL,'OTHER','NONE'," +
                    "NULL,NULL,NULL,NULL,1,1)",
            )
        }

        // Apply 1→2→3→4; Room validates the resulting schema against the v4 entities.
        helper.runMigrationsAndValidate(
            dbName,
            4,
            true,
            MuninDatabase.MIGRATION_1_2,
            MuninDatabase.MIGRATION_2_3,
            MuninDatabase.MIGRATION_3_4,
        )

        // The seeded row survived, and the new tables exist and are queryable.
        helper.runMigrationsAndValidate(dbName, 4, true).use { db ->
            db.query("SELECT id FROM memory_object WHERE id = 'm1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("m1", c.getString(0))
            }
            for (table in listOf("watch_span", "ingestion_job", "memory_embedding", "capture_session")) {
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(0, c.getInt(0))
                }
            }
        }
    }

    @Test
    fun migrate5To6_rebuildsMemoryObject_preservingRowAndRenamingConfidenceColumn() {
        // MIGRATION_5_6 is the only table-REBUILD migration (create-new + copy + drop + rename), which
        // renames summary_confidence -> summary_prov_confidence. A rebuild+copy is exactly where a
        // column typo or lost row hides, so this seeds a fully-populated v5 row and proves it survives
        // with the value carried into the renamed column.
        helper.createDatabase("$dbName-v6", 5).use { db ->
            db.execSQL(
                "INSERT INTO memory_object (id, content_fingerprint, watch_count, source_app, captured_at, " +
                    "observation_mode, session_id, creator_id, creator_handle, summary, summary_confidence, " +
                    "transcript, on_screen_text, topic, extraction_kind, sensitivity_category, media_blob_id, " +
                    "media_mime, media_size, media_duration_ms, created_at, updated_at) VALUES " +
                    "('m5','fp-5',3,'INSTAGRAM_REELS',100,'UNKNOWN',NULL,NULL,'@chef','cacio e pepe',0.87," +
                    "NULL,NULL,'pasta','RECIPE','NONE',NULL,NULL,NULL,NULL,100,100)",
            )
        }

        helper.runMigrationsAndValidate("$dbName-v6", 6, true, MuninDatabase.MIGRATION_5_6).use { db ->
            db.query(
                "SELECT summary, summary_prov_confidence, content_fingerprint, watch_count " +
                    "FROM memory_object WHERE id = 'm5'",
            ).use { c ->
                assertTrue("the rebuilt table must still contain the seeded row", c.moveToFirst())
                assertEquals("cacio e pepe", c.getString(0))
                // The renamed column carries the old summary_confidence value intact.
                assertEquals(0.87, c.getDouble(1), 1e-6)
                assertEquals("fp-5", c.getString(2))
                assertEquals(3, c.getInt(3))
            }
            // The old column name is gone after the rebuild.
            db.query("PRAGMA table_info(memory_object)").use { c ->
                val cols = mutableSetOf<String>()
                while (c.moveToNext()) cols.add(c.getString(c.getColumnIndexOrThrow("name")))
                assertTrue("summary_prov_confidence must exist", cols.contains("summary_prov_confidence"))
                assertTrue("old summary_confidence must be gone", !cols.contains("summary_confidence"))
            }
        }
    }

    @Test
    fun migrate6To7_addsGraphNodeTable_preservingEdges() {
        // Create v6 and seed a graph_edge row (present since v3) to prove the additive migration
        // leaves existing graph data untouched.
        helper.createDatabase("$dbName-v7", 6).use { db ->
            db.execSQL(
                "INSERT INTO graph_edge (id, from_node_id, to_node_id, type, confidence, created_at) " +
                    "VALUES ('e1','mem-1','creator-x','created_by',1.0,1)",
            )
        }

        // Apply 6→7; Room validates the resulting schema against the v7 entities (incl. graph_node).
        helper.runMigrationsAndValidate("$dbName-v7", 7, true, MuninDatabase.MIGRATION_6_7).use { db ->
            // The pre-existing edge survived.
            db.query("SELECT id FROM graph_edge WHERE id = 'e1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("e1", c.getString(0))
            }
            // The new graph_node table exists and is queryable (empty until the builder backfills).
            db.query("SELECT COUNT(*) FROM graph_node").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun migrate7To8_addsVectorEmbeddingAndMediaSignal_copyingTextVectorsForward() {
        // Seed a v7 memory_embedding row to prove the 7→8 migration copies existing text vectors
        // forward into vector_embedding as space=TEXT_256 (data-preserving) while adding both new tables.
        helper.createDatabase("$dbName-v8", 7).use { db ->
            db.execSQL(
                "INSERT INTO memory_embedding (memory_id, dims, model_id, vector, updated_at) " +
                    "VALUES ('mem1', 256, 'stub-bow@1', X'00010203', 111)",
            )
        }

        // Apply 7→8; Room validates the resulting schema against the v8 entities.
        helper.runMigrationsAndValidate("$dbName-v8", 8, true, MuninDatabase.MIGRATION_7_8).use { db ->
            // media_signal exists and is queryable (empty on migrate).
            db.query("SELECT COUNT(*) FROM media_signal").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
            // The legacy text vector was copied forward into vector_embedding as TEXT_256.
            db.query("SELECT space, dim FROM vector_embedding WHERE memory_object_id = 'mem1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("TEXT_256", c.getString(0))
                assertEquals(256, c.getInt(1))
            }
        }
    }

    @Test
    fun migrate8To9_addsCardField_andCreatorTopicIndices() {
        helper.createDatabase("$dbName-v9", 8).close()
        helper.runMigrationsAndValidate("$dbName-v9", 9, true, MuninDatabase.MIGRATION_8_9).use { db ->
            // card_field exists and is queryable (empty on migrate).
            db.query("SELECT COUNT(*) FROM card_field").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
            // The new query-by-creator index exists.
            db.query(
                "SELECT name FROM sqlite_master WHERE type='index' AND name='index_memory_object_creator_handle'",
            ).use { c ->
                assertTrue(c.moveToFirst())
            }
        }
    }

    @Test
    fun migrate9To10_addsRevisitState() {
        helper.createDatabase("$dbName-v10", 9).close()
        helper.runMigrationsAndValidate("$dbName-v10", 10, true, MuninDatabase.MIGRATION_9_10).use { db ->
            db.query("SELECT COUNT(*) FROM revisit_state").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun migrate10To11_addsFieldRedaction() {
        helper.createDatabase("$dbName-v11", 10).close()
        helper.runMigrationsAndValidate("$dbName-v11", 11, true, MuninDatabase.MIGRATION_10_11).use { db ->
            db.query("SELECT COUNT(*) FROM field_redaction").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun migrate10To11_leavesExtractionsUntouched() {
        // The whole point of keeping rejections in their own table is that the extraction and its
        // provenance survive intact. A migration that disturbed `card_field` would defeat that
        // before the feature ever shipped.
        helper.createDatabase("$dbName-v11-data", 10).use { db ->
            db.execSQL(
                "INSERT INTO card_field (id, memory_object_id, card_kind, field_key, value_text, " +
                    "value_num, list_index, prov_confidence, prov_modality, prov_model_id, " +
                    "prov_extractor_version, prov_signal_state, prov_captured_at) VALUES " +
                    "('f1', 'm1', 'RECIPE', 'ingredient', 'pasta', NULL, 0, 0.9, 'CAPTION', NULL, " +
                    "'tier1@1', 'OK', 100)",
            )
        }
        helper.runMigrationsAndValidate("$dbName-v11-data", 11, true, MuninDatabase.MIGRATION_10_11).use { db ->
            db.query("SELECT value_text FROM card_field WHERE id = 'f1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("pasta", c.getString(0))
            }
        }
    }

    @Test
    fun migrate11To12_addsLedger_andKeepsCardFields() {
        helper.createDatabase("$dbName-v12", 11).use { db ->
            db.execSQL(
                "INSERT INTO card_field (id, memory_object_id, card_kind, field_key, value_text, " +
                    "value_num, list_index, prov_confidence, prov_modality, prov_model_id, " +
                    "prov_extractor_version, prov_signal_state, prov_captured_at) VALUES " +
                    "('f1', 'm1', 'RECIPE', 'ingredient', 'pasta', NULL, 0, 0.9, 'CAPTION', NULL, " +
                    "'tier1@1', 'OK', 100)",
            )
        }
        helper.runMigrationsAndValidate("$dbName-v12", 12, true, MuninDatabase.MIGRATION_11_12).use { db ->
            db.query("SELECT COUNT(*) FROM ai_event").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
            db.query("SELECT value_text, prov_runner_tier FROM card_field WHERE id = 'f1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("pasta", c.getString(0))
                assertTrue(c.isNull(1))
            }
        }
    }
}
