package app.munin.vault

import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.database.dao.RevisitDao
import app.munin.core.database.entity.RevisitStateEntity
import app.munin.core.model.MemoryId
import app.munin.vault.internal.RevisitQueueImpl
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

/** Covers the automation tiers: T2 RevisitQueue + T1 SuggestionEngine. */
class AutomationTest {
    private val clock =
        object : MuninClock {
            override fun now(): Instant = Instant.parse("2026-07-21T00:00:00Z")
        }
    private val dispatchers =
        object : DispatcherProvider {
            override val io = Dispatchers.Unconfined
            override val default = Dispatchers.Unconfined
            override val main = Dispatchers.Unconfined
        }

    // ── T2: RevisitQueue ─────────────────────────────────────────────────────────────────────

    private class FakeRevisitDao(private val candidates: MutableList<String>) : RevisitDao {
        val states = mutableMapOf<String, RevisitStateEntity>()

        override suspend fun revisitCandidates(
            minAttention: Float,
            limit: Int,
        ): List<String> = candidates.filter { states[it]?.status != "DISMISSED" }.take(limit)

        override suspend fun setState(state: RevisitStateEntity) {
            states[state.memoryObjectId] = state
        }

        override suspend fun stateFor(memoryObjectId: String): RevisitStateEntity? = states[memoryObjectId]

        override suspend fun deleteByMemory(memoryObjectId: String) {
            states.remove(memoryObjectId)
        }
    }

    @Test
    fun `revisit candidates carry an honest reason and dismiss removes them`() =
        runTest {
            val dao = FakeRevisitDao(mutableListOf("m1"))
            val memoryDao =
                FakeMemoryDao().apply {
                    seed(RevisitFakes.memoryEntity("m1", summary = "cast iron tips", creator = "@chef"))
                }
            val spanDao =
                FakeWatchSpanDao().apply {
                    rows += RevisitFakes.spanEntity("m1", replayed = true, dwellMs = 9_000)
                }
            val queue = RevisitQueueImpl(dao, memoryDao, spanDao, clock, dispatchers)

            val items = queue.candidates()
            assertThat(items).hasSize(1)
            assertThat(items.first().title).isEqualTo("cast iron tips")
            assertThat(items.first().reason).isEqualTo("You rewatched this")

            queue.dismiss(MemoryId("m1"))
            assertThat(queue.candidates()).isEmpty() // dismissed → gone
            assertThat(dao.states["m1"]?.status).isEqualTo("DISMISSED")
        }

    // ── T1: SuggestionEngine ─────────────────────────────────────────────────────────────────

    @Test
    fun `a rewatched creator yields a read-only suggestion with the creator route`() =
        runTest {
            val spans =
                listOf(
                    RevisitFakes.span("1", "@x"),
                    RevisitFakes.span("2", "@x"),
                    RevisitFakes.span("3", "@x"),
                    RevisitFakes.span("4", "@y"),
                )
            val engine =
                SuggestionEngine(
                    watchSpans = RevisitFakes.watchSpanRepo(spans),
                    revisitQueue = RevisitFakes.emptyRevisitQueue(),
                    dispatchers = dispatchers,
                )
            val suggestions = engine.suggestions()
            val creatorSuggestion = suggestions.firstOrNull { it.kind == SuggestionKind.REWATCHED_CREATOR }
            assertThat(creatorSuggestion).isNotNull()
            assertThat(creatorSuggestion!!.actionRoute).isEqualTo("creator/@x")
        }

    @Test
    fun `below the rewatch threshold, no creator suggestion is offered`() =
        runTest {
            val spans = listOf(RevisitFakes.span("1", "@x"), RevisitFakes.span("2", "@x"))
            val engine =
                SuggestionEngine(RevisitFakes.watchSpanRepo(spans), RevisitFakes.emptyRevisitQueue(), dispatchers)
            assertThat(engine.suggestions().any { it.kind == SuggestionKind.REWATCHED_CREATOR }).isFalse()
        }
}
