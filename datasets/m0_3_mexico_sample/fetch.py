#!/usr/bin/env python3
"""M0.3 sample dataset: retrieval, manifest and offline verification.

Standard library only. This is NOT a general downloader: it retrieves exactly the sample
described in README.md and pins it in manifest.json.

  python3 fetch.py build     # network: fetch the sample, write fixtures and manifest.json
  python3 fetch.py observations
                             # network: fetch only the uncommitted NCEI files into local/ and check
                             # them against the pinned hashes; never rewrites committed files
  python3 fetch.py verify    # offline: check committed files against manifest.json
  python3 fetch.py verify --require-observations
                             # offline: also check the locally retrieved NCEI files (local/)

Automated tests and CI only ever run `verify` and never use the network.
"""
import argparse
import csv
import hashlib
import io
import json
import sys
import time
import urllib.parse
import urllib.request
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parent
MANIFEST = ROOT / "manifest.json"
LOCAL = ROOT / "local" / "observations"
DATASET = "m0_3_mexico_sample"
DATASET_VERSION = "0.1.0"
SCHEMA_VERSION = 1

FORECAST_URL = "https://single-runs-api.open-meteo.com/v1/forecast"
OBSERVATION_URL = "https://www.ncei.noaa.gov/access/services/data/v1"
MODEL = "ecmwf_ifs"
HOURLY = ["temperature_2m", "precipitation"]
FORECAST_DAYS = 3
RUNS = [f"2025-07-{day:02d}T00:00" for day in range(14, 21)]  # 00Z runs, 14 to 20 July 2025
OBSERVATION_START = "2025-07-14T00:00:00"
OBSERVATION_END = "2025-07-23T23:59:59"

# (usaf, wban, latitude, longitude, elevation in metres) from NCEI isd-history.txt
STATIONS = [
    ("766793", "99999", 19.436, -99.072, 2229.9),
    ("766133", "99999", 20.522, -103.311, 1528.9),
    ("766913", "99999", 19.146, -96.187, 27.4),
]

HEADERS = {"User-Agent": "meridian-engine-dataset-step/0.1"}
ALLOWED_TOP_LEVEL = {"README.md", "splits.json", "manifest.json", "fetch.py", "test_dataset.py", "forecasts",
                     "synthetic_observations", "local", "__pycache__"}


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def get(url: str) -> bytes:
    last = None
    for attempt in range(3):
        try:
            request = urllib.request.Request(url, headers=HEADERS)
            with urllib.request.urlopen(request, timeout=120) as response:
                return response.read()
        except Exception as failure:  # retried, then re-raised
            last = failure
            time.sleep(2 * (attempt + 1))
    raise RuntimeError(f"Could not retrieve {url}: {last}")


def forecast_request_url(run: str) -> str:
    query = [
        ("latitude", ",".join(str(s[2]) for s in STATIONS)),
        ("longitude", ",".join(str(s[3]) for s in STATIONS)),
        ("hourly", ",".join(HOURLY)),
        ("models", MODEL),
        ("run", run),
        ("forecast_days", str(FORECAST_DAYS)),
        ("timezone", "UTC"),
    ]
    return FORECAST_URL + "?" + urllib.parse.urlencode(query, safe=",:")


def observation_request_url(usaf: str, wban: str) -> str:
    query = [
        ("dataset", "global-hourly"),
        ("stations", usaf + wban),
        ("startDate", OBSERVATION_START),
        ("endDate", OBSERVATION_END),
        ("format", "csv"),
        ("includeStationName", "true"),
        ("units", "metric"),
    ]
    return OBSERVATION_URL + "?" + urllib.parse.urlencode(query, safe=":")


def forecast_path(run: str) -> str:
    return f"forecasts/{MODEL}_run_{run.replace(':', '')}Z.json"


def observation_name(usaf: str, wban: str) -> str:
    return (f"ncei_global_hourly_{usaf}-{wban}_{OBSERVATION_START[:10].replace('-', '')}"
            f"_{OBSERVATION_END[:10].replace('-', '')}.csv")


