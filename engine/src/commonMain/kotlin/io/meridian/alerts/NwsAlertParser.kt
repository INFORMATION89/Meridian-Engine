package io.meridian.alerts

import io.meridian.AlertCategory
import io.meridian.AlertCertainty
import io.meridian.AlertId
import io.meridian.AlertMessageType
import io.meridian.AlertSeverity
import io.meridian.AlertUrgency
import io.meridian.AreaPrecision
import io.meridian.OfficialAlert
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Instant

internal class NwsFormatException : Exception("Invalid NWS GeoJSON.")

/** Parsed point-query response. Retain future alerts so cached answers can be evaluated at read time. */
internal class NwsAlertPage(val alerts: List<OfficialAlert>, val invalidCount: Int) {
    fun activeAt(nowMillis: Long): List<OfficialAlert> = alerts.filter {
        it.effectiveAtEpochMillis <= nowMillis && nowMillis < it.expiresAtEpochMillis
    }
}

internal object NwsAlertParser {
    private class Message(
        val alert: OfficialAlert? = null,
        val withdrawn: Set<AlertId> = emptySet(),
        val invalid: Boolean = false,
    )

    fun parse(json: String): NwsAlertPage {
        val features = features(json)
        val messages = features.map(::message)
        val withdrawn = messages.flatMap { it.withdrawn }.toSet()
        val newest = messages.mapNotNull { it.alert }.groupBy { it.id }.values.map { versions ->
            versions.maxBy { it.sentAtEpochMillis }
        }
        val ordered = newest.filter { it.id !in withdrawn }.sortedWith(ALERT_ORDER)
        return NwsAlertPage(ordered, messages.count { it.invalid })
    }

    private fun features(json: String): JsonArray {
        val root = try {
            Json.parseToJsonElement(json) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        if (root?.string("type") != "FeatureCollection") throw NwsFormatException()
        return root["features"] as? JsonArray ?: throw NwsFormatException()
    }

    // A flat classification keeps filtering separate from normalization and withdrawal.
    @Suppress("CyclomaticComplexMethod")
    private fun message(element: JsonElement): Message {
        val feature = element as? JsonObject ?: return Message(invalid = true)
        val props = feature["properties"] as? JsonObject ?: return Message(invalid = true)
        if (feature.string("type") != "Feature") return Message(invalid = true)
        val status = props.string("status") ?: return Message(invalid = true)
        val scope = props.string("scope") ?: return Message(invalid = true)
        val type = props.string("messageType") ?: return Message(invalid = true)
        if (status != "Actual" || scope != "Public") return Message()
        if (type !in setOf("Alert", "Update", "Cancel")) return Message()
        val withdrawn = if (type == "Update" || type == "Cancel") references(props) else emptySet()
        if (type == "Cancel") return Message(withdrawn = withdrawn)
        val alert = alert(feature, props, type)
        return Message(alert, withdrawn, invalid = alert == null)
    }

    private fun references(props: JsonObject): Set<AlertId> =
        (props["references"] as? JsonArray).orEmpty().mapNotNull { item ->
            val ref = item as? JsonObject ?: return@mapNotNull null
            val sender = ref.string("sender") ?: return@mapNotNull null
            val id = ref.string("identifier") ?: return@mapNotNull null
            AlertId(sender, id)
        }.toSet()

    private data class AlertFields(
        val id: AlertId,
        val event: String,
        val area: String,
        val sent: Long,
        val effective: Long,
        val expires: Long,
        val precision: AreaPrecision,
    )

    /** Validate required fields before mapping optional source text. */
    @Suppress("ReturnCount", "CyclomaticComplexMethod") // Missing required fields make the entry unusable.
    private fun fields(feature: JsonObject, p: JsonObject): AlertFields? {
        val sender = p.string("sender") ?: return null
        val id = p.string("id") ?: return null
        val event = p.string("event") ?: return null
        val area = p.string("areaDesc") ?: return null
        val sent = p.time("sent") ?: return null
        val effective = if (p["effective"] == null || p["effective"] is JsonNull) sent
            else p.time("effective") ?: return null
        val expires = p.time("expires") ?: return null
        val precision = precision(feature) ?: return null
        return AlertFields(AlertId(sender, id), event, area, sent, effective, expires, precision)
    }

    private fun precision(feature: JsonObject): AreaPrecision? {
        val geometry = feature["geometry"] ?: return null
        if (geometry is JsonNull) return AreaPrecision.REGION_CODE_ONLY
        val shape = geometry as? JsonObject ?: return null
        if (shape.string("type") !in setOf("Polygon", "MultiPolygon")) return null
        if ((shape["coordinates"] as? JsonArray).isNullOrEmpty()) return null
        return AreaPrecision.POLYGON
    }

    private fun alert(feature: JsonObject, p: JsonObject, type: String): OfficialAlert? {
        val f = fields(feature, p) ?: return null
        val category = AlertCategory.entries.firstOrNull { it.name.equals(p.string("category"), true) }
        return OfficialAlert(
            id = f.id,
            senderName = p.string("senderName") ?: f.id.sender,
            event = f.event,
            headline = p.string("headline"),
            description = p.string("description"),
            instruction = p.string("instruction"),
            web = p.string("web"),
            languageTag = p.string("language"),
            severity = enumOrUnknown(p.string("severity"), AlertSeverity.UNKNOWN),
            urgency = enumOrUnknown(p.string("urgency"), AlertUrgency.UNKNOWN),
            certainty = enumOrUnknown(p.string("certainty"), AlertCertainty.UNKNOWN),
            categories = setOf(category ?: AlertCategory.OTHER),
            messageType = if (type == "Update") AlertMessageType.UPDATE else AlertMessageType.ALERT,
            sentAtEpochMillis = f.sent,
            effectiveAtEpochMillis = f.effective,
            onsetAtEpochMillis = p.time("onset"),
            expiresAtEpochMillis = f.expires,
            expiryEstimated = false,
            areaDescription = f.area,
            areaPrecision = f.precision,
            routes = listOf("NWS"),
            endsAtEpochMillis = p.time("ends"),
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

    private fun JsonObject.time(key: String): Long? = try {
        string(key)?.let { Instant.parse(it).toEpochMilliseconds() }
    } catch (_: IllegalArgumentException) {
        null
    }

    private inline fun <reified T : Enum<T>> enumOrUnknown(text: String?, unknown: T): T =
        enumValues<T>().firstOrNull { it.name.equals(text, true) } ?: unknown
}
