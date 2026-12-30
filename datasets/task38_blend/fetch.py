#!/usr/bin/env python3
"""Download the task 38 inputs (standard library only). Data stays outside Git and outside the repository.

  python3 datasets/task38_blend/fetch.py observations   # GHCNh 2026 files of the selected stations
  python3 datasets/task38_blend/fetch.py forecasts      # one Open-Meteo Single Runs call per station and run
  python3 datasets/task38_blend/fetch.py manifest       # write manifest.json and forecasts.sha256
  python3 datasets/task38_blend/fetch.py select         # apply the station rule to all candidate files

--data DIR (default ~/Developer/meridian-eval-data). Cached files are never requested again.
"""
import argparse
import csv
import datetime as dt
import hashlib
import json
import pathlib
import time
import urllib.error
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent
BUCKET = "https://noaa-ghcnh-pds.s3.amazonaws.com"
PREFIX = "hourly/access/by-year/2026/psv/"
RUNS_API = "https://single-runs-api.open-meteo.com/v1/forecast"
AGENT = {"User-Agent": "meridian-verification"}
STATIONS = ["MXI0000" + code for code in (
    "MMGL MMLO MMMD MMMM MMMX MMMY MMMZ MMPR MMQT MMSM MMSP MMTO MMTP MMZC".split())]
FIRST_RUN, LAST_RUN = dt.date(2026, 6, 1), dt.date(2026, 9, 30)
HOURLY = ("temperature_2m,apparent_temperature,precipitation_probability,precipitation,wind_speed_10m,"
          "wind_direction_10m,wind_gusts_10m,cloud_cover,uv_index,weather_code,is_day")
MIN_INTERVAL_S = 1.1  # at most one Open-Meteo request per second
# The wind speed holdout (docs/designs/DAILY_MAXIMUM_WIND.md), fixed before its data was downloaded.
HOLDOUT_FIRST_RUN, HOLDOUT_LAST_RUN = dt.date(2026, 10, 1), dt.date(2026, 12, 20)


def runs():
    day = FIRST_RUN
    while day <= LAST_RUN:
        yield day
        day += dt.timedelta(days=1)


def get(url, attempts=5):
    for attempt in range(attempts):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=AGENT), timeout=60) as response:
                return response.read()
        except urllib.error.HTTPError as error:
            if error.code not in (429, 500, 502, 503, 504) or attempt == attempts - 1:
                raise
            time.sleep(65 * (attempt + 1))
        except (urllib.error.URLError, TimeoutError):
            if attempt == attempts - 1:
                raise
            time.sleep(10 * (attempt + 1))


