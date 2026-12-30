"""Score paired engine replay output, with a distinct September temporal check."""

import hashlib
import json
import sys
from collections import Counter, defaultdict
from pathlib import Path
from zoneinfo import ZoneInfo

from acquire import PLAN
from metrics import paired, summarize, table
from observations import HOLDOUT, HOUR, screen
from replay import inputs

METHODS = ("GFS", "IFS", "blend")
FIRST, LAST = PLAN["lead_hours"]


def angular(a, b):
    return abs((a - b + 180) % 360 - 180)


def complete_day(times, zone):
    return (len(times) == 24 and len(set(times)) == 24
            and [t.astimezone(zone).hour for t in times] == list(range(24))
            and times[-1] - times[0] == 23*HOUR)


def daily(rows, engine_day):
    """Use the engine day for Meridian and the same complete hours for all controls."""
    for field, operation, attr in (("temp", min, "minTemperatureC"), ("temp", max, "maxTemperatureC"),
                                   ("wind", max, "maxWindKmh")):
        if any(field not in row for row in rows):
            continue
        observed = operation(row[field][0] for row in rows)
        values = {m: operation(row[field][1][m] for row in rows) for m in rows[0][field][1]}
        actual = engine_day[attr] / (3.6 if field == "wind" else 1)
        if abs(actual - values["blend"]) > 1e-8:
            raise ValueError("Engine day disagrees with matched hourly values")
        values["blend"] = actual
        if field == "wind":
            values["mean_peaks"] = (values["GFS"] + values["IFS"]) / 2
        yield operation.__name__ + "_" + field, observed, values


def matched(hours, obs, wind):
    """No partial-model fallback. Rain is a preceding-hour amount."""
    if len(hours) != len(METHODS):
        return {}
    result = {}
    for key, field in (("temp", "temperatureC"), ("rain", "precipitationMm"), ("wind", "windKmh")):
        y = obs.get(key)
        xs = [h[field] for h in hours]
        if y is None or None in xs:
            continue
        if key == "wind":
            angles = [h["windDirectionDegrees"] for h in hours]
            if not wind or None in angles:
                continue
            xs = [v / 3.6 for v in xs]
            if obs.get("direction") is not None and y > 0 and min(xs) > 0:
                result["direction_error"] = 0, {m: angular(a, obs["direction"]) for m, a in zip(METHODS, angles)}
        values = dict(zip(METHODS, xs))
        if key == "rain":
            values["dry"] = 0
        if key == "wind":
            values["scalar"] = (xs[0] + xs[1])/2
        result[key] = y, values
    return result


def timing(rows):
    """First observed/predicted wet spell after a dry start, plus total wet hours."""
    if len(rows) != 24 or any("rain" not in r for r in rows):
        return
    threshold = PLAN["event_mm"]
    truth = [i for i, r in enumerate(rows) if r["rain"][0] >= threshold]
    wet = {m: [i for i, r in enumerate(rows) if r["rain"][1][m] >= threshold] for m in METHODS}
    yield "wet_hours", len(truth), {m: len(v) for m, v in wet.items()}
    if truth and truth[0] and all(v and v[0] for v in wet.values()):
        yield "first_wet", truth[0], {m: v[0] for m, v in wet.items()}

        def duration(indices):
            return next((i - indices[0] for i in range(indices[0]+1, 24) if i not in indices), None)

        lengths = {m: duration(v) for m, v in wet.items()}
        if duration(truth) is not None and None not in lengths.values():
            yield "spell_hours", duration(truth), lengths


def partition(run):
    # Never share a cycle between the development and confirmation summaries.
    if run < HOLDOUT <= run + LAST*HOUR:
        return "boundary"
    return "test" if run >= HOLDOUT else "development"


