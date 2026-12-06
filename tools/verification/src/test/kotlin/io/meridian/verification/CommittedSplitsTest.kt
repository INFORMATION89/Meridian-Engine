@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Test 17: the committed splits.json parses, matches the hash recorded in continue.md and holds every committed run in DEVELOPMENT. */
class CommittedSplitsTest {
    private val sample = File("../../datasets/m0_3_mexico_sample")

    private fun millis(text: String) = Instant.parse(text).toEpochMilli()

    @Test
    fun theCommittedSplitsAreFrozenAndKeepEveryCommittedRunInDevelopment() {
        val bytes = File(sample, "splits.json").readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val continueText = File("../../continue.md").readText()
        assertTrue(continueText.contains("splits.json SHA-256: `$hash`"), "continue.md must record the frozen hash $hash")

        val root = Json.parse(String(bytes, Charsets.UTF_8)) as Map<*, *>
        val basis = root["embargo_basis"] as Map<*, *>
        val embargo = EmbargoBasis(
            (basis["max_lead_hours"] as Number).toLong() * 3_600_000L,
            (basis["longest_accumulation_hours"] as Number).toLong() * 3_600_000L,
            (basis["matching_tolerance_minutes"] as Number).toLong() * 60_000L,
        )
        assertEquals(((basis["required_embargo_hours"] as Number).toDouble() * 3_600_000).toLong(), embargo.requiredMillis)
        assertTrue(embargo.matchingToleranceMillis >= MatchingRules().temperatureTimeToleranceMillis)
        assertTrue(embargo.matchingToleranceMillis >= MatchingRules().precipitationWindowEndToleranceMillis)

        val periods = (root["periods"] as List<*>).map { it as Map<*, *> }.map { p ->
            SplitPeriod(
                p["name"] as String, PeriodKind.valueOf(p["kind"] as String),
                millis(p["start_utc"] as String), millis(p["end_utc"] as String),
                (p["stations"] as List<*>).map { it as String }.toSet(), (p["products"] as List<*>).map { it as String }.toSet(),
            )
        }
        val manifest = SplitManifest(root["dataset_version"] as String, root["split_rule_version"] as String, embargo, periods)
        assertEquals(SPLIT_RULE_VERSION, manifest.ruleVersion)

        val dataset = Json.parse(File(sample, "manifest.json").readText()) as Map<*, *>
        assertEquals(dataset["dataset_version"], manifest.datasetVersion)
        val window = dataset["evaluation_window"] as Map<*, *>
        val runs = (window["forecast_runs_utc"] as List<*>).map { millis(it as String) }
        assertEquals(7, runs.size)
        val stations = (dataset["stations"] as List<*>).map { (it as Map<*, *>)["station_id"] as String }
        for (run in runs) for (station in stations) {
            val assignment = manifest.assign(run, station, "ecmwf_ifs")
            assertTrue(assignment is SplitAssignment.Assigned && assignment.period.kind == PeriodKind.DEVELOPMENT, "Run $run $station is not in DEVELOPMENT")
        }
        // The held-out period starts after the embargo and is not downloaded.
        val held = manifest.periods.single { it.kind == PeriodKind.HELD_OUT }
        assertTrue(runs.all { it < held.startEpochMillis - embargo.requiredMillis })
    }
}
