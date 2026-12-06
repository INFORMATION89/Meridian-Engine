package io.meridian.alerts

import io.meridian.AlertCategory
import io.meridian.AlertCertainty
import io.meridian.AlertId
import io.meridian.AlertMessageType
import io.meridian.AlertSeverity
import io.meridian.AlertUrgency
import io.meridian.AreaPrecision
import io.meridian.OfficialAlert
import kotlin.time.Instant

internal class CapFormatException(message: String) : Exception(message)

internal class CapArea(
    val description: String,
    val polygons: List<List<Point>>,
    val circles: List<Pair<Point, Double>>,
) {
    /** Whether the area has any geometry to test a point against. */
    val testable: Boolean get() = polygons.isNotEmpty() || circles.isNotEmpty()
}

/** Only the CAP fields Meridian exposes. `parameter` and `contact` (they name forecasters) are never read. */
internal data class CapInfo(
    val language: String?,
    val categories: Set<AlertCategory>,
    val event: String,
    val urgency: AlertUrgency,
    val severity: AlertSeverity,
    val certainty: AlertCertainty,
    val effectiveMillis: Long?,
    val onsetMillis: Long?,
    val expiresMillis: Long?,
    val senderName: String,
    val headline: String?,
    val description: String?,
    val instruction: String?,
    val web: String?,
    val areas: List<CapArea>,
)

internal data class CapMessage(
    val sender: String,
    val identifier: String,
    val sentMillis: Long,
    val status: String,
    val msgType: String,
    val scope: String,
    /** (sender, identifier) of each referenced message. */
    val references: List<Pair<String, String>>,
    val infos: List<CapInfo>,
)

internal object CapParser {
    private const val NAMESPACE = "urn:oasis:names:tc:emergency:cap:1.2"
    private const val MAX_TEXT = 8_000
    private const val MIN_POLYGON_POINTS = 4
    private const val MIN_REFERENCE_PARTS = 3
    private const val MAX_LATITUDE = 90.0
    private const val MAX_LONGITUDE = 180.0
    private val WHITESPACE = Regex("\\s+")

    fun parse(xml: String): CapMessage {
        val root = parseXml(xml)
        if (root.name != "alert" || root.attributes["xmlns"] != NAMESPACE) throw CapFormatException("Not CAP 1.2.")
        return CapMessage(
            sender = root.need("sender"),
            identifier = root.need("identifier"),
            sentMillis = time(root.need("sent")) ?: throw CapFormatException("Bad sent time."),
            status = root.need("status"),
            msgType = root.need("msgType"),
            scope = root.need("scope"),
            references = root.textOf("references")?.split(WHITESPACE)?.mapNotNull(::reference).orEmpty(),
            infos = root.all("info").map(::info),
        )
    }

    private fun parseXml(xml: String): XmlNode = try {
        MiniXml.parse(xml)
    } catch (_: XmlFormatException) {
        throw CapFormatException("Not XML.")
    }

    private fun XmlNode.need(name: String): String = textOf(name) ?: throw CapFormatException("Missing $name.")

    private fun reference(triple: String): Pair<String, String>? {
        val parts = triple.split(',')
        if (parts.size < MIN_REFERENCE_PARTS) return null
        return parts[0] to parts.subList(1, parts.size - 1).joinToString(",")
    }

    private fun info(node: XmlNode): CapInfo = CapInfo(
        language = node.textOf("language"),
        categories = node.all("category").mapNotNull { category(it.text.trim()) }.toSet()
            .ifEmpty { setOf(AlertCategory.OTHER) },
        event = node.need("event"),
        urgency = enumOrUnknown(node.textOf("urgency"), AlertUrgency.UNKNOWN),
        severity = enumOrUnknown(node.textOf("severity"), AlertSeverity.UNKNOWN),
        certainty = enumOrUnknown(node.textOf("certainty"), AlertCertainty.UNKNOWN),
        effectiveMillis = node.textOf("effective")?.let(::time),
        onsetMillis = node.textOf("onset")?.let(::time),
        expiresMillis = node.textOf("expires")?.let(::time),
        senderName = node.textOf("senderName") ?: "",
        headline = node.textOf("headline")?.take(MAX_TEXT),
        description = node.textOf("description")?.take(MAX_TEXT),
        instruction = node.textOf("instruction")?.take(MAX_TEXT),
        web = node.textOf("web")?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
        areas = node.all("area").map(::area),
    )

    private fun area(node: XmlNode): CapArea = CapArea(
        description = node.textOf("areaDesc") ?: "",
        polygons = node.all("polygon").map { polygon(it.text) },
        circles = node.all("circle").map { circle(it.text) },
    )

    private fun polygon(text: String): List<Point> {
        val points = text.trim().split(WHITESPACE).map(::pair)
        val open = points.size < MIN_POLYGON_POINTS || !points.first().sameAs(points.last())
        if (open) throw CapFormatException("Bad polygon.")
        return points
    }

    private fun circle(text: String): Pair<Point, Double> {
        val parts = text.trim().split(WHITESPACE)
        val radius = parts.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
        if (parts.size != 2 || radius == null) throw CapFormatException("Bad circle.")
        return pair(parts[0]) to radius
    }

    private fun pair(text: String): Point {
        val parts = text.split(',')
        val point = if (parts.size == 2) coordinates(parts[0], parts[1]) else null
        return point ?: throw CapFormatException("Bad coordinate.")
    }

    private fun coordinates(latitude: String, longitude: String): Point? {
        val lat = degrees(latitude, MAX_LATITUDE)
        val lon = degrees(longitude, MAX_LONGITUDE)
        return if (lat != null && lon != null) Point(lat, lon) else null
    }

