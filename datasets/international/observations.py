"""Screen providers independently of forecast values. Index by UTC interval end."""

import csv
import json
import sys
from math import isfinite
from collections import Counter, defaultdict
from datetime import UTC, datetime, timedelta
from pathlib import Path

from acquire import PLAN

HOUR = timedelta(hours=1)


def midnight(date):
    return datetime.fromisoformat(date).replace(tzinfo=UTC)


START, END, HOLDOUT = (midnight(PLAN[k]) for k in ("start", "end", "holdout"))


def add(rows, stamp, values):
    if START < stamp <= END:
        if stamp in rows or stamp.minute or stamp.second:
            raise ValueError(f"Duplicate or off-hour report at {stamp}")
        rows[stamp] = values


def tenths(value):
    return int(value) / 10 if value.strip() else None


def dutch(folder, sites, data):
    header = False
    for line in (folder / "NL.txt").read_text().splitlines():
        fields = line.split()
        if line.startswith("#"):
            if len(fields) >= 6 and fields[1] in PLAN["nl"]:
                key, lon, lat, height = fields[1:5]
                if key in sites:
                    raise ValueError("Duplicate KNMI metadata")
                sites[key] = dict(latitude=float(lat), longitude=float(lon), elevation=float(height),
                                  zone="Europe/Amsterdam", group=PLAN["nl"][key], country="NL",
                                  name=" ".join(fields[5:]))
            if line.startswith("# STN,"):
                header = "".join(fields) == "#STN,YYYYMMDD,HH,DD,FF,T,RH"
        elif line.strip():
            key, day, hour, direction, speed, temperature, rain = map(str.strip, line.split(","))
            if not header or key not in sites or not 1 <= int(hour) <= 24:
                raise ValueError("Unexpected KNMI station, schema or period")
            stamp = midnight(day) + int(hour) * HOUR
            mm, wind = tenths(rain), tenths(speed)
            angle = int(direction) if direction else None
            add(data[key], stamp, dict(
                rain=mm if mm is not None and mm >= 0 else None, trace=rain == "-1",
                temp=tenths(temperature), wind=wind if wind is not None and wind >= 0 else None,
                direction=angle if angle and 0 < angle <= 360 else None))


def uscrn(folder, sites, data):
    with (folder / "stations.tsv").open() as stream:
        for meta in csv.DictReader(stream, delimiter="\t"):
            key = meta["WBAN"]
            if key not in PLAN["us"]:
                continue
            if (key in sites or meta["STATUS"] != "Commissioned" or meta["CLOSING"]
                    or meta["NETWORK"] != "USCRN" or meta["OPERATION"] != "Operational"):
                raise ValueError(f"Check station history for {key}")
            coords = set()
            with (folder / f"{key}.txt").open() as records:
                for line in records:
                    fields = line.split()
                    stamp = datetime.strptime(fields[1] + fields[2], "%Y%m%d%H%M").replace(tzinfo=UTC)
                    if not START < stamp <= END:
                        continue
                    if fields[0] != key or len(fields) != 38:
                        raise ValueError(f"Unexpected WBAN or hourly02 schema in {key}")
                    coords.add((float(fields[7]), float(fields[6])))
                    temp, rain = float(fields[8]), float(fields[12])
                    if not isfinite(temp) or not isfinite(rain):
                        raise ValueError(f"Non-finite USCRN value at {stamp}")
                    add(data[key], stamp, dict(temp=None if temp == -9999 else temp,
                                              rain=rain if rain >= 0 else None))
            (lat, lon), = coords  # reject moves within the sample
            # Listing and file have two decimal places. Allow one unit of rounding.
            if any(round(abs(v - float(meta[k])), 6) > 0.01
                   for v, k in ((lat, "LATITUDE"), (lon, "LONGITUDE"))):
                raise ValueError(f"Coordinate mismatch for {key}")
            group, zone = PLAN["us"][key]
            sites[key] = dict(latitude=lat, longitude=lon, elevation=round(float(meta["ELEVATION"]) * 0.3048, 2),
                              zone=zone, group=group, country="US",
                              name=" ".join(meta[k] for k in ("STATE", "LOCATION", "VECTOR")))


def screen(folder):
    sites, data = {}, defaultdict(dict)
    dutch(folder, sites, data)
    uscrn(folder, sites, data)
    if set(sites) != set(PLAN["us"]) | set(PLAN["nl"]):
        raise ValueError("Incomplete metadata")
    coverage = {}
    for key in sorted(sites):
        counts = Counter(k for row in data[key].values() for k, v in row.items()
                         if v is not None and (k != "trace" or v))
        minimum = (END - START) // HOUR * PLAN["minimum_coverage"]
        sites[key]["wind"] = counts["wind"] >= minimum
        admitted = min(counts["rain"], counts["temp"]) >= minimum
        coverage[key] = dict(counts, rows=len(data[key]), admitted=admitted)
        if not admitted:
            del sites[key]
    return dict(sorted(sites.items())), data, coverage


if __name__ == "__main__":
    folder = Path(sys.argv[1])
    sites, _, counts = screen(folder)
    for name, result in (("stations", sites), ("coverage", counts)):
        (folder / f"{name}.json").write_text(json.dumps(result, indent=2) + "\n")
    print(len(sites), "admitted", [k for k, c in counts.items() if not c["admitted"]])
