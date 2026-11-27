package app.munin.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.model.SourceApp
import app.munin.vault.CatchUpStatus
import app.munin.vault.KnowledgeRepository
import app.munin.vault.MemoryRepository
import app.munin.vault.VaultHealth
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.temporal.ChronoUnit
import javax.inject.Inject

/**
 * Home ViewModel — the daily briefing. The reactive spine (memory count + recent list) is combined
 * with a one-shot briefing enrichment (today's count, top topics, fresh Cards, one honest Mirror
 * insight). Everything is derived from real recorded data; an empty briefing renders as an honest empty,
 * never a fabricated headline.
 */
@HiltViewModel
class HomeViewModel
    @Inject
    constructor(
        private val memoryRepository: MemoryRepository,
        private val knowledgeRepository: KnowledgeRepository,
        private val clock: MuninClock,
        private val dispatchers: DispatcherProvider,
        private val vaultHealth: VaultHealth,
        private val catchUp: CatchUpStatus,
    ) : ViewModel() {
        // The briefing loads in the reactive graph (the DB reads are its own suspend calls), so the
        // combined uiState is deterministic with no detached init-launch race. It loads again each time
        // the foreground catch-up reads another reel, so fresh Cards fill in while Home is open. Its own
        // flowOn keeps the DB work off Main.
        private val briefing =
            channelFlow {
                send(Briefing()) // initial so combine can emit before the load returns
                catchUp.progress
                    .map { it.done }
                    .distinctUntilChanged()
                    .collectLatest { send(loadBriefing()) }
            }.flowOn(dispatchers.default)

        val uiState: StateFlow<HomeUiState> =
            combine(
                memoryRepository.observeCount(),
                // Sensitivity-gated: a HEALTH/FINANCIAL/SEXUAL/MINOR reel's summary must never render
                // on Home. The God View is the only surface that shows all.
                memoryRepository.observeRecentNonSensitive(RECENT_LIMIT),
                briefing,
                vaultHealth.freshVaultStarted,
                catchUp.progress,
            ) { count, recent, brief, freshVault, catchUpProgress ->
                HomeUiState(
                    memoryCount = count,
                    recent =
                        recent.map { memory ->
                            MemorySummary(
                                id = memory.id.value,
                                title = memory.summary?.value ?: memory.topic?.value ?: "(awaiting extraction)",
                                sourceApp = memory.sourceApp.name,
                                isSample = memory.sourceApp == SourceApp.SAMPLE,
                            )
                        },
                    loading = false,
                    todayCount = brief.todayCount,
                    topTopics = brief.topTopics,
                    freshCards = brief.freshCards,
                    mirrorInsight = brief.mirrorInsight,
                    freshVault = freshVault,
                    catchUp = catchUpProgress,
                )
            }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                    initialValue = HomeUiState(),
                )

        /** The user read the fresh-vault notice; it does not come back. */
        fun acknowledgeFreshVault() = vaultHealth.acknowledgeFreshVault()

        private suspend fun loadBriefing(): Briefing {
            val now = clock.now()
            val startOfToday = now.truncatedTo(ChronoUnit.DAYS).toEpochMilli()
            val todayCount = memoryRepository.countCapturedBetween(startOfToday, now.toEpochMilli())
            val topTopics = knowledgeRepository.observeTopics(TOP_TOPICS).take(TOP_TOPICS)
            val freshCards = knowledgeRepository.recentCards(FRESH_CARDS)
            val insight =
                when {
                    todayCount == 0 -> null
                    topTopics.isNotEmpty() ->
                        "You've watched $todayCount reels today, most around ${topTopics.first()}."
                    else -> "You've watched $todayCount reels today."
                }
            return Briefing(todayCount, topTopics, freshCards, insight)
        }

        private data class Briefing(
            val todayCount: Int = 0,
            val topTopics: List<String> = emptyList(),
            val freshCards: List<app.munin.core.model.Card> = emptyList(),
            val mirrorInsight: String? = null,
        )

        private companion object {
            const val RECENT_LIMIT = 20
            const val STOP_TIMEOUT_MS = 5_000L
            const val TOP_TOPICS = 3
            const val FRESH_CARDS = 5
        }
    }