    private fun Point.sameAs(other: Point) = lat == other.lat && lon == other.lon

    private fun degrees(text: String, limit: Double): Double? = text.toDoubleOrNull()?.takeIf { it in -limit..limit }

    internal fun time(text: String): Long? = try {
        Instant.parse(text.trim()).toEpochMilliseconds()
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun category(text: String): AlertCategory? =
        AlertCategory.entries.firstOrNull { it.name.equals(text, true) }

    private inline fun <reified T : Enum<T>> enumOrUnknown(text: String?, unknown: T): T =
        enumValues<T>().firstOrNull { it.name.equals(text, true) } ?: unknown
}

/** What the assembler found, apart from the alerts themselves. */
internal class AssembledAlerts(
    val alerts: List<OfficialAlert>,
    /** Messages that were dropped because they are unusable (no expiry, or no testable area). */
    val invalidCount: Int,
)

internal object AlertAssembler {
    private const val ROUTE = "SMN"
    private val SHOWN_TYPES = setOf("Alert", "Update")
    private val WITHDRAWING_TYPES = setOf("Cancel", "Update")
    private val ORDER = compareBy<OfficialAlert> { it.severity.ordinal }
        .thenBy { it.urgency.ordinal }
        .thenBy { it.onsetAtEpochMillis ?: it.effectiveAtEpochMillis }
        .thenBy { it.id.sender }
        .thenBy { it.id.identifier }

    private sealed interface Verdict {
        /** Not shown now: another version, withdrawn, other language, not in effect or not at this point. */
        data object Hidden : Verdict

        /** Unusable: no expiry, or no area that can be tested. Counted. */
        data object Invalid : Verdict

        class Shown(val alert: OfficialAlert) : Verdict
    }

    fun assemble(
        messages: List<CapMessage>,
        point: Point,
        languageTag: String?,
        nowMillis: Long,
    ): AssembledAlerts {
        // Cancel withdraws what it references; an Update replaces what it references.
        val withdrawn = messages.filter { it.isPublicActual(WITHDRAWING_TYPES) }.flatMap { it.references }.toSet()
        // The newest version of one identifier wins.
        val newest = messages.groupBy { it.sender to it.identifier }.mapValues { (_, v) -> v.maxBy { it.sentMillis } }
        val verdicts = newest.values
            .filter { it.isPublicActual(SHOWN_TYPES) && (it.sender to it.identifier) !in withdrawn }
            .map { verdict(it, point, languageTag, nowMillis) }
        val alerts = verdicts.filterIsInstance<Verdict.Shown>().map { it.alert }.sortedWith(ORDER)
        return AssembledAlerts(alerts, verdicts.count { it === Verdict.Invalid })
    }

    private fun CapMessage.isPublicActual(types: Set<String>) =
        (status to scope) == ("Actual" to "Public") && msgType in types

    private fun CapInfo.effectiveFor(m: CapMessage) = effectiveMillis ?: m.sentMillis

    private fun verdict(m: CapMessage, point: Point, languageTag: String?, nowMillis: Long): Verdict {
        val info = chooseInfo(m.infos, languageTag)
        val expires = info?.expiresMillis
        return when {
            info == null -> Verdict.Hidden
            expires == null -> Verdict.Invalid
            nowMillis !in info.effectiveFor(m)..<expires -> Verdict.Hidden
            else -> located(m, info, expires, point)
        }
    }

    private fun located(m: CapMessage, info: CapInfo, expires: Long, point: Point): Verdict {
        val hit = info.areas.firstNotNullOfOrNull { area -> precisionAt(area, point)?.let { area to it } }
        return when {
            hit != null -> Verdict.Shown(alert(m, info, expires, hit))
            info.areas.any { it.testable } -> Verdict.Hidden
            else -> Verdict.Invalid
        }
    }

    private fun precisionAt(area: CapArea, point: Point): AreaPrecision? = when {
        area.polygons.any { Geometry.inRing(point, it) } -> AreaPrecision.POLYGON
        area.circles.any { (c, r) -> Geometry.inCircle(point, c, r) } -> AreaPrecision.CIRCLE
        else -> null
    }

    private fun alert(m: CapMessage, info: CapInfo, expires: Long, hit: Pair<CapArea, AreaPrecision>) = OfficialAlert(
        id = AlertId(m.sender, m.identifier),
        senderName = info.senderName,
        event = info.event,
        headline = info.headline,
        description = info.description,
        instruction = info.instruction,
        web = info.web,
        languageTag = info.language,
        severity = info.severity,
        urgency = info.urgency,
        certainty = info.certainty,
        categories = info.categories,
        messageType = if (m.msgType == "Update") AlertMessageType.UPDATE else AlertMessageType.ALERT,
        sentAtEpochMillis = m.sentMillis,
        effectiveAtEpochMillis = info.effectiveFor(m),
        onsetAtEpochMillis = info.onsetMillis,
        expiresAtEpochMillis = expires,
        expiryEstimated = false,
        areaDescription = hit.first.description,
        areaPrecision = hit.second,
        routes = listOf(ROUTE),
    )

    /** The app's language, else the same language family, else the first block. */
    private fun chooseInfo(infos: List<CapInfo>, languageTag: String?): CapInfo? {
        if (infos.isEmpty()) return null
        if (languageTag == null) return infos.first()
        val wanted = languageTag.lowercase()
        val family = wanted.substringBefore('-')
        return infos.firstOrNull { it.language?.lowercase() == wanted }
            ?: infos.firstOrNull { it.language?.lowercase()?.substringBefore('-') == family }
            ?: infos.first()
    }
}