def collect(run, key, site, data, forecasts, groups, excluded, probability, events):
    zone = ZoneInfo(site["zone"])
    part = partition(run)
    days, windows = defaultdict(list), defaultdict(list)
    for lead in range(FIRST, LAST+1):
        stamp = run + lead*HOUR
        band = (lead - FIRST)//24 + 1
        hours = [f["hourly"][lead] for f in forecasts]
        if any(h["time"] != stamp.timestamp()*1000 for h in hours):
            raise ValueError("Mismatched forecast time")
        for method, hour in zip(METHODS, hours):
            if hour["precipitationProbabilityPercent"] is not None:
                probability[method] += 1
        obs = data.get(stamp, {})
        row = matched(hours, obs, site["wind"])
        if "rain" in row:
            events.append((row["rain"][0] >= PLAN["event_mm"], row["rain"][1]))
        elif obs.get("trace") and len(hours) == len(METHODS):
            amounts = [h["precipitationMm"] for h in hours]
            if None not in amounts and PLAN["event_mm"] >= 0.05:
                events.append((False, dict(zip(METHODS, amounts))))
        days[stamp.astimezone(zone).date()].append((stamp, row))
        windows[band].append(row)
        for field in ("rain", "wind", "temp"):
            if field == "wind" and not site["wind"]:
                continue
            if field not in row:
                reason = "forecast" if obs.get(field) is not None else (
                    "trace" if field == "rain" and obs.get("trace") else "observation")
                excluded[f"{key}/{field}/{reason}"] += 1
        for field, (y, values) in row.items():
            case = (run, key, y, values, lead)
            labels = ["all", part, site["country"], site["group"], key, f"band{band}"]
            if hours[0]["isDay"] is not None:
                labels.append("day" if hours[0]["isDay"] else "night")
            if field == "wind":
                angle = angular(*(h["windDirectionDegrees"] for h in hours[:2]))
                labels.append("opposed" if angle > 90 else "aligned")
            if field == "rain" and y >= PLAN["event_mm"]:
                low, high = PLAN["intensity_mm"]
                labels.extend(["wet", "light" if y < low else "moderate" if y < high else "heavy"])
            for label in labels:
                groups[field, label].append(case)
    for band, window in windows.items():
        for field, y, values in timing(window):
            for label in ("all", part, key, f"band{band}"):
                groups[field, label].append((run, key, y, values, band))
    if len(forecasts) != 3:
        return
    engine_days = {d["date"]: d for d in forecasts[-1]["daily"]}
    for date, day in days.items():
        if not complete_day([t for t, _ in day], zone):
            continue
        for field, y, values in daily([r for _, r in day], engine_days[str(date)]):
            lead_day = (date - run.date()).days + 1
            for label in ("all", part, key, site["group"], site["country"], f"local{lead_day}"):
                groups[field, label].append((run, key, y, values, lead_day))


def evaluate(folder):
    sites, data, coverage = screen(folder)
    groups = defaultdict(list)
    excluded = Counter()
    calendar = defaultdict(set)
    distances = defaultdict(set)
    probability = Counter()
    events = []
    fingerprint = hashlib.sha256(json.dumps([PLAN, sites], sort_keys=True).encode())
    for key in sites:
        for stamp, obs in sorted(data[key].items()):
            fingerprint.update(json.dumps([key, stamp.isoformat(), obs], sort_keys=True).encode())
    with (folder / "output.tsv").open() as out, (folder / "input.ndjson").open() as replay:
        for (run, key, distance, expected), line, raw in zip(inputs(folder, sites), out, replay, strict=True):
            if raw.rstrip() != expected:
                raise ValueError("Replay inputs changed")
            fingerprint.update(expected.encode())
            distances[key].add(distance)
            site = sites[key]
            digest, payload = line.split("\t", 1)
            if digest != hashlib.sha256(expected.encode()).hexdigest():
                raise ValueError("Unpaired engine output")
            forecasts = json.loads(payload)
            collect(run, key, site, data[key], forecasts, groups, excluded, probability, events)
            calendar[partition(run)].add(run)
    calendar["all"] = set().union(*calendar.values())
    scores = {}
    for (field, label), cases in sorted(groups.items()):
        result = summarize(cases, field == "rain")
        identity = [(r.isoformat(), k, lead) for r, k, _, _, lead in cases]
        result["cases"] = hashlib.sha256(json.dumps(identity).encode()).hexdigest()[:24]
        if label in calendar:
            cycles = sorted(calendar[label])
            result["cycles"] = len({c[0] for c in cases})
            if field == "rain":
                result["paired_csi"] = {ref: paired(cases, cycles, "blend", ref, csi=True)
                                        for ref in METHODS[:2]}
            result["paired_mae"] = {m + "-" + ref: paired(cases, cycles, m, ref)
                                    for m, ref in [("blend", "GFS"), ("blend", "IFS"),
                                                   ("scalar", "blend"), ("mean_peaks", "blend")]
                                    if m in cases[0][3]}
        scores[field + "/" + label] = result
    sensitivity = {m: table((wet, v[m] >= PLAN["event_mm"]) for wet, v in events) for m in METHODS}
    return dict(trace_sensitivity=sensitivity, design=PLAN, stations=sites, coverage=coverage, excluded=excluded,
                grid_km={k: sorted(v) for k, v in distances.items()}, probability_counts=probability,
                dataset_sha256=fingerprint.hexdigest(), scores=scores)


if __name__ == "__main__":
    folder = Path(sys.argv[1])
    (folder / "results.json").write_text(json.dumps(evaluate(folder), sort_keys=True, indent=2,
                                                   allow_nan=False) + "\n")
