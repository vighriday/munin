package app.munin.core.ai.ondevice

import app.munin.core.ai.inference.AiTasks
import com.google.firebase.ai.type.JsonSchema
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.reflect.KClass

/**
 * The schemas behind Firebase AI Logic's `generateObject` on Gemma. The SDK hands the on-device model
 * only the target class, so every structured output Munin uses is registered here with its schema, as
 * soon as the registry exists.
 */
@Singleton
class SchemaRegistry
    @Inject
    constructor() {
        private val entries = ConcurrentHashMap<KClass<*>, SchemaEntry<*>>()

        init {
            AiTasks.registerSchemas(this)
        }

        fun <T : Any> register(schema: JsonSchema<T>) {
            entries[schema.clazz] = SchemaEntry(schema.clazz, JsonSchemaEncoder.encode(schema), schema.getSerializer())
        }

        @Suppress("UNCHECKED_CAST")
        internal fun <T : Any> entryFor(type: KClass<T>): SchemaEntry<T>? = entries[type] as SchemaEntry<T>?
    }

/** One registered output: the JSON schema Gemma is constrained to, and how to read its answer. */
internal class SchemaEntry<T : Any>(
    val type: KClass<T>,
    val jsonSchema: String,
    private val serializer: KSerializer<T>,
) {
    /** The answer as [T], or null when it isn't valid for this schema. */
    fun decode(raw: String): T? =
        try {
            ModelJson.decodeFromString(serializer, jsonIn(raw))
        } catch (e: IllegalArgumentException) {
            // kotlinx.serialization's SerializationException is an IllegalArgumentException.
            null
        }

    /** A model may wrap its JSON in a code fence or a sentence; only the JSON itself is read. */
    private fun jsonIn(text: String): String {
        val start = text.indexOfFirst { it == '{' || it == '[' }
        if (start < 0) return text
        val end = text.lastIndexOf(if (text[start] == '{') '}' else ']')
        return if (end > start) text.substring(start, end + 1) else text
    }

    private companion object {
        val ModelJson =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
                coerceInputValues = true
            }
    }
}

/** Writes a Firebase [JsonSchema] as the standard JSON Schema LiteRT-LM constrains its output to. */
internal object JsonSchemaEncoder {
    fun encode(schema: JsonSchema<*>): String = element(schema).toString()

    private fun element(schema: JsonSchema<*>): JsonObject =
        buildJsonObject {
            val options = schema.anyOf
            if (options != null) {
                put("anyOf", JsonArray(options.map(::element)))
                return@buildJsonObject
            }
            val type = schema.type.lowercase()
            if (schema.nullable == true) {
                put("type", JsonArray(listOf(JsonPrimitive(type), JsonPrimitive("null"))))
            } else {
                put("type", type)
            }
            schema.description?.let { put("description", it) }
            schema.enum?.let { values -> put("enum", JsonArray(values.map(::JsonPrimitive))) }
            schema.properties?.let { properties ->
                put("properties", JsonObject(properties.mapValues { element(it.value) }))
            }
            schema.required?.takeIf { it.isNotEmpty() }?.let { names ->
                put("required", JsonArray(names.map(::JsonPrimitive)))
            }
            schema.items?.let { put("items", element(it)) }
            schema.minItems?.let { put("minItems", it) }
            schema.maxItems?.let { put("maxItems", it) }
        }
}
