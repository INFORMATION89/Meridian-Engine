package io.meridian.verification

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json as KotlinxJson

/** Reads the committed sample files into Map, List, String, Double, Boolean or null. */
internal object Json {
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
}