def save(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    part = path.with_suffix(path.suffix + ".part")
    part.write_bytes(data)
    part.replace(path)


def observation_file(data, station):
    return data / "ghcnh" / f"GHCNh_{station}_2026.psv"


def psv_rows(path):
    with open(path, encoding="utf-8", newline="") as handle:
        reader = csv.reader(handle, delimiter="|", quoting=csv.QUOTE_NONE)
        header = next(reader)
        for row in reader:
            yield dict(zip(header, row))


def position(data, station):
    row = next(psv_rows(observation_file(data, station)))
    return float(row["LATITUDE"]), float(row["LONGITUDE"]), float(row["ELEVATION"])


def candidates():
    listing = get(f"{BUCKET}/?list-type=2&prefix={PREFIX}GHCNh_MX&max-keys=1000").decode()
    return [part.split("<", 1)[0] for part in listing.split("<Key>")[1:]]


def observations(data, keys):
    for key in keys:
        path = data / "ghcnh" / key.rsplit("/", 1)[-1]
        if not path.exists():
            save(path, get(f"{BUCKET}/{key}"))
            print("downloaded", path.name, flush=True)


def select(data):
    """The station rule: >= 80 % of window hours with a valid METAR (source 413) temperature."""
    observations(data, candidates())
    hours = (LAST_RUN - FIRST_RUN).days * 24 + 24
    for path in sorted((data / "ghcnh").glob("*.psv")):
        seen = set()
        for row in psv_rows(path):
            if row["temperature"] and row["temperature_Source_Code"] == "413" \
                    and row["temperature_Quality_Code"] in ("", "0", "1", "4", "5", "9"):
                nearest = dt.datetime.fromisoformat(row["DATE"]) + dt.timedelta(minutes=29)
                if FIRST_RUN <= nearest.date() <= LAST_RUN:
                    seen.add(nearest.replace(minute=0, second=0))
        share = len(seen) / hours
        if share >= 0.8:
            print(path.name, f"{share:.3f}")


def forecast_url(latitude, longitude, elevation, run):
    return (f"{RUNS_API}?latitude={latitude}&longitude={longitude}&elevation={elevation}"
            f"&run={run.isoformat()}T00:00&models=gfs_global,ecmwf_ifs&forecast_days=11"
            f"&timezone=auto&timeformat=unixtime&wind_speed_unit=ms&hourly={HOURLY}")


def forecasts(data):
    last_call, done = 0.0, 0
    for station in STATIONS:
        latitude, longitude, elevation = position(data, station)
        for run in runs():
            path = data / "single-runs" / station / f"{run.isoformat()}.json"
            done += 1
            if path.exists():
                continue
            time.sleep(max(0.0, last_call + MIN_INTERVAL_S - time.monotonic()))
            last_call = time.monotonic()
            body = json.loads(get(forecast_url(latitude, longitude, elevation, run)))
            body.pop("generationtime_ms", None)  # differs on every call, so it would break the hashes
            save(path, json.dumps(body, sort_keys=True, separators=(",", ":")).encode())
            if done % 100 == 0:
                print(done, "station-runs", flush=True)
    print("complete:", done, "station-runs")


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def manifest(data):
    stations = []
    for station in STATIONS:
        latitude, longitude, elevation = position(data, station)
        path = observation_file(data, station)
        stations.append({
            "id": station, "latitude": latitude, "longitude": longitude, "elevationM": elevation,
            "url": f"{BUCKET}/{PREFIX}{path.name}", "bytes": path.stat().st_size, "sha256": sha256(path),
        })
    lines = [f"{sha256(data / 'single-runs' / s / f'{r}.json')}  {s}/{r}.json\n" for s in STATIONS for r in runs()]
    (HERE / "forecasts.sha256").write_text("".join(lines))
    first = stations[0]
    body = {
        "accessDate": dt.date.today().isoformat(),
        "runs": {"first": FIRST_RUN.isoformat(), "last": LAST_RUN.isoformat(), "hourUtc": 0, "count": len(list(runs()))},
        "forecastUrlExample": forecast_url(first["latitude"], first["longitude"], first["elevationM"], FIRST_RUN),
        "forecastHashes": "forecasts.sha256 (of the stored JSON: generationtime_ms removed, keys sorted)",
        "stations": stations,
    }
    (HERE / "manifest.json").write_text(json.dumps(body, indent=2) + "\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("step", choices=["observations", "forecasts", "manifest", "select"])
    parser.add_argument("--data", default="~/Developer/meridian-eval-data")
    parser.add_argument("--holdout", action="store_true", help="the wind holdout window, in DATA/wind-holdout")
    args = parser.parse_args()
    data = pathlib.Path(args.data).expanduser()
    if args.holdout:
        global FIRST_RUN, LAST_RUN, HERE
        FIRST_RUN, LAST_RUN = HOLDOUT_FIRST_RUN, HOLDOUT_LAST_RUN
        HERE = HERE.parent / "wind_holdout"
        HERE.mkdir(exist_ok=True)
        data = data / "wind-holdout"
    if args.step == "observations":
        observations(data, [f"{PREFIX}GHCNh_{station}_2026.psv" for station in STATIONS])
    else:
        {"forecasts": forecasts, "manifest": manifest, "select": select}[args.step](data)


if __name__ == "__main__":
    main()
