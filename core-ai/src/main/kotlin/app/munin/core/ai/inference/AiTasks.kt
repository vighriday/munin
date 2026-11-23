package app.munin.core.ai.inference

import app.munin.core.ai.ondevice.SchemaRegistry
import app.munin.core.routing.AiTask
import com.google.firebase.ai.type.JsonSchema
import kotlinx.coroutines.flow.collect

/** Whether a model's output can be used, with the cleaned value or exactly what was wrong. */
internal sealed interface TaskCheck<out T> {
    data class Valid<T>(
        val value: T,
    ) : TaskCheck<T>

    data class Invalid(
        val problem: String,
    ) : TaskCheck<Nothing>
}

/** One AI task and the type of its output. The members of [AiTasks] are the only instances. */
sealed class TaskDefinition<T : Any>(
    val task: AiTask,
) {
    /** Sends [prompt] once. With [onChunk] a free-text task streams its answer through it. */
    internal abstract suspend fun <P : TaskPrompt> ask(
        model: ModelHandle<P>,
        prompt: P,
        onChunk: (suspend (ModelChunk) -> Unit)?,
    ): ModelReply<T>

    internal abstract fun check(value: T?): TaskCheck<T>
}

/** A task answered with a typed object, through `generateObject`. */
class StructuredTask<T : Any> internal constructor(
    task: AiTask,
    internal val schema: JsonSchema<T>,
    private val rule: (T) -> TaskCheck<T>,
) : TaskDefinition<T>(task) {
    override suspend fun <P : TaskPrompt> ask(
        model: ModelHandle<P>,
        prompt: P,
        onChunk: (suspend (ModelChunk) -> Unit)?,
    ): ModelReply<T> = model.generateObject(prompt, schema)

    override fun check(value: T?): TaskCheck<T> =
        if (value == null) TaskCheck.Invalid("the reply is not JSON matching the schema") else rule(value)

    internal fun registerIn(registry: SchemaRegistry) = registry.register(schema)
}

/** A task answered in free text. */
class TextTask internal constructor(
    task: AiTask,
) : TaskDefinition<String>(task) {
    override suspend fun <P : TaskPrompt> ask(
        model: ModelHandle<P>,
        prompt: P,
        onChunk: (suspend (ModelChunk) -> Unit)?,
    ): ModelReply<String> {
        if (onChunk == null) return model.generateText(prompt)
        val text = StringBuilder()
        var onDevice = false
        model.streamText(prompt).collect { chunk ->
            text.append(chunk.text)
            onDevice = chunk.onDevice
            onChunk(chunk)
        }
        return ModelReply(text.toString(), text.toString(), onDevice)
    }

    override fun check(value: String?): TaskCheck<String> {
        val text = value?.trim().orEmpty()
        return if (text.isEmpty()) TaskCheck.Invalid("the reply is empty") else TaskCheck.Valid(text)
    }
}

/** Every AI task Munin runs, each with its output type and the rules its schema can't state. */
object AiTasks {
    val cardExtract: StructuredTask<CardDraft> =
        StructuredTask(AiTask.CARD_EXTRACT, CardDraft.firebaseAISchema(), TaskRules::cardDraft)
    val reelSummary: StructuredTask<ReelSummary> =
        StructuredTask(AiTask.REEL_SUMMARY, ReelSummary.firebaseAISchema(), TaskRules::reelSummary)
    val translate: StructuredTask<Translation> =
        StructuredTask(AiTask.TRANSLATE, Translation.firebaseAISchema(), TaskRules::translation)
    val sensitivityScreen: StructuredTask<SensitivityVerdict> =
        StructuredTask(AiTask.SENSITIVITY_SCREEN, SensitivityVerdict.firebaseAISchema(), TaskRules::verdict)
    val queryPlan: StructuredTask<QueryPlan> =
        StructuredTask(AiTask.QUERY_PLAN, QueryPlan.firebaseAISchema()) { TaskCheck.Valid(it) }
    val quiz: StructuredTask<QuizItem> =
        StructuredTask(AiTask.QUIZ, QuizItem.firebaseAISchema(), TaskRules::quiz)
    val topicDigest: StructuredTask<TopicDigest> =
        StructuredTask(AiTask.TOPIC_DIGEST, TopicDigest.firebaseAISchema(), TaskRules::topicDigest)
    val frameDescribe: StructuredTask<FrameNote> =
        StructuredTask(AiTask.FRAME_DESCRIBE, FrameNote.firebaseAISchema()) { TaskCheck.Valid(it) }

