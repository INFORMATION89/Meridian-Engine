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
import java.time.LocalDateTime
import java.time.ZoneOffset

/*
 * Loads the committed M0.3 sample, runs the baseline on the DEVELOPMENT period and writes report.md and
 * manifest.json. The held-out period is never read: the splits file marks it "downloaded": false and
 * this loader asks the selector for DEVELOPMENT only.
 */

internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal class LoadedSample(
    val datasetVersion: String,
    val stations: List<StationReference>,
    val splitsSha256: String,
    val manifest: SplitManifest,
    val cases: List<VerificationCase>,
    val observations: List<ObservationRecord>,
    val inputs: List<ReportInput>,
    val development: SplitPeriod,
)

internal object SampleLoader {
    private const val HOUR = 3_600_000L

    /** The three station observation files are local only; null when they are not on disk. */
    fun observationsPresent(root: File): Boolean = stationIds(root).all { observationFile(root, it).isFile }

    private fun manifestJson(root: File) = Json.parse(File(root, "manifest.json").readText()) as Map<*, *>

    private fun stationIds(root: File) = (manifestJson(root)["stations"] as List<*>).map { (it as Map<*, *>)["station_id"] as String }

    private fun observationFile(root: File, stationId: String): File {
        val entry = (manifestJson(root)["files"] as List<*>).map { it as Map<*, *> }
            .single { it["role"] == "observation" && it["station_id"] == stationId }
        return File(root, entry["path"] as String)
    }

    fun load(root: File): LoadedSample = runBlocking {
        val dataset = manifestJson(root)
        val datasetVersion = dataset["dataset_version"] as String
        val stationMaps = (dataset["stations"] as List<*>).map { it as Map<*, *> }
        val stations = stationMaps.map {
            StationReference(it["station_id"] as String, GeoCoordinates((it["latitude"] as Number).toDouble(), (it["longitude"] as Number).toDouble()), (it["elevation_m"] as Number).toDouble())
        }
        val inputs = mutableListOf<ReportInput>()

        val splitsBytes = File(root, "splits.json").readBytes()
        val splitsHash = sha256(splitsBytes)
        inputs += ReportInput("datasets/m0_3_mexico_sample/splits.json", "split_manifest", splitsHash, true)
        val manifest = parseSplits(String(splitsBytes, Charsets.UTF_8))
        require(manifest.datasetVersion == datasetVersion) { "splits.json and manifest.json name different dataset versions." }
        val development = manifest.periods.single { it.kind == PeriodKind.DEVELOPMENT }

        val accessDay = Instant.parse(dataset["access_date_utc"] as String + "T00:00:00Z").toEpochMilli()
        val archive = InMemoryForecastSnapshotArchive(FixtureClock(accessDay + HOUR).asWeatherClock())
        for (file in File(root, "forecasts").listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }) {
            val bytes = file.readBytes()
            inputs += ReportInput("datasets/m0_3_mexico_sample/forecasts/${file.name}", "issued_forecast", sha256(bytes), true)
            for (candidate in candidates(file.name, bytes, stationMaps, accessDay)) archive.ingest(candidate)
        }

        val reports = mutableListOf<IsdReport>()
        for (station in stations) {
            val file = observationFile(root, station.stationId)
            require(file.isFile) { "Missing ${file.path}. Retrieve the observations with `python3 datasets/m0_3_mexico_sample/fetch.py observations`." }
            val bytes = file.readBytes()
            inputs += ReportInput("datasets/m0_3_mexico_sample/" + file.relativeTo(root).path.replace('\\', '/'), "observation", sha256(bytes), false)
            reports += isdReports(station.stationId, String(bytes, Charsets.UTF_8))
        }
        val observations = IsdObservationQc(datasetVersion).process(reports)

