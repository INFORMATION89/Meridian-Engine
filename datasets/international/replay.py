"""Validate run identity and produce the parser input. No network calls."""

import hashlib
import json
import sys
from datetime import UTC, datetime
from math import asin, cos, radians, sin, sqrt
from pathlib import Path
from zoneinfo import ZoneInfo

from acquire import PLAN, observation_urls, requests
from observations import midnight, screen

# One nominal 0.25 degree model grid spacing at the equator, not a station search.
MAX_GRID_KM = 28


def check_location(response, index, site):
    if response.get("location_id", 0) != index or response["elevation"] != site["elevation"]:
        raise ValueError("Forecast station order or requested height changed")
    lat = radians(site["latitude"])
    grid = radians(response["latitude"])
    delta = radians(response["longitude"] - site["longitude"])
    distance = 12742 * asin(sqrt(sin((grid - lat) / 2)**2 + cos(lat)*cos(grid)*sin(delta / 2)**2))
    if not distance <= MAX_GRID_KM:
        raise ValueError("Unexpected grid point")
    return round(distance, 2)


def template(response, run, zone):
    times = response["hourly"]["time"]
    if (response["hourly_units"]["time"] != "unixtime" or response["utc_offset_seconds"] != 0
            or len(times) <= PLAN["lead_hours"][1]
            or any(t != run.timestamp() + 3600*i for i, t in enumerate(times))):
        raise ValueError("Expected contiguous UTC series starting at initialization")
    # As in Task 38, only dates are needed to let blendOf build its own daily values.
    # The parser adds the response offset (zero here) to get each date label.
    local = ZoneInfo(zone)
    days = sorted({datetime.fromtimestamp(t, local).date() for t in times})
    labels = [int(datetime.combine(day, datetime.min.time(), UTC).timestamp()) for day in days]
    return dict(response, timezone=zone, daily={"time": labels})


def inputs(folder, sites):
    sources = json.loads((folder / "sources.json").read_text())
    required = dict(observation_urls(folder)) | dict(requests(sites))
    if {name: entry["url"] for name, entry in sources.items()} != required:
        raise ValueError("Unexpected source manifest or query")
    for name, entry in sources.items():
        if hashlib.sha256((folder / name).read_bytes()).hexdigest() != entry["sha256"]:
            raise ValueError(f"Input changed: {name}")
    for name, _ in requests(sites):
        run = midnight(name[:-5])
        batch = json.loads((folder / name).read_text())
        for i, (key, response) in enumerate(zip(sites, batch, strict=True)):
            distance = check_location(response, i, sites[key])
            response.pop("generationtime_ms", None)
            yield run, key, distance, json.dumps(template(response, run, sites[key]["zone"]), sort_keys=True)


if __name__ == "__main__":
    folder = Path(sys.argv[1])
    sites, _, _ = screen(folder)
    with (folder / "input.ndjson").open("w") as out:
        for _, _, _, line in inputs(folder, sites):
            print(line, file=out)
