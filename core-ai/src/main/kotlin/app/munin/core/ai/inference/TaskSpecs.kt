package app.munin.core.ai.inference

import android.graphics.Bitmap
import app.munin.core.routing.AiTask
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** One task's prompt, schema and limits, from `shared/prompts/tasks.json`. */
class TaskSpec internal constructor(
    val task: AiTask,
    val system: String,
    val user: String,
    val schemaJson: String?,
    val maxOutputTokens: Int,
    val temperature: Float,
)

/** Every task's spec. The file is shared with the web app and is the only source of Munin's prompts. */
class TaskSpecs private constructor(
    val version: Int,
    private val specs: Map<AiTask, TaskSpec>,
) {
    operator fun get(task: AiTask): TaskSpec = specs.getValue(task)

    companion object {
        /** The file's name among the module's assets, which Gradle points at `shared/prompts`. */
        const val ASSET_NAME = "tasks.json"

        private val FileJson = Json { ignoreUnknownKeys = true }

        /** Reads the file. A task it doesn't define is a build mistake, so it fails here at once. */
        fun parse(json: String): TaskSpecs {
            val file = FileJson.decodeFromString(TaskFile.serializer(), json)
            val specs =
                AiTask.entries.associateWith { task ->
                    val entry = requireNotNull(file.tasks[task.name]) { "The prompt file has no ${task.name}" }
                    TaskSpec(
                        task = task,
                        system = entry.system,
                        user = entry.user,
                        schemaJson = entry.schema?.toString(),
                        maxOutputTokens = entry.maxOutputTokens,
                        temperature = entry.temperature,
                    )
                }
            return TaskSpecs(file.version, specs)
        }
    }
}

@Serializable
internal class TaskFile(
    val version: Int,
    val tasks: Map<String, TaskEntry>,
)

@Serializable
internal class TaskEntry(
    val system: String,
    val user: String,
    val schema: JsonObject? = null,
    val maxOutputTokens: Int,
    val temperature: Float,
)

/**
 * A filled-in prompt. [DevicePrompt] may hold private text and only an on-device model takes it;
 * [CloudPrompt] was built only from public or minimized text. Neither converts into the other.
 */
internal sealed class TaskPrompt(
    val spec: TaskSpec,
    val user: String,
) {
    /** The frame a vision task looks at. Only a [DevicePrompt] can carry one. */
    open val image: Bitmap? get() = null

    /** What the model is sent: the task's instructions and the filled-in input. */
    val sentText: String get() = "${spec.system}\n\n$user"

    /** The one repair turn: the input, the reply that failed, and exactly what was wrong with it. */
    protected fun repairText(
        problem: String,
        badReply: String,
    ): String =
        listOf(
            user,
            "",
            "Your previous reply could not be used.",
            "Problem: $problem",
            "Previous reply: ${badReply.take(MAX_ECHOED_REPLY)}",
            spec.schemaJson?.let { "Reply again with only a JSON value matching this schema: $it" }
                ?: "Reply again, briefly.",
        ).joinToString("\n")

    protected companion object {
        private const val MAX_ECHOED_REPLY = 600
        private val PLACEHOLDER = Regex("\\{\\{(\\w+)\\}\\}")

        // The tags the templates fence data with. A caption holding one can't close its fence and speak as the prompt.
        private val FENCE =
            Regex(
                "<(/?)(caption|text|card|question|memories|fact|totals|thisWeek|lastWeek)\\b",
                RegexOption.IGNORE_CASE,
            )

        fun fill(
            spec: TaskSpec,
            vars: Map<String, DeviceText>,
        ): String =
            PLACEHOLDER.replace(spec.user) { match ->
                val name = match.groupValues[1]
                val value = requireNotNull(vars[name]) { "${spec.task}: missing prompt input \"$name\"" }
                FENCE.replace(value.text) { "‹${it.groupValues[1]}${it.groupValues[2]}" }
            }
    }
}

internal class DevicePrompt private constructor(
    spec: TaskSpec,
    user: String,
    override val image: Bitmap?,
) : TaskPrompt(spec, user) {
    fun repaired(
        problem: String,
        badReply: String,
    ): DevicePrompt = DevicePrompt(spec, repairText(problem, badReply), image)

    companion object {
        fun of(
            spec: TaskSpec,
            vars: Map<String, DeviceText>,
            image: Bitmap? = null,
        ): DevicePrompt = DevicePrompt(spec, fill(spec, vars), image)
    }
}

internal class CloudPrompt private constructor(
    spec: TaskSpec,
    user: String,
) : TaskPrompt(spec, user) {
    fun repaired(
        problem: String,
        badReply: String,
    ): CloudPrompt = CloudPrompt(spec, repairText(problem, badReply))

    companion object {
        fun of(
            spec: TaskSpec,
            vars: Map<String, CloudText>,
        ): CloudPrompt = CloudPrompt(spec, fill(spec, vars))
    }
}
