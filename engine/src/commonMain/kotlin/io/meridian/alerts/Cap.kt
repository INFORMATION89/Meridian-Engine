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
)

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

    @Suppress("CyclomaticComplexMethod", "ThrowsCount", "SwallowedException", "MagicNumber") // Flat field checks.
    fun parse(xml: String): CapMessage {
        val root = try {
            MiniXml.parse(xml)
        } catch (e: XmlFormatException) {
            throw CapFormatException("Not XML.")
        }
        if (root.name != "alert" || root.attributes["xmlns"] != NAMESPACE) throw CapFormatException("Not CAP 1.2.")
        fun need(name: String) = root.textOf(name) ?: throw CapFormatException("Missing $name.")
        val references = root.textOf("references")?.split(Regex("\\s+"))?.mapNotNull { triple ->
            val parts = triple.split(',')
            if (parts.size >= 3) parts[0] to parts.subList(1, parts.size - 1).joinToString(",") else null
        }.orEmpty()
        return CapMessage(
            sender = need("sender"),
            identifier = need("identifier"),
            sentMillis = time(need("sent")) ?: throw CapFormatException("Bad sent time."),
            status = need("status"),
            msgType = need("msgType"),
            scope = need("scope"),
            references = references,
            infos = root.all("info").map(::info),
        )
    }

    private fun info(node: XmlNode): CapInfo = CapInfo(
        language = node.textOf("language"),
        categories = node.all("category").mapNotNull { category(it.text.trim()) }.toSet().ifEmpty { setOf(AlertCategory.OTHER) },
        event = node.textOf("event") ?: throw CapFormatException("Missing event."),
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

    @Suppress("ComplexCondition", "MagicNumber") // One shape test.
    private fun polygon(text: String): List<Point> {
        val points = text.trim().split(Regex("\\s+")).map(::pair)
        if (points.size < 4 || points.first().lat != points.last().lat || points.first().lon != points.last().lon) {
            throw CapFormatException("Bad polygon.")
        }
        return points
    }

    @Suppress("ComplexCondition") // One shape test.
    private fun circle(text: String): Pair<Point, Double> {
        val parts = text.trim().split(Regex("\\s+"))
        val radius = parts.getOrNull(1)?.toDoubleOrNull()
        if (parts.size != 2 || radius == null || !radius.isFinite() || radius < 0) throw CapFormatException("Bad circle.")
        return pair(parts[0]) to radius
    }

    @Suppress("ComplexCondition", "MagicNumber") // Latitude and longitude limits.
    private fun pair(text: String): Point {
        val parts = text.split(',')
        val lat = parts.getOrNull(0)?.toDoubleOrNull()
        val lon = parts.getOrNull(1)?.toDoubleOrNull()
        if (parts.size != 2 || lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            throw CapFormatException("Bad coordinate.")
        }
        return Point(lat, lon)
    }

    internal fun time(text: String): Long? = try {
        Instant.parse(text.trim()).toEpochMilliseconds()
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun category(text: String): AlertCategory? = AlertCategory.entries.firstOrNull { it.name.equals(text, true) }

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

    @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "ComplexCondition", "LoopWithTooManyJumpStatements")
    fun assemble(
        messages: List<CapMessage>,
        point: Point,
        languageTag: String?,
        nowMillis: Long,
    ): AssembledAlerts {
        // Cancel withdraws what it references; an Update replaces what it references.
        val withdrawn = mutableSetOf<Pair<String, String>>()
        for (m in messages) if (m.status == "Actual" && m.scope == "Public" && m.msgType in setOf("Cancel", "Update")) {
            withdrawn += m.references
        }
        // The newest version of one identifier wins.
        val newest = messages.groupBy { it.sender to it.identifier }.mapValues { (_, v) -> v.maxBy { it.sentMillis } }.values
        var invalid = 0
        val out = mutableListOf<OfficialAlert>()
        for (m in newest) {
            if (m.status != "Actual" || m.scope != "Public" || m.msgType !in setOf("Alert", "Update")) continue
            if ((m.sender to m.identifier) in withdrawn) continue
            val info = chooseInfo(m.infos, languageTag) ?: continue
            val expires = info.expiresMillis
            if (expires == null) {
                invalid++
                continue
            }
            val effective = info.effectiveMillis ?: m.sentMillis
            if (nowMillis < effective || nowMillis >= expires) continue
            var matched: Pair<CapArea, AreaPrecision>? = null
            var testable = false
            for (area in info.areas) {
                if (area.polygons.isNotEmpty() || area.circles.isNotEmpty()) testable = true
                if (area.polygons.any { Geometry.inRing(point, it) }) {
                    matched = area to AreaPrecision.POLYGON
                    break
                }
                if (area.circles.any { (c, r) -> Geometry.inCircle(point, c, r) }) {
                    matched = area to AreaPrecision.CIRCLE
                    break
                }
            }
            if (matched == null) {
                if (!testable) invalid++
                continue
            }
            out += OfficialAlert(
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
                effectiveAtEpochMillis = effective,
                onsetAtEpochMillis = info.onsetMillis,
                expiresAtEpochMillis = expires,
                expiryEstimated = false,
                areaDescription = matched.first.description,
                areaPrecision = matched.second,
                routes = listOf(ROUTE),
            )
        }
        val ordered = out.sortedWith(
            compareBy<OfficialAlert> { it.severity.ordinal }
                .thenBy { it.urgency.ordinal }
                .thenBy { it.onsetAtEpochMillis ?: it.effectiveAtEpochMillis }
                .thenBy { it.id.sender }
                .thenBy { it.id.identifier },
        )
        return AssembledAlerts(ordered, invalid)
    }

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
