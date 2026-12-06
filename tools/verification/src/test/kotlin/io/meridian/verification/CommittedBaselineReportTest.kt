@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The committed baseline report is current: its committed inputs match their hashes and, where the local observations exist, a rerun reproduces it byte for byte. */
class CommittedBaselineReportTest {
    private val sample = File("../../datasets/m0_3_mexico_sample")
    private val reportDir = File("../../docs/reports/m0_3_baseline")

    @Test
    fun committedInputHashesMatchTheManifest() {
        val manifest = Json.parse(File(reportDir, "manifest.json").readText()) as Map<*, *>
        assertEquals(0, (manifest["final_evaluations_opened"] as Number).toInt())
        val inputs = (manifest["inputs"] as List<*>).map { it as Map<*, *> }
        assertTrue(inputs.isNotEmpty())
        for (input in inputs.filter { it["committed"] == true }) {
            val file = File("../..", input["path"] as String)
            assertEquals(input["sha256"], sha256(file.readBytes()), "Hash of ${input["path"]}")
        }
    }

    @Test
    fun theReportReproducesWhenTheLocalObservationsExist() {
        if (!SampleLoader.observationsPresent(sample)) return // CI has no observations (never committed)
        val manifest = Json.parse(File(reportDir, "manifest.json").readText()) as Map<*, *>
        val (report, json) = runBaseline(sample, manifest["code_commit"] as String, manifest["command"] as String)
        assertEquals(File(reportDir, "report.md").readText(), report)
        assertEquals(File(reportDir, "manifest.json").readText().trimEnd(), json.trimEnd())
    }
}