        val matcher = ForecastObservationMatcher()
        val byStation = stations.associateBy { it.stationId }
        val cases = archive.keys().sortedWith(compareBy({ it.pointId }, { it.issuedAtEpochMillis })).flatMap { key ->
            val snapshot = archive.original(key)!!
            matcher.match(snapshot, byStation.getValue(key.pointId), observations).map { VerificationCase(key, key.pointId, it) }
        }
        LoadedSample(datasetVersion, stations, splitsHash, manifest, cases, observations, inputs.sortedBy { it.path }, development)
    }

    private fun millis(text: String) = Instant.parse(text).toEpochMilli()

    private fun parseSplits(text: String): SplitManifest {
        val root = Json.parse(text) as Map<*, *>
        val basis = root["embargo_basis"] as Map<*, *>
        val embargo = EmbargoBasis(
            (basis["max_lead_hours"] as Number).toLong() * HOUR,
            (basis["longest_accumulation_hours"] as Number).toLong() * HOUR,
            (basis["matching_tolerance_minutes"] as Number).toLong() * 60_000L,
        )
        val periods = (root["periods"] as List<*>).map { it as Map<*, *> }.map { p ->
            SplitPeriod(
                p["name"] as String, PeriodKind.valueOf(p["kind"] as String), millis(p["start_utc"] as String), millis(p["end_utc"] as String),
                (p["stations"] as List<*>).map { it as String }.toSet(), (p["products"] as List<*>).map { it as String }.toSet(),
            )
        }
        return SplitManifest(root["dataset_version"] as String, root["split_rule_version"] as String, embargo, periods)
    }

    private fun candidates(fileName: String, bytes: ByteArray, stations: List<Map<*, *>>, accessDay: Long): List<ForecastSnapshotCandidate> {
        val digest = sha256(bytes)
        val points = (Json.parse(String(bytes, Charsets.UTF_8)) as List<*>).map { it as Map<*, *> }
        return points.mapIndexed { index, point ->
            val hourly = point["hourly"] as Map<*, *>
            val times = (hourly["time"] as List<*>).map { it as String }
            val issued = Instant.parse(times.first() + ":00Z").toEpochMilli()
            val station = stations[index]
            val pointId = station["station_id"] as String
            val provenance = Provenance(
                DataNature.FORECAST, SourceIdentity("open-meteo", "ecmwf_ifs", null, null), issued,
                Retrieval(accessDay, Long.MAX_VALUE, DataFreshness.FRESH), NativeResolution(HOUR, 9_000.0), Derivation.Native,
            )
            val valid = times.map { Instant.parse("$it:00Z").toEpochMilli() }
            val temperature = (hourly["temperature_2m"] as List<*>).mapIndexed { i, v -> Sample(ValidTime.At(valid[i]), value(v), QualityState.VALID, provenance) }
            // Open-Meteo hourly precipitation is the sum of the preceding hour.
            val precipitation = (hourly["precipitation"] as List<*>).mapIndexed { i, v -> Sample(ValidTime.Interval(valid[i] - HOUR, valid[i]), value(v), QualityState.VALID, provenance) }
            ForecastSnapshotCandidate(
                SnapshotKey("open-meteo", "ecmwf_ifs", issued, pointId),
                ForecastPoint(
                    pointId,
                    GeoCoordinates((station["latitude"] as Number).toDouble(), (station["longitude"] as Number).toDouble()),
                    GeoCoordinates((point["latitude"] as Number).toDouble(), (point["longitude"] as Number).toDouble()),
                    (point["elevation"] as Number).toDouble(), 9_000.0,
                ),
                FeatureData(
                    WeatherFeature.HOURLY_FORECAST, null,
                    listOf(
                        Series(Quantity.PRECIPITATION_AMOUNT, WeatherUnit.MILLIMETRES, TimeStatistic.ACCUMULATION, null, null, precipitation),
                        Series(Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.INSTANTANEOUS, VerticalReference.ABOVE_GROUND_2M, null, temperature),
                    ),
                ),
                accessDay, "open-meteo-single-run-v1",
                SourcePayloadReference(digest, bytes.size.toLong(), "datasets/m0_3_mexico_sample/forecasts/$fileName"),
            )
        }
    }

    private fun value(raw: Any?): SampleValue =
        if (raw == null) SampleValue.Missing(MissingReason.NOT_PROVIDED) else SampleValue.Present((raw as Number).toDouble())

    /** NCEI global-hourly CSV: quoted fields, DATE without a zone (UTC). Only DATE, REPORT_TYPE, TMP and AA1 are read. */
    fun isdReports(stationId: String, csv: String): List<IsdReport> {
        val rows = parseCsv(csv)
        val header = rows.first()
        fun col(name: String) = header.indexOf(name).also { require(it >= 0) { "Missing CSV column $name" } }
        val date = col("DATE")
        val type = col("REPORT_TYPE")
        val tmp = col("TMP")
        val aa1 = col("AA1")
        return rows.drop(1).filter { it.size > maxOf(date, type, tmp, aa1) }.map {
            IsdReport(
                stationId, LocalDateTime.parse(it[date]).toInstant(ZoneOffset.UTC).toEpochMilli(), it[type].trim(),
                it[tmp].ifBlank { null }, it[aa1].ifBlank { null },
            )
        }
    }

    fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted && ch == '"' && i + 1 < text.length && text[i + 1] == '"' -> { field.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                !quoted && ch == ',' -> { row += field.toString(); field.setLength(0) }
                !quoted && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row += field.toString(); field.setLength(0)
                    if (row.any { it.isNotEmpty() }) rows += row
                    row = mutableListOf()
                }
                else -> field.append(ch)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row += field.toString(); rows += row }
        return rows
    }
}

internal fun runBaseline(root: File, commit: String, command: String): Pair<String, String> {
    val sample = SampleLoader.load(root)
    val selector = SplitSelector(sample.manifest, sample.splitsSha256)
    val selection = selector.select(PeriodKind.DEVELOPMENT, sample.cases)
    check(selector.finalEvaluations.isEmpty()) { "The held-out period must not be opened by the baseline." }
    val result = BaselineEvaluator().evaluate(selection, sample.observations)
    val context = ReportContext(
        sample.datasetVersion, sample.splitsSha256,
        Instant.ofEpochMilli(sample.development.startEpochMillis).toString(), Instant.ofEpochMilli(sample.development.endEpochMillis).toString(),
        sample.inputs, command, commit,
        mapOf("kotlin" to KotlinVersion.CURRENT.toString(), "java" to System.getProperty("java.version"), "java_vendor" to System.getProperty("java.vendor")),
    )
    return BaselineReport.markdown(result, context) to BaselineReport.manifestJson(result, context)
}

/** `--out <dir>` (required), `--commit <hash>` (default "unknown"), `--dataset <dir>` (default ../../datasets/m0_3_mexico_sample). */
public object BaselineEvaluationMain {
    @JvmStatic
    public fun main(args: Array<String>) {
        val options = args.toList().chunked(2).associate { it[0] to it.getOrElse(1) { "" } }
        val out = File(options["--out"] ?: error("--out <dir> is required"))
        val root = File(options["--dataset"] ?: "../../datasets/m0_3_mexico_sample")
        val command = "./gradlew :engine:baselineEvaluation -Pout=docs/reports/m0_3_baseline"
        val (report, manifest) = runBaseline(root, options["--commit"] ?: "unknown", command)
        out.mkdirs()
        File(out, "report.md").writeText(report)
        File(out, "manifest.json").writeText(manifest + "\n")
        println("Wrote ${File(out, "report.md").path} and ${File(out, "manifest.json").path}")
    }
}
