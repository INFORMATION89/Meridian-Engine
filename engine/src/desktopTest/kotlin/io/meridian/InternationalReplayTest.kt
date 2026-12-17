package io.meridian

import io.meridian.openmeteo.parseModels
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.serialization.json.Json

/** Offline bridge to the real internal parser and blend. Inputs are one station-run per line. */
class InternationalReplayTest {
    private val models = listOf(ForecastModel.GFS_GLOBAL, ForecastModel.ECMWF_IFS)

    private fun forecasts(line: String): List<Forecast> {
        val pair = parseModels(line, listOf("gfs_global", "ecmwf_ifs"))
        assertEquals(pair.first().hourly.map { it.time }, pair.last().hourly.map { it.time })
        val blend = blendOf(models.zip(pair), Instant.DISTANT_PAST)
        return pair + listOfNotNull(blend?.forecast)
    }

    @Test
    fun missingContributor() {
        val input = """
            {"timezone":"UTC","utc_offset_seconds":0,"hourly":{"time":[0],"temperature_2m_gfs_global":[10]},
             "hourly_units":{"temperature_2m_gfs_global":"°C"},"daily":{"time":[0]}}
        """.trimIndent()
        assertEquals(models.size, forecasts(input).size)
    }

    @Test
    fun replay() {
        val directory = System.getenv("MERIDIAN_REPLAY")?.let(::File) ?: return
        val sha = MessageDigest.getInstance("SHA-256")
        File(directory, "output.tsv").bufferedWriter().use { output ->
            File(directory, "input.ndjson").forEachLine { line ->
                val digest = sha.digest(line.toByteArray()).toHexString()
                output.append(digest).append('\t').appendLine(Json.encodeToString(forecasts(line)))
            }
        }
    }
}
