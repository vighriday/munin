package app.munin.core.database.selfcheck

import android.content.Context
import androidx.room.Room
import app.munin.core.crypto.KeySecurityLevel
import app.munin.core.crypto.KeyVault
import app.munin.core.database.MuninDatabase
import app.munin.core.database.entity.EmbeddingEntity
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.PersistedProvenance
import app.munin.core.database.entity.WatchSpanEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import javax.inject.Inject
import javax.inject.Singleton

/** One executed self-check on the REAL device (not a JVM/emulator stand-in). */
data class SelfCheckResult(
    val name: String,
    val passed: Boolean,
    val detail: String,
)

/**
 * On-device self-checks that run through the NORMAL app APK — the security/DB invariants that are
 * otherwise only asserted by the instrumented (`androidTest`) suite. On a locked retail device a
 * `Required` Play verifier blocks sideloading the test APK, so this brings the same real-hardware
 * assertions (real SQLCipher, real Android Keystore) to a debug affordance inside the app instead.
 *
 * SAFETY: destructive DB checks NEVER touch the user's real vault. They open their own throwaway
 * databases (dedicated file name, deleted after; or in-memory) exactly like the instrumented tests do.
 * The only thing that touches production state is the Keystore probe, which is read-only.
 *
 * Debug-only: wired behind [app.munin.diagnostic] visibility so it never ships in a release build.
 */
@Singleton
class SelfCheckRunner
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val keyVault: KeyVault,
    ) {
        suspend fun runAll(): List<SelfCheckResult> =
            listOf(
                keystoreHardwareBacked(),
                wrongKeyRejected(),
                cascadeDeleteLeavesNoOrphans(),
            )

        /** KeyVaultSecurityTest: the master key must be hardware-backed (StrongBox/TEE), never SOFTWARE. */
        private fun keystoreHardwareBacked(): SelfCheckResult =
            runCatching {
                val alias = "munin_selfcheck_key"
                keyVault.getOrCreateKey(alias)
                val level = keyVault.securityLevelOf(alias)
                val ok = level != KeySecurityLevel.SOFTWARE
                SelfCheckResult(
                    name = "Keystore hardware-backed",
                    passed = ok,
                    detail = if (ok) "master key in $level (hardware)" else "SOFTWARE — NOT hardware-backed",
                )
            }.getOrElse { SelfCheckResult("Keystore hardware-backed", false, "threw: ${it.message}") }

        /** WrongKeyTest: a DB written under key A must be unreadable under key B; readable again under A. */
        private suspend fun wrongKeyRejected(): SelfCheckResult {
            val dbName = "selfcheck-wrongkey.db"
            val keyA = "selfcheck-correct-key-aaaaaaaa".toByteArray()
            val keyB = "selfcheck-different-key-bbbbbb".toByteArray()
            return runCatching {
                System.loadLibrary("sqlcipher")
                context.deleteDatabase(dbName)
                context.getDatabasePath(dbName).parentFile?.mkdirs()

                fun open(key: ByteArray) =
                    Room.databaseBuilder(context, MuninDatabase::class.java, dbName)
                        .openHelperFactory(SupportOpenHelperFactory(key.copyOf()))
                        .build()

                open(keyA).apply {
                    memoryDao().upsert(sampleMemory("wk-1"))
                    close()
                }

                var wrongKeyThrew = false
                val wrong = open(keyB)
                try {
                    wrong.memoryDao().getById("wk-1")
                } catch (expected: Throwable) {
                    wrongKeyThrew = true // SQLCipher refused the wrong key — correct
                } finally {
                    wrong.close()
                }

                var readableUnderA = false
                open(keyA).apply {
                    readableUnderA = memoryDao().getById("wk-1") != null
                    close()
                }

                val ok = wrongKeyThrew && readableUnderA
                SelfCheckResult(
                    name = "Encryption-at-rest (wrong key rejected)",
                    passed = ok,
                    detail =
                        when {
                            !wrongKeyThrew -> "LEAK: wrong key read the DB without throwing"
                            !readableUnderA -> "data lost — correct key could not read it back"
                            else -> "wrong key rejected, correct key reads back"
                        },
                )
            }.getOrElse {
                SelfCheckResult("Encryption-at-rest (wrong key rejected)", false, "threw: ${it.message}")
            }.also { context.deleteDatabase(dbName) }
        }

        /** CascadeDeleteTest: deleteWithDependents leaves zero orphan spans/embeddings. In-memory DB. */
        private suspend fun cascadeDeleteLeavesNoOrphans(): SelfCheckResult {
            val db =
                Room.inMemoryDatabaseBuilder(context, MuninDatabase::class.java).build()
            return runCatching {
                val id = "selfcheck-cascade-1"
                db.memoryDao().upsert(sampleMemory(id))
                db.watchSpanDao().upsert(sampleSpan("sc-span-1", id))
                db.watchSpanDao().upsert(sampleSpan("sc-span-2", id))
                db.embeddingDao().upsert(EmbeddingEntity(id, 4, "test", byteArrayOf(0, 1, 2, 3), 1L))

                db.memoryDao().deleteWithDependents(id)

                val gone = db.memoryDao().getById(id) == null
                val noSpans = db.watchSpanDao().forMemory(id).isEmpty() && db.watchSpanDao().count() == 0L
                val noEmb = db.embeddingDao().getById(id) == null && db.embeddingDao().count() == 0L
                val ok = gone && noSpans && noEmb
                SelfCheckResult(
                    name = "Cascade delete (zero orphans)",
                    passed = ok,
                    detail =
                        if (ok) {
                            "memory + 2 spans + embedding all removed"
                        } else {
                            "orphan left: mem=$gone spans=$noSpans emb=$noEmb"
                        },
                )
            }.getOrElse {
                SelfCheckResult("Cascade delete (zero orphans)", false, "threw: ${it.message}")
            }.also { db.close() }
        }

        private fun sampleMemory(id: String) =
            MemoryObjectEntity(
                id = id,
                contentFingerprint = null,
                watchCount = 1,
                sourceApp = "INSTAGRAM_REELS",
                capturedAt = 1L,
                observationMode = "PASSIVE",
                sessionId = "sc-sess",
                creatorId = null,
                creatorHandle = "selfcheck",
                summary = null,
                summaryProvenance = PersistedProvenance.ABSENT,
                transcript = null,
                transcriptProvenance = PersistedProvenance.ABSENT,
                onScreenText = null,
                onScreenTextProvenance = PersistedProvenance.ABSENT,
                topic = null,
                topicProvenance = PersistedProvenance.ABSENT,
                extractionKind = "OTHER",
                sensitivityCategory = "NONE",
                mediaBlobId = null,
                mediaMime = null,
                mediaSize = null,
                mediaDurationMs = null,
                createdAt = 1L,
                updatedAt = 1L,
            )

        private fun sampleSpan(
            id: String,
            memoryId: String,
        ) = WatchSpanEntity(
            id = id,
            sessionId = "sc-sess",
            memoryId = memoryId,
            sourceApp = "INSTAGRAM_REELS",
            enterAt = 1L,
            exitAt = 2L,
            dwellMs = 1L,
            loopCount = 0,
            wasReplayed = false,
            interacted = false,
            interactions = "",
            exitVelocity = 0f,
            contentHash = null,
            creatorHandle = "selfcheck",
            captionText = null,
            isAd = false,
            frameCount = 0,
            dwellBucket = "SHORT",
            deviceStillness = 0f,
            attentionScore = 0f,
        )
    }
