"""Run the packaged Mexico City smoke check and report only allowlisted output."""

import os
from pathlib import Path
import re
import subprocess
import sys


EXAMPLE = Path("meridian-cli/src/test/resources/examples/name-mexico-city.txt")
PLACE = "Mexico City, Mexico"
ZONE = "America/Mexico_City"
FIXTURE_NOTICE = "Note: built-in sample data, not a real forecast."
# Exact CLI sentences only. Never forward raw stderr, source responses or candidate rows.
CLI_ERRORS = {
    'No place found called "Mexico City". Check the spelling or give a latitude and longitude.',
    '"Mexico City" matches several places. Add the country or give a latitude and longitude:',
    "Could not look up the place name. Check your internet connection or give a latitude and longitude.",
    "The place search reached its free request limit. Try again in a few minutes.",
    "Open-Meteo's free request limit was reached. Try again in a few minutes.",
    "Open-Meteo did not answer in time.",
    "Could not reach Open-Meteo. Check your internet connection.",
    "Open-Meteo is not available right now.",
    "Open-Meteo refused the request.",
    "Open-Meteo sent data that Meridian could not use.",
    "Something went wrong inside Meridian.",
    "Meridian hit an unexpected problem and stopped.",
    "Some of the data is missing, so this forecast is incomplete.",
}


def run(launcher, *args):
    try:
        result = subprocess.run([launcher, *args], capture_output=True, timeout=120)
    except subprocess.TimeoutExpired:
        raise SystemExit(f"{args[0]}: timed out") from None
    except OSError:
        raise SystemExit(f"{args[0]}: packaged launcher could not start") from None
    print(f"{args[0]} exit code: {result.returncode}", flush=True)
    if result.returncode != 0:
        for line in result.stderr.decode("utf-8", errors="replace").splitlines():
            if line in CLI_ERRORS:
                print(f"CLI error: {line}", flush=True)
                break
        raise SystemExit(1)
    return result.stdout.decode("utf-8", errors="replace").splitlines()


def main():
    fixture = EXAMPLE.read_text(encoding="utf-8").splitlines()
    launcher = os.path.abspath(sys.argv[1])
    version = run(launcher, "--version")
    if not version or not re.fullmatch(r"meridian [0-9]+\.[0-9]+\.[0-9]+", version[0]):
        raise SystemExit("Expected Meridian version was absent")
    print(version[0])

    output = run(launcher, "forecast", "Mexico City")
    place_matches = bool(output and output[0].startswith(f"{PLACE} ("))
    zone_matches = len(output) > 1 and output[1].startswith(f"Time zone {ZONE}, fetched ")
    print(f"Resolved place: {PLACE if place_matches else 'expected place absent'}")
    print(f"Time zone: {ZONE if zone_matches else 'expected zone absent'}")

    views = []
    if any(re.fullmatch(r"Now \([0-9]{2}:[0-9]{2}\)", line) for line in output):
        views.append("Now")
    views.extend(view for view in ("Hourly", "Daily") if view in output)
    print(f"Views: {', '.join(views) or 'none'}")

    credits = fixture[-2:]
    credits_match = output[-2:] == credits
    print("Credits: " + ("GeoNames and Open-Meteo (CC BY 4.0)" if credits_match else "expected credits absent"))
    fixture_notice = FIXTURE_NOTICE in output
    print(f"Fixture notice: {'present' if fixture_notice else 'absent'}")

    if not (place_matches and zone_matches and views == ["Now", "Hourly", "Daily"] and credits_match):
        raise SystemExit("Live forecast structure differs from the recorded Mexico City example")
    if fixture_notice:
        raise SystemExit("Forecast used built-in fixture data")


if __name__ == "__main__":
    main()
