#!/usr/bin/env python3
"""Manually check NWS alerts. Store provider replies outside the repository.

Pass a new directory outside the repo for the national reply. Review the fields,
then use --continue-live with the same directory for point and zone checks.
Use --record DIR with the saved reply to write fixtures offline.
"""

import argparse
from datetime import datetime, timezone
import fcntl
import json
import math
import re
from pathlib import Path
import sys
import time
import urllib.error
import urllib.request

BASE = "https://api.weather.gov"
UA = "Meridian/0.1.0 (+https://github.com/INFORMATION89/Meridian-Engine)"
INTERVAL = 30
LIMIT = 25
FIELDS = ("ends", "references", "geometry", "scope", "status", "messageType", "language")
ENUMS = FIELDS[3:]
POINTS = {
    "Tijuana": "32.53,-117.04",
    "Mexico City": "19.43,-99.13",
    "Windsor": "42.31,-83.04",
    "San Juan": "18.47,-66.11",
    "Hagåtña": "13.48,144.75",
    "Pago Pago": "-14.28,-170.7",
    "Trailing zero": "32.50,-117.04",
    "No trailing zero": "32.5,-117.04",
}
CACHE_HEADERS = ("Cache-Control", "Expires", "Age", "Date", "ETag", "Last-Modified", "Vary")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def write_json(path, data):
    with path.open("x", encoding="utf-8") as handle:
        json.dump(data, handle, indent=2)
        handle.write("\n")


def get(directory, path):
    """Save the reply and reserve the URL before sending it."""
    url = BASE + path
    with (directory / "requests.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        previous = sorted(directory.glob("request-*.json"))
        records = [json.loads(item.read_text(encoding="utf-8")) for item in previous]
        if len(records) >= LIMIT or any(item["url"] == url for item in records):
            raise ValueError("request limit or duplicate URL")
        if records:
            reply = directory / f"reply-{len(records):02}.json"
            if not reply.exists():
                raise ValueError("previous request did not finish")
            finished = json.loads(reply.read_text(encoding="utf-8"))["finished"]
            time.sleep(max(0, INTERVAL - (time.time() - finished)))

        number = len(records) + 1
        write_json(directory / f"request-{number:02}.json", {"url": url})
        request = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/geo+json"})
        opener = urllib.request.build_opener(NoRedirect())
        try:
            response = opener.open(request, timeout=45)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            body = response.read()
            details = {
                "status": response.code,
                "headers": dict(response.headers.items()),
                "bytes": len(body),
                "finished": time.time(),
                "retrieved": datetime.now(timezone.utc).isoformat(),
            }
        (directory / f"body-{number:02}.json").write_bytes(body)
        write_json(directory / f"reply-{number:02}.json", details)
        print(f"status={details['status']} bytes={details['bytes']}", flush=True)
        return details, body


def field_counts(features):
    results = {}
    for field in FIELDS:
        counts = dict(present=0, empty=0, missing=0)
        values = {}
        for feature in features:
            source = feature if field == "geometry" else feature["properties"]
            if field not in source:
                counts["missing"] += 1
                continue
            counts["present"] += 1
            value = source[field]
            if value in (None, "", [], {}):
                counts["empty"] += 1
            elif field in ENUMS and isinstance(value, str):
                values[value] = values.get(value, 0) + 1
        if field in ENUMS:
            counts["values"] = values
        results[field] = counts
    return results


def active(directory):
    details, body = get(directory, "/alerts/active")
    if details["status"] != 200:
        return 1
    data = json.loads(body)
    if data.get("type") != "FeatureCollection":
        return 1
    features = data["features"]
    counts = field_counts(features)
    headers = {key.lower(): value for key, value in details["headers"].items()}
    write_json(directory / "active-fields.json", {
        "alerts": len(features), "fields": counts,
        "cache_headers": {key: headers[key.lower()] for key in CACHE_HEADERS if key.lower() in headers},
    })
    print(f"alerts={len(features)}")
    for field, count in counts.items():
        print(f"{field}: present={count['present']} empty={count['empty']} missing={count['missing']}")
    return 0


class Refused(Exception):
    pass


def json_reply(directory, path):
    details, body = get(directory, path)
    try:
        data = json.loads(body)
    except (ValueError, UnicodeError):
        data = {}
    if not isinstance(data, dict):
        data = {}
    code = details["status"]
    problem = " ".join(str(data.get(k, "")) for k in ("title", "type", "detail")).lower()
    if code in (401, 403, 407, 429) or code >= 500 or (
        code >= 400 and any(term in problem for term in ("access denied", "blocked", "api key", "api-key", "apikey"))
    ):
        raise Refused
    return details, data, body


def kind(data):
    if data.get("type") == "FeatureCollection" and isinstance(data.get("features"), list):
        return "FeatureCollection"
    if data.get("type") == "Feature":
        return "Feature"
    if "status" in data and "type" in data:
        return "problem"
    return "other"


def point_path(point):
    return f"/alerts/active?point={point}&status=actual"


def point_result(details, data):
    result = {"status": details["status"], "kind": kind(data), "bytes": details["bytes"]}
    if result["kind"] == "FeatureCollection":
        result["count"] = len(data["features"])
        result["ids"] = sorted(feature["id"] for feature in data["features"])
        print(f"features={result['count']}")
    elif result["kind"] == "problem":
        result["problem_type"] = data["type"]
    return result


def pairs(ring):
    return zip(ring, ring[1:] + ring[:1])


def inside(x, y, ring):
    return sum(
        (a[1] > y) != (b[1] > y)
        and x < (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]) + a[0]
        for a, b in pairs(ring)
    ) % 2 == 1


