"""Explicit online acquisition. Only write public research files outside the checkout."""

import argparse
import csv
import hashlib
import json
import subprocess
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import urlencode

HERE = Path(__file__).resolve().parent
PLAN = json.loads((HERE / "design.json").read_text())
NOAA = "https://www.ncei.noaa.gov/pub/data/uscrn/products/"
KNMI = "https://www.daggegevens.knmi.nl/klimatologie/uurgegevens"
RUNS = "https://single-runs-api.open-meteo.com/v1/forecast"


def get(folder, name, url):
    path = folder / name
    record = folder / "sources.json"
    sources = json.loads(record.read_text()) if record.exists() else {}
    if path.exists() and name not in sources:
        raise ValueError(f"Untracked file {name}. Use a clean folder.")
    if not path.exists():
        time.sleep(2)
        part = path.with_suffix(".part")
        subprocess.run(["curl", "-fsS", "--max-time", "90", "--max-filesize", "6000000",
                        url, "-o", str(part)], check=True)
        if name.endswith(".json"):
            if not isinstance(json.loads(part.read_bytes()), list):
                raise ValueError(f"Unexpected batch response: {name}")
        part.replace(path)
    entry = dict(url=url, sha256=hashlib.sha256(path.read_bytes()).hexdigest(),
                 retrieved=datetime.fromtimestamp(path.stat().st_mtime, timezone.utc).isoformat())
    if name in sources and sources[name] != entry:
        raise ValueError(f"Changed data or request for {name}. Use a clean folder.")
    sources[name] = entry
    record.write_text(json.dumps(sources, indent=2, sort_keys=True) + "\n")


def observation_urls(folder):
    start, end = (datetime.fromisoformat(PLAN[key]) for key in ("start", "end"))
    yield "stations.tsv", NOAA + "stations.tsv"
    yield "NL.txt", KNMI + "?" + urlencode(dict(
        stns=":".join(PLAN["nl"]), vars="DD:FF:T:RH", start=start.strftime("%Y%m%d01"),
        end=(end - timedelta(days=1)).strftime("%Y%m%d24")), safe=":")
    with (folder / "stations.tsv").open() as stream:
        for row in csv.DictReader(stream, delimiter="\t"):
            key = row["WBAN"]
            if key in PLAN["us"]:
                site = "_".join(row[k] for k in ("STATE", "LOCATION", "VECTOR")).replace(" ", "_")
                year = start.year
                yield key + ".txt", NOAA + f"hourly02/{year}/CRNH0203-{year}-{site}.txt"


def observations(folder):
    for name, url in observation_urls(folder):
        get(folder, name, url)


def requests(sites):
    coords = {k: ",".join(str(s[k]) for s in sites.values()) for k in ("latitude", "longitude", "elevation")}
    run = datetime.fromisoformat(PLAN["start"])
    end = datetime.fromisoformat(PLAN["end"])
    while run + timedelta(hours=PLAN["lead_hours"][1]) <= end:
        query = dict(**coords, run=run.strftime("%Y-%m-%dT00:00"), models="gfs_global,ecmwf_ifs",
                     forecast_days=PLAN["lead_hours"][1] // 24 + 1, timeformat="unixtime",
                     wind_speed_unit="ms", hourly="temperature_2m,precipitation,precipitation_probability,"
                     "wind_speed_10m,wind_direction_10m,is_day")
        yield f"{run.date()}.json", RUNS + "?" + urlencode(query, safe=",:")
        run += timedelta(days=PLAN["stride_days"])


def forecasts(folder):
    sites = json.loads((folder / "stations.json").read_text())
    for name, url in requests(sites):
        get(folder, name, url)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("stage", choices=["observations", "forecasts"])
    parser.add_argument("folder", type=Path)
    args = parser.parse_args()
    if args.folder.resolve().is_relative_to(HERE.parents[1]):
        parser.error("Keep downloads outside Git")
    args.folder.mkdir(exist_ok=True)
    (observations if args.stage == "observations" else forecasts)(args.folder)