def synthetic_rows() -> list:
    """Deterministic synthetic observations for tests: no real station, no randomness."""
    rows = []
    for index in range(72):
        day, hour = divmod(index, 24)
        time_utc = f"2025-07-{14 + day:02d}T{hour:02d}:00:00Z"
        temperature = 15.0 + 0.5 * (hour % 12) + day
        precipitation = 1.5 if hour == 15 else (0.5 if hour == 16 else 0.0)
        quality = "VALID"
        temperature_text = f"{temperature:.1f}"
        precipitation_text = f"{precipitation:.1f}"
        if index == 30:
            temperature_text = ""          # a missing value
            quality = "MISSING"
        if index == 45:
            temperature_text = f"{temperature + 40:.1f}"   # an implausible spike
            quality = "SUSPECT"
        rows.append(["SYNTHETIC-1", time_utc, temperature_text, precipitation_text, quality])
    return rows


def synthetic_bytes() -> bytes:
    out = io.StringIO(newline="")
    out.write("# SYNTHETIC test fixture: not a real station and not real weather.\n")
    writer = csv.writer(out, lineterminator="\n")
    writer.writerow(["station_id", "time_utc", "air_temperature_c", "precipitation_mm_1h", "quality_flag"])
    writer.writerows(synthetic_rows())
    return out.getvalue().encode("utf-8")