def edge_distance(x, y, a, b, scale):
    ax, ay = (a[0] - x) * scale, a[1] - y
    bx, by = (b[0] - x) * scale, b[1] - y
    dx, dy = bx - ax, by - ay
    length = dx * dx + dy * dy
    t = max(0, min(1, -(ax * dx + ay * dy) / length)) if length else 0
    return math.hypot(ax + dx * t, ay + dy * t) * 111


def interior_point(geometry):
    coordinates = geometry["coordinates"]
    if geometry["type"] == "Polygon":
        polygons = [coordinates]
    elif geometry["type"] == "MultiPolygon":
        polygons = coordinates
    else:
        raise ValueError("zone has no polygon")
    best = (0, None)
    for polygon in polygons:
        border = polygon[0]
        west, south = map(min, zip(*[p[:2] for p in border]))
        east, north = map(max, zip(*[p[:2] for p in border]))
        for i in range(1, 20):
            x = round(west + (east - west) * i / 20, 2)
            for j in range(1, 20):
                y = round(south + (north - south) * j / 20, 2)
                if not inside(x, y, border) or any(inside(x, y, hole) for hole in polygon[1:]):
                    continue
                scale = math.cos(math.radians(y))
                distance = min(edge_distance(x, y, a, b, scale)
                               for ring in polygon for a, b in pairs(ring))
                if distance > best[0]:
                    best = distance, f"{y:.2f},{x:.2f}"
    if best[0] < 1:
        raise ValueError("no rounded point at least 1 km inside the zone")
    return best


def fire_alert(properties):
    return re.search(r"fire weather|red flag", properties.get("event", ""), re.IGNORECASE) is not None


