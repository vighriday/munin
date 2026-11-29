package app.munin.extractor.catchup

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.coroutineScope
import androidx.lifecycle.repeatOnLifecycle
import app.munin.core.ai.inference.DeviceStateProvider
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.crypto.VaultGate
import app.munin.core.model.WatchSpanId
import app.munin.extractor.tier2.Tier2Upgrader
import app.munin.extractor.translate.CaptionTranslator
import app.munin.vault.CatchUpProgress
import app.munin.vault.CatchUpStatus
import app.munin.vault.IngestionJob
import app.munin.vault.IngestionQueue
import app.munin.vault.KnowledgeRepository
import app.munin.vault.MemoryRepository
import app.munin.vault.WatchSpanRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** One deferred job's foreground work. */
fun interface CatchUpStep {
    suspend fun run(spanId: String): Tier2Upgrader.Outcome
}

/**
 * Upgrades the memory, then translates its caption when the reel held the user's attention: rewatched,
 * or an attention score of at least [HIGH_ATTENTION]. Every other non-English card offers a Translate
 * button instead, which keeps cloud use inside the daily budget.
 */
class UpgradeAndTranslate
    @Inject
    constructor(
        private val upgrader: Tier2Upgrader,
        private val translator: CaptionTranslator,
        private val watchSpans: WatchSpanRepository,
        private val memories: MemoryRepository,
        private val knowledge: KnowledgeRepository,
    ) : CatchUpStep {
        override suspend fun run(spanId: String): Tier2Upgrader.Outcome {
            val outcome = upgrader.upgrade(spanId, charging = true)
            if (outcome == Tier2Upgrader.Outcome.UPGRADED || outcome == Tier2Upgrader.Outcome.ALREADY_UPGRADED) {
                translateIfWatchedClosely(spanId)
            }
            return outcome
        }

        private suspend fun translateIfWatchedClosely(spanId: String) {
            val span = watchSpans.getById(WatchSpanId(spanId)) ?: return
            val memoryId = span.memoryId ?: return
            val memory = memories.getById(memoryId) ?: return
            val closely = memory.watchCount > 1 || span.wasReplayed || span.attention.score >= HIGH_ATTENTION
            if (!closely) return
            // Only a card shows a translation, and one translation is enough.
            val card = knowledge.card(memoryId) ?: return
            if (card.translation == null) translator.translate(memoryId)
        }

        companion object {
            const val HIGH_ATTENTION = 0.7f
        }
    }

/**
 * The foreground catch-up. While Munin is on screen it reads the reels the background left waiting
 * (deferred to the foreground, waiting for a charger, or not reached yet) with the on-device model:
 * saved and rewatched reels first, then the newest. Home shows its [progress] while cards fill in. It
 * stops when the app leaves the foreground, putting back the job it was reading, and resumes on return.
 */
@Singleton
class CatchUpQueue
    @Inject
    constructor(
        private val queue: IngestionQueue,
        private val step: CatchUpStep,
        private val device: DeviceStateProvider,
        private val clock: MuninClock,
        private val logger: MuninLogger,
    ) : CatchUpStatus {
        private val state = MutableStateFlow(CatchUpProgress())
        override val progress: StateFlow<CatchUpProgress> = state.asStateFlow()

        /** Bumped by [wake]. A StateFlow, so every foreground start reads once and each bump reads again. */
        private val wakes = MutableStateFlow(0L)

        /** Follows the app's foreground from now on. Call once, when the app starts. */
        fun start(
            vaultGate: VaultGate,
            lifecycle: Lifecycle = ProcessLifecycleOwner.get().lifecycle,
        ) {
            lifecycle.coroutineScope.launch {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    wakes.collect { drain(vaultGate::isOpenable) }
                }
            }
        }

        /**
         * Reads the waiting jobs again while Munin is on screen, for work queued while it already was: the
         * sample reels a person just loaded fill in their cards as they watch. In the background this
         * does nothing until the app returns, when the catch-up runs anyway.
         */
        fun wake() {
            wakes.update { it + 1 }
        }

        /** Reads waiting jobs until none are left, one must keep waiting, or the caller is cancelled. */
        internal suspend fun drain(vaultOpen: () -> Boolean) {
            // The vault's key needs an unlocked phone; without it nothing may touch the database.
            if (!vaultOpen()) return
            var done = 0
            val held = LinkedHashSet<IngestionJob>()
            try {
                while (true) {
                    val now = clock.now().toEpochMilli()
                    val remaining = queue.catchUpCount(now).toInt()
                    if (remaining == 0) break
                    val engines = device.current()
                    state.value =
                        CatchUpProgress(
                            running = true,
                            remaining = remaining,
                            done = done,
                            onThisPhone = engines.nano.usable || engines.gemma.usable,
                        )
                    val batch = queue.claimForCatchUp(now)
                    if (batch.isEmpty()) break
                    held += batch
                    for (job in batch) {
                        val keepGoing = process(job)
                        held -= job
                        if (!keepGoing) return
                        done++
                        val left = (state.value.remaining - 1).coerceAtLeast(0)
                        state.value = state.value.copy(remaining = left, done = done)
                    }
                }
            } finally {
                // Jobs claimed but not read go back as they were, even when the app just left the screen.
                withContext(NonCancellable) {
                    val now = clock.now().toEpochMilli()
                    held.forEach { queue.defer(it.id, now, until = now) }
                    state.value = CatchUpProgress()
                }
            }
        }

        /** Runs one job and records how it ended. False when the foreground can't help it now. */
        private suspend fun process(job: IngestionJob): Boolean {
            val spanId = job.watchSpanId
            if (spanId == null) {
                queue.complete(job.id)
                return true
            }
            val now = clock.now().toEpochMilli()
            return when (val outcome = step.run(spanId)) {
                Tier2Upgrader.Outcome.DEFERRED, Tier2Upgrader.Outcome.WAITING_FOR_CHARGING -> {
                    logger.i(TAG, "catch-up paused: $outcome")
                    queue.defer(job.id, now, until = now + RETRY_LATER_MS)
                    false
                }
                // No memory yet means the job was claimed between the span's save and its link: retry
                // with backoff rather than close it, as the background worker does.
                Tier2Upgrader.Outcome.NO_MEMORY, Tier2Upgrader.Outcome.ERROR -> {
                    queue.fail(job.id, outcome.name, now)
                    true
                }
                else -> {
                    queue.complete(job.id)
                    true
                }
            }
        }

        private companion object {
            const val TAG = "CatchUpQueue"

            /** A job the foreground couldn't run is due again in the background after this long. */
            const val RETRY_LATER_MS = 60 * 60 * 1000L
        }
    }
