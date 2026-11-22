package app.munin.core.database

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.database.entity.AiEventEntity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * Builds a real version 11 database from its exported schema, opens it with Room at version 12 and lets
 * Room validate the result against the entities. Runs on the JVM, so every pull request proves the
 * upgrade an existing vault will go through.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class LedgerMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "ledger-migration.db"

    @After
    fun cleanUp() {
        context.deleteDatabase(name)
    }

    @Test
    fun `a v11 vault upgrades to v12 and keeps its card fields`() {
        createAtVersion(11) { db ->
            db.execSQL(
                "INSERT INTO card_field (id, memory_object_id, card_kind, field_key, value_text, value_num, " +
                    "list_index, prov_confidence, prov_modality, prov_model_id, prov_extractor_version, " +
                    "prov_signal_state, prov_captured_at) VALUES ('f1', 'm1', 'RECIPE', 'ingredient', 'pasta', " +
                    "NULL, 0, 0.9, 'CAPTION', NULL, 'tier1@1', 'OK', 100)",
            )
        }

        withUpgraded { room ->
            val field = room.cardFieldDao().forMemory("m1").single()

            assertThat(field.valueText).isEqualTo("pasta")
            assertThat(field.provRunnerTier).isNull()
            assertThat(field.provReasonCodes).isNull()
        }
    }

    @Test
    fun `the upgraded vault has a working ledger`() {
        createAtVersion(11) {}

        withUpgraded { room ->
            room.aiEventDao().insert(
                AiEventEntity(
                    occurredAt = 1,
                    kind = "MODEL_DOWNLOAD",
                    outcome = "REQUESTED",
                    task = null,
                    route = null,
                    engine = null,
                    modelId = "gemma-4-e2b-litertlm",
                    inferenceMode = null,
                    reasonCodes = "",
                    latencyMs = null,
                    estimatedTokens = null,
                    dataOrigin = null,
                    leftDevice = true,
                    destination = "huggingface.co",
                    payload = null,
                    payloadBytes = 0,
                    payloadSha256 = null,
                    memoryObjectId = null,
                ),
            )

            assertThat(room.aiEventDao().observeFlights(limit = 5).first().single().destination)
                .isEqualTo("huggingface.co")
        }
    }

    private fun withUpgraded(block: suspend (MuninDatabase) -> Unit) {
        val room =
            Room
                .databaseBuilder(context, MuninDatabase::class.java, name)
                .addMigrations(MuninDatabase.MIGRATION_11_12)
                .allowMainThreadQueries()
                .build()
        try {
            runBlocking { block(room) }
        } finally {
            room.close()
        }
    }

    /** Creates the database exactly as Room would have at [version], from the exported schema. */
    private fun createAtVersion(
        version: Int,
        seed: (SQLiteDatabase) -> Unit,
    ) {
        val schemaFile = File("schemas/app.munin.core.database.MuninDatabase/$version.json")
        val schema = JSONObject(schemaFile.readText()).getJSONObject("database")
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").withTable(table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(j).getString("createSql").withTable(table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.version = version
            seed(db)
        }
    }

    private fun String.withTable(table: String) = replace("\${TABLE_NAME}", table)
}