def zone_candidates(features, states=("CA", "NY", "FL")):
    replaced = {ref.get("@id") for f in features for ref in f["properties"]["references"]}
    found = {}
    for f in features:
        p = f["properties"]
        if (f["geometry"] is not None or p["status"] != "Actual" or p["scope"] != "Public"
                or p["messageType"] not in ("Alert", "Update") or f["id"] in replaced):
            continue
        for zone in p["affectedZones"]:
            match = re.fullmatch(r"https://api\.weather\.gov/zones/(forecast|county|fire)/([A-Z]{2})[CZ][0-9]{3}", zone)
            if match is None:
                continue
            state = match[2]
            for group in [state] + (["fire"] if fire_alert(p) else []):
                found.setdefault(group, []).append((p["expires"], match[1] == "forecast", f["id"], zone, f))
    choices = []
    for state in states:
        choices.append(max(found[state], key=lambda item: item[:4])[-2:])
    if found.get("fire"):
        choices.append(max(found["fire"], key=lambda item: item[:4])[-2:])
    return choices


def zone_check(directory, zone, selected):
    details, data, _ = json_reply(directory, zone.removeprefix(BASE))
    if details["status"] != 200 or kind(data) != "Feature" or not data.get("geometry"):
        return {"zone": zone, "zone_status": details["status"], "result": "zone shape unavailable"}
    try:
        distance, point = interior_point(data["geometry"])
    except ValueError:
        return {"zone": zone, "zone_status": details["status"], "result": "interior point unavailable"}
    details, data, _ = json_reply(directory, point_path(point))
    result = point_result(details, data)
    result.update(zone=zone, point=point, distance_km=round(distance, 1))
    if result.get("kind") == "FeatureCollection" and selected["id"] in result["ids"]:
        result["result"] = "matched"
    else:
        props = selected["properties"]
        expiry = datetime.fromisoformat(props["expires"])
        if expiry <= datetime.fromtimestamp(details["finished"], timezone.utc):
            result["result"] = "expired"
        else:
            zone_id = zone.rsplit("/", 1)[-1]
            _, current, _ = json_reply(directory, f"/alerts/active?zone={zone_id}&status=actual")
            refs = [r for f in data.get("features", []) + current.get("features", [])
                    for r in f["properties"].get("references", [])]
            replaced = any(r.get("@id") == selected["id"] or r.get("identifier") == props.get("id") for r in refs)
            result["result"] = "replaced" if replaced else "miss"
    return result


SPANISH = re.compile(
    r"\b(?:aviso de|advertencia de|vigilancia de|se espera que|hasta las|para las|"
    r"servicio nacional de meteorolog[ií]a|inundaciones repentinas|en efecto hasta|"
    r"permanezca atento|mant[eé]ngase alejado|precipitaci[oó]n de)\b", re.IGNORECASE
)


def span_counts(features):
    counts = dict(non_english=0, spanish_text=0, either=0)
    for feature in features:
        p = feature["properties"]
        non_english = p["language"].split("-", 1)[0].lower() != "en"
        text = " ".join(p.get(key) or "" for key in ("event", "headline", "description", "instruction"))
        spanish_text = len(set(SPANISH.findall(text.lower()))) >= 2
        counts["non_english"] += non_english
        counts["spanish_text"] += spanish_text
        counts["either"] += non_english or spanish_text
    return counts


def live(directory):
    stats = json.loads((directory / "active-fields.json").read_text(encoding="utf-8"))
    if not stats["alerts"] or any(stats["fields"][f]["missing"] for f in FIELDS) or any(
        stats["fields"][f]["empty"] for f in ENUMS
    ):
        return 1
    features = json.loads((directory / "body-01.json").read_bytes())["features"]
    points, zero = {}, []
    for name, point in POINTS.items():
        details, data, body = json_reply(directory, point_path(point))
        points[name] = point_result(details, data)
        if name in ("Trailing zero", "No trailing zero"):
            zero.append((details, data, body))
    write_json(directory / "points.json", {
        "points": points, "rounding_same_json": zero[0][1] == zero[1][1],
        "rounding_same_body": zero[0][2] == zero[1][2],
        "rounding_different_fields": sorted(
            key for key in zero[0][1].keys() | zero[1][1].keys()
            if zero[0][1].get(key) != zero[1][1].get(key)
        ),
        "rounding_redirect": any(300 <= x[0]["status"] < 400 for x in zero),
    })
    zones = []
    for zone, selected in zone_candidates(features):
        result = zone_check(directory, zone, selected)
        zones.append(result)
        if result["result"] != "matched":
            write_json(directory / "zones.json", zones)
            return 1
    write_json(directory / "zones.json", zones)
    write_json(directory / "spanish.json", span_counts(features))
    return 0


