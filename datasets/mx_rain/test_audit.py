import unittest

from audit import inventory, utc


def row(time="2026-06-01T00:00", amount="0", **fields):
    return dict(STATION="A", DATE=time, LATITUDE="1", LONGITUDE="2", ELEVATION="3",
                precipitation=amount, precipitation_Quality_Code="", precipitation_Measurement_Code="",
                precipitation_Source_Code="412", precipitation_Report_Type="FM94_1",
                precipitation_Source_Station_ID="WMO-A", station_level_pressure="") | fields


def probe(*rows):
    return inventory(rows, "A", utc("2026-06-01"), utc("2026-06-02"))


class AuditTest(unittest.TestCase):
    def test_categories(self):
        for sample, label in [
            (row(), "zero"), (row(amount="0.2"), "positive"),
            (row(amount="", precipitation_24_hour="9"), "missing"),
            (row(precipitation_Measurement_Code="T"), "trace"),
            (row(precipitation_Measurement_Code="A"), "measurement_flagged"),
            (row(precipitation_Quality_Code="X"), "qc_flagged"),
            (row(amount="-1"), "invalid"), (row(amount="nan"), "invalid"),
            (row(amount="bad"), "invalid"),
        ]:
            with self.subTest(label=label):
                result = probe(sample)
                self.assertEqual(result["nominal"], {label: 1})
                self.assertEqual(result["numeric_on_hour"], int(label in ("positive", "zero")))
        self.assertEqual(probe(row(precipitation_3_hour="0"))["other_periods"], {"precipitation_3_hour": 1})

    def test_utc_end_exclusive_and_intermediate_report(self):
        result = probe(row("2026-05-31T18:00-06:00"), row("2026-06-01T00:15"),
                       row("2026-06-01T18:00-06:00"))
        self.assertEqual((result["rows"], result["numeric_on_hour"]), (2, 1))

    def test_identity_and_duplicates(self):
        for other in (row(STATION="B"), row(), row("2026-06-01T01:00", ELEVATION="4")):
            with self.assertRaises(ValueError):
                probe(row(), other)

    def test_high_pressure_is_a_count_not_an_exclusion(self):
        result = probe(row(amount="1", station_level_pressure="990"))
        self.assertEqual(result["positive_at_or_above_990_hpa"], 1)
        self.assertEqual(result["monthly_on_hour"], {"2026-06": 1})

    def test_empty(self):
        result = probe()
        self.assertEqual(result["expected_hours"], 24)
        self.assertFalse(result["nominal"])
        self.assertIsNone(result["max_hour_change_hpa"])

    def test_change_excludes_gaps(self):
        result = probe(row(station_level_pressure="800"),
                       row("2026-06-01T01:00", station_level_pressure="799.8"),
                       row("2026-06-01T03:00", station_level_pressure="1000"))
        self.assertEqual(result["max_hour_change_hpa"], 0.2)
        self.assertEqual(result["adjacent_pairs"], 1)