    val cardChat: TextTask = TextTask(AiTask.CARD_CHAT)
    val answer: TextTask = TextTask(AiTask.ANSWER)
    val mirrorNarrative: TextTask = TextTask(AiTask.MIRROR_NARRATIVE)
    val weeklyNarrative: TextTask = TextTask(AiTask.WEEKLY_NARRATIVE)

    internal val structured: List<StructuredTask<*>> =
        listOf(cardExtract, reelSummary, translate, sensitivityScreen, queryPlan, quiz, topicDigest, frameDescribe)

    internal val all: List<TaskDefinition<*>> =
        structured + listOf(cardChat, answer, mirrorNarrative, weeklyNarrative)

    /** Gives the on-device bridge the schema of every structured output Munin uses. */
    internal fun registerSchemas(registry: SchemaRegistry) = structured.forEach { it.registerIn(registry) }
}

/** The rules a schema can't state. Each returns the output to use, or what's wrong with it. */
internal object TaskRules {
    private const val MAX_TOPICS = 4
    private const val QUIZ_OPTIONS = 4

    fun cardDraft(card: CardDraft): TaskCheck<CardDraft> =
        when {
            card.title.isBlank() -> TaskCheck.Invalid("\$.title must not be empty")
            card.confidence !in 0.0..1.0 -> TaskCheck.Invalid("\$.confidence must be between 0 and 1")
            else -> TaskCheck.Valid(card)
        }

    fun reelSummary(summary: ReelSummary): TaskCheck<ReelSummary> {
        if (summary.summary.isBlank()) return TaskCheck.Invalid("\$.summary must not be empty")
        val topics = summary.topics.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return TaskCheck.Valid(ReelSummary(summary.summary.trim(), topics.take(MAX_TOPICS)))
    }

    fun translation(translation: Translation): TaskCheck<Translation> =
        if (translation.englishText.isBlank()) {
            TaskCheck.Invalid("\$.englishText must not be empty")
        } else {
            TaskCheck.Valid(translation)
        }

    fun verdict(verdict: SensitivityVerdict): TaskCheck<SensitivityVerdict> =
        if (verdict.confidence in 0.0..1.0) {
            TaskCheck.Valid(verdict)
        } else {
            TaskCheck.Invalid("\$.confidence must be between 0 and 1")
        }

    fun quiz(quiz: QuizItem): TaskCheck<QuizItem> {
        val distinct = quiz.options.map { it.trim().lowercase() }.toSet()
        return when {
            quiz.question.isBlank() -> TaskCheck.Invalid("\$.question must not be empty")
            quiz.options.size != QUIZ_OPTIONS -> TaskCheck.Invalid("\$.options must have exactly 4 entries")
            distinct.size != QUIZ_OPTIONS || "" in distinct ->
                TaskCheck.Invalid("\$.options must be 4 different, non-empty answers")
            quiz.answerIndex !in 0 until QUIZ_OPTIONS -> TaskCheck.Invalid("\$.answerIndex must be from 0 to 3")
            else -> TaskCheck.Valid(quiz)
        }
    }

    fun topicDigest(digest: TopicDigest): TaskCheck<TopicDigest> {
        val points = digest.points.filter { it.text.isNotBlank() }
        return if (points.isEmpty()) {
            TaskCheck.Invalid("\$.points must not be empty")
        } else {
            TaskCheck.Valid(TopicDigest(points))
        }
    }
}
