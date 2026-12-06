@file:OptIn(ExperimentalSerializationApi::class)

package io.meridian.cli

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.Json as KotlinxJson

/** Plain-value JSON (place-lookup answers in, `--json` out) on top of kotlinx-serialization. */
internal object Json {
    /** Parses [text]; returns Map, List, String, Double, Boolean or null. Throws [IllegalArgumentException] if invalid. */
    fun parse(text: String): Any? = toValue(KotlinxJson.parseToJsonElement(text))

    private fun toValue(element: JsonElement): Any? = when (element) {
        is JsonNull -> null
        is JsonObject -> element.mapValuesTo(linkedMapOf()) { toValue(it.value) }
        is JsonArray -> element.map(::toValue)
        is JsonPrimitive -> primitive(element)
    }

    private fun primitive(element: JsonPrimitive): Any = when {
        element.isString -> element.content
        element.content == "true" -> true
        element.content == "false" -> false
        else -> element.content.toDouble()
    }

    /** A number already formatted by the caller, written exactly as given. */
    class Raw(val text: String)

    /** Compact JSON for maps, lists, strings, [Raw] numbers, booleans and null. Object keys keep insertion order. */
    fun write(value: Any?): String = toElement(value).toString()

    private fun toElement(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is Raw -> JsonUnquotedLiteral(value.text)
        is Boolean -> JsonPrimitive(value)
        is String -> JsonPrimitive(value)
        else -> container(value)
    }

    private fun container(value: Any): JsonElement = when (value) {
        is Map<*, *> -> JsonObject(value.entries.associateTo(linkedMapOf()) { (it.key as String) to toElement(it.value) })
        is List<*> -> JsonArray(value.map(::toElement))
        else -> unsupported()
    }

    private fun unsupported(): Nothing = throw IllegalArgumentException("Unsupported JSON value.")
}
