package io.meridian.openmeteo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Thrown for any malformed JSON. Carries no part of the input, so no source text can leak. */
internal class JsonFormatException : Exception("Malformed JSON.")

/**
 * Reads JSON with kotlinx-serialization into plain Kotlin values (Map, List, String, Double,
 * Boolean, null). Numbers are Doubles. Nesting is bounded.
 */
internal object MiniJson {
    private const val MAX_DEPTH = 8

    @Suppress("SwallowedException") // The parser message can quote the input; callers must not see it.
    fun parse(text: String): Any? = try {
        toValue(Json.parseToJsonElement(text), 0)
    } catch (failure: IllegalArgumentException) {
        throw JsonFormatException()
    }

    private fun toValue(element: JsonElement, depth: Int): Any? {
        if (depth > MAX_DEPTH) throw JsonFormatException()
        return when (element) {
            is JsonNull -> null
            is JsonObject -> element.mapValuesTo(linkedMapOf()) { toValue(it.value, depth + 1) }
            is JsonArray -> element.map { toValue(it, depth + 1) }
            is JsonPrimitive -> if (element.isString) element.content else primitive(element)
        }
    }

    private fun primitive(element: JsonPrimitive): Any = when (element.content) {
        "true" -> true
        "false" -> false
        else -> element.content.toDouble()
    }
}
