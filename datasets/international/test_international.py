"""Offline, synthetic input only. Run with unittest discovery from the project root."""

import io
import math
import tempfile
import unittest
from collections import defaultdict
from datetime import timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

from evaluate import angular, complete_day, daily, matched, partition, timing
from metrics import occurrence, paired, summarize
from observations import HOLDOUT, HOUR, START, add, dutch, midnight, uscrn
from regression import changes, snapshot
from replay import check_location, template


class StationTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.folder = Path(directory.name)

    def read_knmi(self, body):
        (self.folder / "NL.txt").write_text(
            "# 260 5.18 52.10 1.9 Synthetic\n# STN,YYYYMMDD,HH,DD,FF,T,RH\n" + body)
        data = defaultdict(dict)
        dutch(self.folder, {}, data)
        return data["260"]

    def test_trace_zero_missing_and_midnight(self):
        result = self.read_knmi("260,20260601,22,990,10,150,-1\n260,20260601,23,180,0,155,0\n"
                                "260,20260601,24,180,20,160,\n")
        self.assertTrue(result[START+22*HOUR]["trace"])
        self.assertIsNone(result[START+22*HOUR]["rain"])
        self.assertIsNone(result[START+22*HOUR]["direction"])
        self.assertEqual(result[START+23*HOUR]["rain"], 0)
        self.assertIsNone(result[START+24*HOUR]["rain"])
        self.assertEqual(result[START+24*HOUR]["wind"], 2)

    def test_station_and_period(self):
        for row in ("235,20260601,12,0,10,10,0", "260,20260601,25,0,10,10,0"):
            with self.assertRaises(ValueError):
                self.read_knmi(row)

    def test_duplicate_off_hour_and_window(self):
        rows = {}
        add(rows, START, {})
        self.assertFalse(rows)
        add(rows, START+HOUR, {})
        for stamp in (START+HOUR, START+timedelta(minutes=30)):
            with self.assertRaises(ValueError):
                add(rows, stamp, {})

    def test_uscrn_screened_fields_and_location(self):
        (self.folder / "stations.tsv").write_text(
            "WBAN\tSTATUS\tCLOSING\tNETWORK\tOPERATION\tLATITUDE\tLONGITUDE\tELEVATION\tSTATE\tLOCATION\tVECTOR\n"
            "53131\tCommissioned\t\tUSCRN\tOperational\t32.23\t-111.16\t100\tAZ\tTest\t1 W\n")
        path = self.folder / "53131.txt"
        line = "53131 20260601 0100 20260531 1800 2 -111.17 32.24 -9999 1 1 1 -9999" + " 0"*25
        path.write_text(line)
        sites, data = {}, defaultdict(dict)
        uscrn(self.folder, sites, data)
        self.assertEqual(data["53131"][START+HOUR], {"rain": None, "temp": None})
        self.assertEqual(sites["53131"]["elevation"], 30.48)
        for invalid in ("32.25", "50"):
            path.write_text(line.replace("32.24", invalid))
            with self.assertRaises(ValueError):
                uscrn(self.folder, {}, defaultdict(dict))


