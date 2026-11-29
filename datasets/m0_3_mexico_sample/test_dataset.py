"""Offline tests for the M0.3 sample dataset. No network access."""
import csv
import json
import tempfile
import unittest
from unittest import mock
from pathlib import Path

import fetch

ROOT = Path(__file__).resolve().parent
MANIFEST = json.loads((ROOT / "manifest.json").read_text(encoding="utf-8"))


class DatasetIntegrityTest(unittest.TestCase):
    def test_committed_files_match_the_manifest_and_nothing_else_is_present(self):
        # Fails if any committed file is changed, removed or added without updating the manifest.
        self.assertEqual([], fetch.verify())

    def test_a_changed_file_is_detected(self):
        entry = next(f for f in MANIFEST["files"] if f["role"] == "issued_forecast")
        original = (ROOT / entry["path"]).read_bytes()
        self.assertEqual(entry["sha256"], fetch.sha256(original))
        self.assertNotEqual(entry["sha256"], fetch.sha256(original + b" "))

    def test_observations_step_fetches_only_uncommitted_files_and_never_rewrites_the_manifest(self):
        # Offline: `get` is replaced, and the step runs against a temporary dataset folder.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            entry = {"path": "local/observations/obs.csv", "role": "observation", "committed": False,
                     "sha256": fetch.sha256(b"obs"), "request_url": "https://example.invalid/obs"}
            manifest = json.dumps({"files": [entry]}).encode("utf-8")
            (root / "manifest.json").write_bytes(manifest)
            with mock.patch.multiple(fetch, ROOT=root, LOCAL=root / "local" / "observations",
                                     MANIFEST=root / "manifest.json"), \
                    mock.patch.object(fetch, "get", return_value=b"obs") as get, \
                    mock.patch.object(fetch.time, "sleep"):
                self.assertEqual([], fetch.fetch_observations())
                get.assert_called_once_with("https://example.invalid/obs")
                get.return_value = b"revised"
                self.assertEqual(1, len(fetch.fetch_observations()))
            self.assertEqual(manifest, (root / "manifest.json").read_bytes())

    def test_real_observations_are_never_committed(self):
        for entry in MANIFEST["files"]:
            if entry["role"] == "observation":
                self.assertFalse(entry["committed"], entry["path"])
                self.assertTrue(entry["path"].startswith("local/"), entry["path"])
        committed = {f["path"] for f in MANIFEST["files"] if f["committed"]}
        self.assertFalse([p for p in committed if "ncei" in p.lower() or p.startswith("local/")])

    def test_manifest_records_versions_licences_and_credit(self):
        self.assertEqual("0.1.0", MANIFEST["dataset_version"])
        self.assertEqual(1, MANIFEST["schema_version"])
        self.assertEqual("CC BY 4.0", MANIFEST["forecast_source"]["licence"])
        self.assertEqual("Weather data by Open-Meteo.com", MANIFEST["forecast_source"]["credit"])
        self.assertIn("NOAA National Centers for Environmental Information", MANIFEST["observation_source"]["citation"])
        readme = (ROOT / "README.md").read_text(encoding="utf-8")
        self.assertIn("Weather data by Open-Meteo.com", readme)
        self.assertIn("NOAA National Centers for Environmental Information", readme)
        self.assertTrue(MANIFEST["access_date_utc"])


class ForecastSnapshotTest(unittest.TestCase):
    def test_every_run_is_an_issued_forecast_with_its_own_run_time(self):
        runs = [f for f in MANIFEST["files"] if f["role"] == "issued_forecast"]
        self.assertEqual(len(MANIFEST["evaluation_window"]["forecast_runs_utc"]), len(runs))
        for entry in runs:
            points = json.loads((ROOT / entry["path"]).read_text(encoding="utf-8"))
            self.assertEqual(len(MANIFEST["stations"]), len(points))
            run_hour = entry["run_utc"].replace("Z", "")[:16]
            for point in points:
                hourly = point["hourly"]
                # The first step of a single run is the run's own initialisation time.
                self.assertEqual(run_hour, hourly["time"][0])
                self.assertEqual(entry["hourly_steps"], len(hourly["time"]))
                for variable in entry["variables"]:
                    self.assertEqual(len(hourly["time"]), len(hourly[variable]))
                self.assertEqual("°C", point["hourly_units"]["temperature_2m"])
                self.assertEqual("mm", point["hourly_units"]["precipitation"])

    def test_the_window_includes_precipitation(self):
        wet = 0
        for entry in (f for f in MANIFEST["files"] if f["role"] == "issued_forecast"):
            for point in json.loads((ROOT / entry["path"]).read_text(encoding="utf-8")):
                wet += sum(1 for v in point["hourly"]["precipitation"] if v is not None and v > 0)
        self.assertGreater(wet, 0)


class SyntheticObservationTest(unittest.TestCase):
    def test_synthetic_fixture_is_marked_and_contains_the_qc_cases(self):
        entry = next(f for f in MANIFEST["files"] if f["role"] == "synthetic_test_fixture")
        self.assertTrue(entry["synthetic"])
        text = (ROOT / entry["path"]).read_text(encoding="utf-8")
        self.assertTrue(text.startswith("# SYNTHETIC"))
        rows = list(csv.DictReader(line for line in text.splitlines() if not line.startswith("#")))
        self.assertEqual(entry["rows"], len(rows))
        self.assertTrue(all(r["station_id"] == "SYNTHETIC-1" for r in rows))
        self.assertEqual({"VALID", "MISSING", "SUSPECT"}, {r["quality_flag"] for r in rows})
        self.assertEqual(fetch.synthetic_bytes(), (ROOT / entry["path"]).read_bytes())


if __name__ == "__main__":
    unittest.main()
