"""Inventory GHCNh station-year PSV files. No row is admitted as forecast truth."""

import argparse
import csv
import hashlib
import json
import math
from collections import Counter
from datetime import datetime, timedelta, timezone
from pathlib import Path

HOUR = timedelta(hours=1)
# Replicate the descriptive highland diagnostic in PR 104, never a QC cut.
HIGH_PRESSURE_HPA = 990


def utc(value):
    # GHCNh DATE is UTC even when the offset is omitted.
    stamp = datetime.fromisoformat(value)
    if stamp.tzinfo is None:
        return stamp.replace(tzinfo=timezone.utc)
    return stamp.astimezone(timezone.utc)


def classify(row):
    """Describe the nominal field only. Blank QC does not certify a measurement."""
    code = row["precipitation_Measurement_Code"]
    if row["precipitation_Quality_Code"]:
        return "qc_flagged"
    if code == "T":
        return "trace"
    if code:
        return "measurement_flagged"
    raw = row["precipitation"]
    if not raw:
        return "missing"
    try:
        amount = float(raw)
    except ValueError:
        return "invalid"
    if not math.isfinite(amount) or amount < 0:
        return "invalid"
    return "zero" if amount == 0 else "positive"


def inventory(rows, station, start, end):
    if start >= end or any(t != t.replace(minute=0, second=0, microsecond=0) for t in (start, end)):
        raise ValueError("Expected an increasing window on whole UTC hours")
    sites, seen, pressure = set(), set(), {}
    counts, periods, sources = Counter(), Counter(), Counter()
    on_hour = 0
    positive_high = 0
    monthly = Counter()
    for row in rows:
        if None in row or None in row.values():
            raise ValueError("Malformed PSV row")
        time = utc(row["DATE"])
        if not start <= time < end:
            continue
        if row["STATION"] != station or time in seen:
            raise ValueError(f"Station mismatch or duplicate at {time}")
        seen.add(time)
        sites.add(tuple(row[key] for key in ("LATITUDE", "LONGITUDE", "ELEVATION")))
        if len(sites) > 1 or "" in next(iter(sites)):
            raise ValueError("Missing or changing site metadata")
        category = classify(row)
        counts[category] += 1
        if category in ("positive", "zero"):
            sources["/".join(row["precipitation_" + key] for key in
                             ("Source_Code", "Report_Type", "Source_Station_ID"))] += 1
            if (time - start) % HOUR == timedelta(0):
                on_hour += 1
                monthly[time.strftime("%Y-%m")] += 1
        for key, value in row.items():
            if key.startswith("precipitation_") and key.endswith(("_hour", "_minute")) and value:
                periods[key] += 1
        if row["station_level_pressure"]:
            p = float(row["station_level_pressure"])
            if not math.isfinite(p) or p <= 0:
                raise ValueError("Invalid station pressure")
            pressure[time] = p
            if category == "positive" and p >= HIGH_PRESSURE_HPA:
                positive_high += 1

    jumps = [abs(p - pressure[t - HOUR]) for t, p in pressure.items() if t - HOUR in pressure]
    return dict(station=station, site=sorted(sites), rows=len(seen), expected_hours=(end - start) // HOUR,
                monthly_on_hour=monthly, positive_at_or_above_990_hpa=positive_high,
                nominal=counts, numeric_on_hour=on_hour, sources=sources, other_periods=periods,
                pressure_n=len(pressure), min_hpa=min(pressure.values(), default=None),
                max_hpa=max(pressure.values(), default=None), adjacent_pairs=len(jumps),
                max_hour_change_hpa=round(max(jumps), 1) if jumps else None)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("start", type=utc)
    parser.add_argument("end", type=utc, help="exclusive")
    parser.add_argument("files", type=Path, nargs="+")
    args = parser.parse_args()
    for path in args.files:
        prefix, station, year = path.stem.split("_")
        if prefix != "GHCNh" or year != str(args.start.year) or (args.end - HOUR).year != args.start.year:
            parser.error("Expected GHCNh_STATION_YEAR.psv for the requested year")
        with path.open(encoding="utf-8", newline="") as stream:
            result = inventory(csv.DictReader(stream, delimiter="|"), station, args.start, args.end)
        result.update(sha256=hashlib.sha256(path.read_bytes()).hexdigest(),
                      start=args.start.isoformat(), end=args.end.isoformat())
        print(json.dumps(result, sort_keys=True))
