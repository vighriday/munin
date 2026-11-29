package app.munin.core.ai.inference

import app.munin.core.datastore.SettingsDataStore
import app.munin.core.model.SensitivityLevel
import app.munin.core.routing.EngineAvailability
import app.munin.core.testing.TestDispatcherProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher

internal const val ENGLISH_CAPTION = "This is the dal that you can make with cumin and garlic in ten minutes"

// Hangul, which the lexicons can't read, so the router asks for the on-device screen.
internal const val KOREAN_CAPTION_WITH_LATIN = "오늘의 간단한 김치찌개 레시피"

internal val SUMMARY = ReelSummary("A quick dal.", listOf("cooking"))
internal val RULES_SUMMARY = ReelSummary("rules summary", emptyList())
internal val PLAN =
    QueryPlan(
        keywords = listOf("dal"),
        expansions = emptyList(),
        creators = emptyList(),
        topics = emptyList(),
        kinds = emptyList(),
        timeWindow = TimeWindow.ANY,
        language = "en",
    )

/** What every hybrid inference test runs against: fake models and ledger, the real prompts and budget. */
@OptIn(ExperimentalCoroutinesApi::class)
internal abstract class HybridInferenceFixture {
    protected val ledger = FakeLedger()
    protected val handles = FakeHandles(ledger)
    protected val device = FakeDevice()
    protected val settings = FakeSettings()
    protected val clock = FakeClock()
    protected val budget = CloudBudget(SettingsDataStore(MemoryDataStore()), settings, clock)

    protected fun TestScope.inference() =
        HybridInference(
            specs = { realTaskSpecs },
            handles = handles,
            device = device,
            settings = settings,
            budget = budget,
            pacer = CloudPacer(clock, perMinute = Int.MAX_VALUE),
            ledger = ledger,
            sensitivity = FakeSensitivity,
            dispatchers = TestDispatcherProvider(UnconfinedTestDispatcher(testScheduler)),
            clock = clock,
            logger = SilentLogger,
        )

    protected fun noOnDeviceModel() {
        device.state = device.state.copy(nano = EngineAvailability.ABSENT, gemma = EngineAvailability.ABSENT)
    }

    protected fun caption(
        text: String = ENGLISH_CAPTION,
        stored: SensitivityLevel? = null,
        fallback: () -> ReelSummary = { RULES_SUMMARY },
    ) = InferenceRequest(
        definition = AiTasks.reelSummary,
        vars = mapOf("caption" to PublicText(text)),
        storedSensitivity = stored,
        memoryId = "memory-1",
        fallback = fallback,
    )

    protected fun translate(text: String = "दाल तड़का बनाने का आसान तरीका") =
        InferenceRequest(
            definition = AiTasks.translate,
            vars = mapOf("caption" to PublicText(text)),
            fallback = { Translation("hi", "", null) },
        )

    protected fun answer(question: String = "what was that dal recipe") =
        InferenceRequest(
            definition = AiTasks.answer,
            vars = mapOf("question" to PrivateText.of(question), "memories" to PrivateText.of("[1] Dal tadka")),
            fallback = { "rules answer" },
        )

    /** A free-text task over public text, which the router sends `PREFER_ON_DEVICE`. */
    protected fun publicAnswer() =
        InferenceRequest(
            definition = AiTasks.answer,
            vars = mapOf("question" to PublicText(ENGLISH_CAPTION), "memories" to PublicText("[1] The dal")),
            fallback = { "rules answer" },
        )

    protected fun suggestedChat() =
        InferenceRequest(
            definition = AiTasks.cardChat,
            vars =
                mapOf(
                    "card" to PublicText("Paneer curry with the tomato and cream"),
                    "history" to PublicText("(none)"),
                    "question" to PublicText("What can you use to replace this ingredient?"),
                ),
            fallback = { "rules" },
        )

    protected fun narrative() =
        InferenceRequest(
            definition = AiTasks.mirrorNarrative,
            vars = mapOf("totals" to PrivateText.aggregate("recipes: 4\nworkouts: 2\nsecret item title")),
            minimized = mapOf("totals" to MinimizedText.totals(mapOf("recipes" to 4, "workouts" to 2))),
            fallback = { "rules narrative" },
        )

    protected fun plan(question: String): InferenceRequest<QueryPlan> {
        val typed = PrivateText.of(question)
        return InferenceRequest(
            definition = AiTasks.queryPlan,
            vars = mapOf("question" to typed),
            minimized = mapOf("question" to MinimizedText.question(typed)),
            fallback = { PLAN },
        )
    }
}
