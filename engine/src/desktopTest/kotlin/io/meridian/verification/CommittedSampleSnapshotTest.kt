@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.DataNature
import io.meridian.contractspike.Derivation
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.MissingReason
import io.meridian.contractspike.NativeResolution
import io.meridian.contractspike.Provenance
import io.meridian.contractspike.QualityState
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.Retrieval
import io.meridian.contractspike.Sample
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.Series
import io.meridian.contractspike.SourceIdentity
import io.meridian.contractspike.TimeStatistic
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.VerticalReference
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherUnit
import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Ingests the committed Open-Meteo single-run sample (task 16) as issued forecast snapshots.
 * Offline: reads files from the repository, never the network. The observations are not part of Git.
 */
class CommittedSampleSnapshotTest {
    private val hour = 3_600_000L
    private val sample = File("../datasets/m0_3_mexico_sample")

    @Test
    fun theCommittedSampleIngestsAsTwentyOneIssuedSnapshotsAndIsIdempotent() = runBlocking {
        assertTrue(sample.isDirectory, "Expected the committed sample at ${sample.absolutePath}")
        val manifest = Json.parse(File(sample, "manifest.json").readText()) as Map<*, *>
        val stations = (manifest["stations"] as List<*>).map { it as Map<*, *> }
        val accessDay = Instant.parse(manifest["access_date_utc"] as String + "T00:00:00Z").toEpochMilli()
        val clock = FixtureClock(accessDay + hour)
        val archive = InMemoryForecastSnapshotArchive(clock.asWeatherClock())

        val candidates = candidates(stations, accessDay)
        assertEquals(21, candidates.size)
        val first = candidates.map { archive.ingest(it) }
        assertTrue(first.all { it is IngestResult.Stored })
        // Ingesting the whole sample again stores nothing new.
        assertTrue(candidates.map { archive.ingest(it) }.all { it is IngestResult.Unchanged })
        assertEquals(21, archive.keys().size)
        assertTrue(archive.keys().all { archive.versions(it).size == 1 })

        val run = archive.original(
            SnapshotKey("open-meteo", "ecmwf_ifs", Instant.parse("2025-07-17T00:00:00Z").toEpochMilli(), "766793-99999"),
        )!!
        val series = run.data.series.associateBy { it.quantity }
        val temperature = series.getValue(Quantity.AIR_TEMPERATURE).samples
        assertEquals(72, temperature.size)
        assertEquals(0L, temperature.first().forecastLeadMillis)
        assertEquals(71 * hour, temperature.last().forecastLeadMillis)
        val precipitation = series.getValue(Quantity.PRECIPITATION_AMOUNT).samples
        assertEquals(72, precipitation.size)
        assertEquals(MissingReason.NOT_PROVIDED, assertIs<SampleValue.Missing>(precipitation.first().value).reason)
        assertEquals(0L, precipitation[1].forecastLeadMillis)
        assertEquals(2223.0, run.point.elevationMeters)
    }

    private fun candidates(stations: List<Map<*, *>>, accessDay: Long): List<ForecastSnapshotCandidate> {
        val files = File(sample, "forecasts").listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }
        return files.flatMap { file ->
            val bytes = file.readBytes()
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val points = (Json.parse(String(bytes, Charsets.UTF_8)) as List<*>).map { it as Map<*, *> }
            points.mapIndexed { index, point ->
                val hourly = point["hourly"] as Map<*, *>
                val times = (hourly["time"] as List<*>).map { it as String }
                val issued = Instant.parse(times.first() + ":00Z").toEpochMilli()
                val station = stations[index]
                val pointId = station["station_id"] as String
                val provenance = Provenance(
                    DataNature.FORECAST,
                    SourceIdentity("open-meteo", "ecmwf_ifs", null, null),
                    issued,
                    Retrieval(accessDay, Long.MAX_VALUE, DataFreshness.FRESH),
                    NativeResolution(hour, 9_000.0),
                    Derivation.Native,
                )
                val validTimes = times.map { Instant.parse("$it:00Z").toEpochMilli() }
                val temperature = (hourly["temperature_2m"] as List<*>).mapIndexed { i, v ->
                    Sample(ValidTime.At(validTimes[i]), value(v), QualityState.VALID, provenance)
                }
                // Open-Meteo hourly precipitation is the sum of the preceding hour.
                val precipitation = (hourly["precipitation"] as List<*>).mapIndexed { i, v ->
                    Sample(ValidTime.Interval(validTimes[i] - hour, validTimes[i]), value(v), QualityState.VALID, provenance)
                }
                ForecastSnapshotCandidate(
                    SnapshotKey("open-meteo", "ecmwf_ifs", issued, pointId),
                    ForecastPoint(
                        pointId,
                        GeoCoordinates((station["latitude"] as Number).toDouble(), (station["longitude"] as Number).toDouble()),
                        GeoCoordinates((point["latitude"] as Number).toDouble(), (point["longitude"] as Number).toDouble()),
                        (point["elevation"] as Number).toDouble(),
                        9_000.0,
                    ),
                    FeatureData(
                        WeatherFeature.HOURLY_FORECAST,
                        null,
                        listOf(
                            Series(Quantity.PRECIPITATION_AMOUNT, WeatherUnit.MILLIMETRES, TimeStatistic.ACCUMULATION, null, null, precipitation),
                            Series(Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.INSTANTANEOUS, VerticalReference.ABOVE_GROUND_2M, null, temperature),
                        ),
                    ),
                    accessDay,
                    "open-meteo-single-run-v1",
                    SourcePayloadReference(digest, bytes.size.toLong(), "datasets/m0_3_mexico_sample/forecasts/${file.name}"),
                )
            }
        }
    }

    private fun value(raw: Any?): SampleValue =
        if (raw == null) SampleValue.Missing(MissingReason.NOT_PROVIDED) else SampleValue.Present((raw as Number).toDouble())
}

/** A tiny JSON reader for the committed sample files (no new dependency): objects, arrays, strings, numbers, null. */
internal object Json {
    fun parse(text: String): Any? = Reader(text).run { skip(); val v = value(); skip(); check(i == s.length) { "Trailing JSON text" }; v }

    private class Reader(val s: String) {
        var i = 0

        fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }

        fun value(): Any? {
            skip()
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                'n' -> { i += 4; null }
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                else -> if (c == '-' || c.isDigit()) num() else error("Unexpected '$c' at $i")
            }
        }

        fun obj(): Map<String, Any?> {
            val out = linkedMapOf<String, Any?>()
            i++; skip()
            if (s[i] == '}') { i++; return out }
            while (true) {
                skip(); val key = str(); skip(); check(s[i++] == ':'); out[key] = value(); skip()
                when (s[i++]) { ',' -> continue; '}' -> return out; else -> error("Bad object at $i") }
            }
        }

        fun arr(): List<Any?> {
            val out = mutableListOf<Any?>()
            i++; skip()
            if (s[i] == ']') { i++; return out }
            while (true) {
                out += value(); skip()
                when (s[i++]) { ',' -> continue; ']' -> return out; else -> error("Bad array at $i") }
            }
        }

        fun str(): String {
            check(s[i++] == '"')
            val sb = StringBuilder()
            while (s[i] != '"') {
                if (s[i] == '\\') { i++; sb.append(if (s[i] == 'n') '\n' else s[i]) } else sb.append(s[i])
                i++
            }
            i++
            return sb.toString()
        }

        fun num(): Number {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDouble()
        }
    }
}