DECODER = json.JSONDecoder()


def skip_space(text, offset):
    while offset < len(text) and text[offset].isspace():
        offset += 1
    return offset


def members(text, opening):
    start = skip_space(text, opening + 1)
    while text[start] != "}":
        key, key_end = DECODER.raw_decode(text, start)
        value_start = skip_space(text, skip_space(text, key_end) + 1)
        _, value_end = DECODER.raw_decode(text, value_start)
        delimiter = skip_space(text, value_end)
        yield key, start, value_start, value_end, delimiter
        if text[delimiter] != ",":
            break
        start = skip_space(text, delimiter + 1)


def feature_texts(text):
    for key, _, start, _, _ in members(text, skip_space(text, 0)):
        if key != "features":
            continue
        cursor = skip_space(text, start + 1)
        while text[cursor] != "]":
            feature, end = DECODER.raw_decode(text, cursor)
            yield feature, text[cursor:end]
            delimiter = skip_space(text, end)
            if text[delimiter] != ",":
                break
            cursor = skip_space(text, delimiter + 1)
        return
    raise ValueError("feature collection has no features field")


def redact(text):
    pstart = next(start for key, _, start, _, _ in members(text, 0) if key == "properties")
    previous = None
    for key, start, _, _, delimiter in members(text, pstart):
        if key == "parameters":
            if text[delimiter] == ",":
                return text[:start] + text[skip_space(text, delimiter + 1):]
            if previous is not None:
                return text[:previous] + text[delimiter:]
            return text[:start] + text[delimiter:]
        previous = delimiter
    return text


def record(directory, fixtures):
    text = (directory / "body-01.json").read_bytes().decode("utf-8")
    features = sorted(feature_texts(text), key=lambda entry: len(entry[1].encode("utf-8")))
    categories = {
        "polygon.json": lambda feature: isinstance(feature["geometry"], dict)
        and feature["geometry"].get("type") in ("Polygon", "MultiPolygon"),
        "zone-only.json": lambda feature: feature["geometry"] is None,
        "update-with-references.json": lambda feature: feature["properties"]["messageType"] == "Update"
        and feature["properties"]["references"],
        "no-end.json": lambda feature: feature["properties"].get("ends") is None,
    }
    chosen = {}
    ids = set()
    fixtures.mkdir(parents=True, exist_ok=True)
    for name, matches in categories.items():
        for feature, raw in features:
            properties = feature["properties"]
            if (feature["id"] in ids or properties["status"] != "Actual" or properties["scope"] != "Public"
                    or not matches(feature)):
                continue
            redacted = redact(raw)
            properties.pop("parameters", None)
            if json.loads(redacted) != feature:
                raise ValueError("fixture changed beyond parameters")
            with (fixtures / name).open("x", encoding="utf-8", newline="") as handle:
                handle.write(redacted + "\n")
            chosen[name] = feature["id"]
            ids.add(feature["id"])
            break
    write_json(directory / "fixtures.json", chosen)
    print(f"fixtures={len(chosen)} omitted={len(categories)-len(chosen)}")
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--continue-live", action="store_true")
    mode.add_argument("--record", type=Path)
    args = parser.parse_args()
    output = args.directory.resolve()
    if output.is_relative_to(Path(__file__).resolve().parents[1]):
        parser.error("choose a directory outside the repository")
    try:
        if args.record:
            return record(output, args.record)
        return live(output) if args.continue_live else active(output)
    except (OSError, ValueError, KeyError, TypeError, Refused):
        return 1


if __name__ == "__main__":
    sys.exit(main())