def build() -> None:
    files = []
    stations = []
    for usaf, wban, lat, lon, elevation in STATIONS:
        stations.append({"station_id": f"{usaf}-{wban}", "usaf": usaf, "wban": wban,
                         "latitude": lat, "longitude": lon, "elevation_m": elevation})
    (ROOT / "forecasts").mkdir(exist_ok=True)
    for run in RUNS:
        url = forecast_request_url(run)
        raw = get(url)
        points = json.loads(raw)
        if not isinstance(points, list) or len(points) != len(STATIONS):
            raise RuntimeError(f"Unexpected forecast response for run {run}")
        path = forecast_path(run)
        (ROOT / path).write_bytes(raw)
        files.append({
            "path": path, "role": "issued_forecast", "committed": True,
            "sha256": sha256(raw), "bytes": len(raw), "run_utc": run + ":00Z",
            "model": MODEL, "points": len(points), "hourly_steps": len(points[0]["hourly"]["time"]),
            "variables": HOURLY, "request_url": url,
            "grid_points": [{"latitude": p["latitude"], "longitude": p["longitude"],
                             "elevation_m": p["elevation"]} for p in points],
        })
        time.sleep(1)
    LOCAL.mkdir(parents=True, exist_ok=True)
    for usaf, wban, _lat, _lon, _elev in STATIONS:
        url = observation_request_url(usaf, wban)
        raw = get(url)
        name = observation_name(usaf, wban)
        (LOCAL / name).write_bytes(raw)
        rows = list(csv.reader(io.StringIO(raw.decode("utf-8"))))
        files.append({
            "path": f"local/observations/{name}", "role": "observation", "committed": False,
            "sha256": sha256(raw), "bytes": len(raw), "rows": len(rows) - 1,
            "station_id": f"{usaf}-{wban}", "request_url": url,
            "note": "Not committed: no redistribution statement was found. Re-create it with `fetch.py build`.",
        })
        time.sleep(1)
    (ROOT / "synthetic_observations").mkdir(exist_ok=True)
    synthetic = synthetic_bytes()
    (ROOT / "synthetic_observations" / "synthetic_station.csv").write_bytes(synthetic)
    files.append({
        "path": "synthetic_observations/synthetic_station.csv", "role": "synthetic_test_fixture",
        "committed": True, "sha256": sha256(synthetic), "bytes": len(synthetic),
        "rows": len(synthetic_rows()), "synthetic": True,
        "note": "Generated by fetch.py (synthetic_bytes); contains no real data.",
    })
    manifest = {
        "dataset": DATASET, "dataset_version": DATASET_VERSION, "schema_version": SCHEMA_VERSION,
        "generated_by": "datasets/m0_3_mexico_sample/fetch.py build",
        "access_date_utc": date.today().isoformat(),
        "region": "Mexico",
        "evaluation_window": {
            "forecast_runs_utc": [run + ":00Z" for run in RUNS],
            "forecast_hours_per_run": FORECAST_DAYS * 24,
            "observation_start_utc": OBSERVATION_START + "Z",
            "observation_end_utc": OBSERVATION_END + "Z",
            "note": "Rainy season (July). ISD records for these stations end in August 2025.",
        },
        "stations": stations,
        "forecast_source": {
            "operator": "Open-Meteo", "api": "Single Runs API", "model": MODEL,
            "licence": "CC BY 4.0", "licence_url": "https://open-meteo.com/en/licence",
            "terms_url": "https://open-meteo.com/en/terms",
            "credit": "Weather data by Open-Meteo.com", "credit_url": "https://open-meteo.com/",
            "issued_forecast": True,
        },
        "observation_source": {
            "operator": "NOAA National Centers for Environmental Information",
            "product": "Integrated Surface Database (Global Hourly)",
            "product_url": "https://www.ncei.noaa.gov/products/land-based-station/integrated-surface-database",
            "citation": ("NOAA National Centers for Environmental Information (2001): Global Surface Hourly "
                         "[Mexican stations 766793, 766133, 766913, 2025-07-14 to 2025-07-23]. "
                         "NOAA National Centers for Environmental Information. [accessed "
                         + date.today().isoformat() + "]"),
            "redistribution": "No explicit statement found; observations are never committed to Git.",
        },
        "files": sorted(files, key=lambda f: f["path"]),
        "known_limits": [
            "Observations from only three stations; Veracruz has fewer hourly reports than the other two.",
            "ISD precipitation (AA1) is reported only on some observations, so absent precipitation is not zero.",
            "One 00Z run per day; one model (ECMWF IFS HRES) accessed through Open-Meteo.",
            "The NCEI data service can revise records; a changed hash means the data was revised.",
        ],
    }
    MANIFEST.write_text(json.dumps(manifest, indent=2, sort_keys=True, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Wrote {MANIFEST.relative_to(ROOT.parent.parent)} with {len(files)} files.")


def fetch_observations() -> list:
    """Retrieve only the uncommitted observation files listed in manifest.json into local/. Network.

    Unlike `build`, this never rewrites the manifest or any committed file, so it is the step for
    reproducing a report from the pinned sample. Returns the problems found by `verify`.
    """
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    LOCAL.mkdir(parents=True, exist_ok=True)
    for entry in manifest["files"]:
        if entry["committed"] or entry["role"] != "observation":
            continue
        path = ROOT / entry["path"]
        if path.resolve().parent != LOCAL.resolve():
            raise RuntimeError(f"Unexpected observation path {entry['path']}")
        path.write_bytes(get(entry["request_url"]))
        time.sleep(1)
    return verify(require_observations=True)


def verify(require_observations: bool = False) -> list:
    """Return a list of problems (empty means the dataset matches its manifest). Offline."""
    problems = []
    if not MANIFEST.exists():
        return ["manifest.json is missing"]
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    listed = set()
    for entry in manifest["files"]:
        listed.add(entry["path"])
        path = ROOT / entry["path"]
        if not entry["committed"]:
            if path.exists():
                if sha256(path.read_bytes()) != entry["sha256"]:
                    problems.append(f"{entry['path']}: hash differs (NCEI may have revised the data)")
            elif require_observations:
                problems.append(f"{entry['path']}: missing; run `python3 fetch.py observations`")
            continue
        if not path.exists():
            problems.append(f"{entry['path']}: committed file is missing")
            continue
        data = path.read_bytes()
        if len(data) != entry["bytes"]:
            problems.append(f"{entry['path']}: size differs from the manifest")
        if sha256(data) != entry["sha256"]:
            problems.append(f"{entry['path']}: sha256 differs from the manifest")
    for path in sorted(ROOT.rglob("*")):
        if not path.is_file():
            continue
        relative = path.relative_to(ROOT)
        parts = relative.parts
        if parts[0] in ("__pycache__", "local") or "__pycache__" in parts:
            continue
        if parts[0] not in ALLOWED_TOP_LEVEL:
            problems.append(f"{relative.as_posix()}: not allowed in the dataset folder")
        elif len(parts) > 1 and relative.as_posix() not in listed:
            problems.append(f"{relative.as_posix()}: file is not listed in the manifest")
    return problems


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("build")
    sub.add_parser("observations")
    check = sub.add_parser("verify")
    check.add_argument("--require-observations", action="store_true")
    args = parser.parse_args(argv)
    if args.command == "build":
        build()
        return 0
    problems = fetch_observations() if args.command == "observations" else verify(args.require_observations)
    for problem in problems:
        print("PROBLEM:", problem)
    print("OK" if not problems else f"{len(problems)} problem(s)")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