class AlignmentTests(unittest.TestCase):
    def test_grid_height_and_batch_order(self):
        site = dict(latitude=52, longitude=5, elevation=10)
        self.assertEqual(check_location(site, 0, site), 0)
        for bad in (dict(elevation=20), dict(location_id=1), dict(longitude=6)):
            with self.assertRaises(ValueError):
                check_location(site | bad, 0, site)

    def test_run_and_local_template(self):
        hours = [int((START+i*HOUR).timestamp()) for i in range(120)]
        response = dict(utc_offset_seconds=0, hourly_units={"time": "unixtime"}, hourly={"time": hours})
        result = template(response, START, "America/Denver")
        self.assertEqual(result["daily"]["time"][0], int((START-24*HOUR).timestamp()))
        with self.assertRaises(ValueError):
            template(response, START+HOUR, "UTC")
        hours[40] += 1
        with self.assertRaises(ValueError):
            template(response, START, "UTC")

    def test_dst_short_and_long_day(self):
        zone = ZoneInfo("Europe/Amsterdam")
        for date, n in (("2026-03-29", 23), ("2026-10-25", 25), ("2026-07-01", 24)):
            start = midnight(date).replace(tzinfo=zone).astimezone(START.tzinfo)
            self.assertEqual(complete_day([start+i*HOUR for i in range(n)], zone), n == 24)

    def test_holdout(self):
        self.assertEqual(partition(HOLDOUT-5*24*HOUR), "development")
        self.assertEqual(partition(HOLDOUT-24*HOUR), "boundary")
        self.assertEqual(partition(HOLDOUT), "test")

    def test_no_partial_model_or_direction(self):
        h = dict(temperatureC=12, precipitationMm=0, windKmh=18, windDirectionDegrees=350)
        obs = dict(temp=10, wind=4, rain=1, direction=10)
        self.assertEqual(matched([h, h], obs, True), {})
        row = matched([h, h | dict(precipitationMm=None, windDirectionDegrees=None), h], obs, True)
        self.assertEqual(set(row), {"temp"})
        self.assertEqual(matched([h]*3, obs, True)["wind"][1]["scalar"], 5)
        self.assertEqual(angular(350, 10), 20)

    def test_peak_timing(self):
        rows = [{"wind": (5, dict(GFS=a, IFS=b, blend=2, scalar=3))} for a, b in [(5, 1), (1, 5)]*12]
        _, _, v = next(daily(rows, {"maxWindKmh": 7.2}))
        self.assertEqual((v["mean_peaks"], v["scalar"], v["blend"]), (5, 3, 2))
        rows[0] = {}
        self.assertFalse(list(daily(rows, {})))

    def test_first_spell_and_missing(self):
        rows = [{"rain": (int(1 <= i <= 3), dict(GFS=int(i == 4), IFS=int(i == 5), blend=int(i == 6)))}
                for i in range(24)]
        totals, first, length = timing(rows)
        self.assertEqual((totals[1], first[1], length[1], first[2]["blend"]), (3, 1, 3, 6))
        rows[12] = {}
        self.assertFalse(list(timing(rows)))


class ScoreTests(unittest.TestCase):
    def test_table(self):
        result = occurrence([(0.2, 0.2), (1, 0), (0, 1), (0, 0)])
        self.assertEqual([result[k] for k in ("pod", "far", "csi", "frequency_bias")], [0.5, 0.5, 1/3, 1])
        self.assertIsNone(occurrence([(0, 0)])["csi"])
        self.assertIsNone(occurrence([])["far"])
        self.assertEqual(summarize([]), {"n": 0})

    def test_continuous(self):
        result = summarize([(0, "a", 0, {"blend": 1}, 1), (0, "b", 2, {"blend": 0}, 1)])["blend"]
        self.assertEqual((result["mae"], result["rmse"], result["bias"]), (1.5, math.sqrt(2.5), -0.5))

    def test_paired_resampling(self):
        cases = [(i, "a", 1, dict(GFS=0, blend=1), 1) for i in range(8)]
        self.assertEqual(paired(cases, range(8), "blend", "GFS")["interval"], [-1, -1])
        self.assertEqual(paired(cases, range(8), "blend", "GFS", csi=True)["interval"], [1, 1])
        self.assertIsNone(paired([], range(8), "blend", "GFS"))

    def test_regression(self):
        row = dict(n=1, cases="a", blend=dict(mae=1, bias=0))
        result = dict(dataset_sha256="same", scores={"temp/all": row})
        out = io.StringIO()
        snapshot(result, out)

        def compare():
            return list(changes(result, io.StringIO(out.getvalue())))

        self.assertEqual(compare(), [])
        row["blend"]["mae"] = 2
        self.assertEqual(compare()[0]["delta"], 1)
        row["cases"] = "b"
        self.assertEqual(compare()[0]["status"], "coverage changed")
        result["dataset_sha256"] = "other"
        with self.assertRaises(ValueError):
            compare()
