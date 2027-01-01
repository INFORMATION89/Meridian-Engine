#!/usr/bin/env python3
"""Inspects the Meridian Android zip. Standard library only, offline, read-only.

Usage: python3 ci/android-package/inspect.py <zip> <lockfile>

<lockfile> is samples/android-app/gradle-aar.lockfile: the modules an app that uses the AARs
ships (releaseRuntimeClasspath). Gradle's strict locking keeps it true to the build.
"""

import io
import re
import sys
import zipfile
from pathlib import Path

ALLOWED_AAR_ENTRIES = {
    "AndroidManifest.xml",
    "R.txt",
    "classes.jar",
    "META-INF/com/android/build/gradle/aar-metadata.properties",
}
ALLOWED_PACKAGES = ("io/meridian/", "META-INF/")
ALLOWED_HOSTS = {
    "air-quality-api.open-meteo.com",
    "api.open-meteo.com",
    "geocoding-api.open-meteo.com",
    "open-meteo.com",
    "www.geonames.org",
    "smn.conagua.gob.mx",
    "atmosphere.copernicus.eu",  # attribution link for air quality
    "ads.atmosphere.copernicus.eu",  # licence link for air quality
    "api.weather.gov",
    "www.weather.gov",
    "dataservice.accuweather.com",  # optional bring-your-own-key source (AW1)
    "www.accuweather.com",  # attribution link AccuWeather's terms require
    "developer.accuweather.com",  # terms-of-use link in the attribution
    "creativecommons.org",
    "github.com",  # the project address in the User-Agent header
    "www.w3.org",  # XML namespace in the fixture feed
}
SECRET = re.compile(
    rb"-----BEGIN [A-Z ]*PRIVATE KEY|AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z_-]{35}|gh[pousr]_[0-9A-Za-z]{36}"
    rb"|(?i:api[_-]?key|client[_-]?secret|password)\s*[=:]"
)
URL_HOST = re.compile(rb"https?://([A-Za-z0-9.-]+)")
CREDITS = (
    "Weather data by Open-Meteo.com",
    "Location data based on GeoNames",
    "Contains modified Copernicus Atmosphere Monitoring Service information",
    "Servicio Meteorológico Nacional (SMN), CC BY 4.0",
    "Alerts: US National Weather Service, public domain",
)

errors: list[str] = []


def check(ok: bool, message: str) -> None:
    if not ok:
        errors.append(message)


def scan(name: str, data: bytes) -> None:
    check(not SECRET.search(data), f"{name}: looks like it holds a credential")
    for host in {h.decode() for h in URL_HOST.findall(data)}:
        check(host in ALLOWED_HOSTS or host.endswith(".invalid"), f"{name}: unexpected address {host}")


def inspect_aar(name: str, data: bytes) -> None:
    with zipfile.ZipFile(io.BytesIO(data)) as aar:
        files = [e for e in aar.namelist() if not e.endswith("/")]
        check(not set(files) - ALLOWED_AAR_ENTRIES, f"{name}: unexpected entries {sorted(set(files) - ALLOWED_AAR_ENTRIES)}")
        check("classes.jar" in files and "AndroidManifest.xml" in files, f"{name}: missing classes.jar or manifest")
        manifest = aar.read("AndroidManifest.xml").decode()
        permissions = re.findall(r'<uses-permission[^>]*android:name="([^"]+)"', manifest)
        # The engine makes the requests, so it alone asks for the network. Nothing else is allowed.
        allowed = ["android.permission.INTERNET"] if name.startswith("meridian-engine") else []
        check(permissions == allowed and manifest.count("<uses-permission") == len(allowed), f"{name}: permissions {permissions}, expected {allowed}")
        for element in ("<application", "<activity", "<service", "<receiver", "<provider"):
            check(element not in manifest, f"{name}: manifest declares {element.strip('<')}")
        jar_bytes = aar.read("classes.jar")
    with zipfile.ZipFile(io.BytesIO(jar_bytes)) as jar:
        classes = [e for e in jar.namelist() if not e.endswith("/")]
        outside = [e for e in classes if not e.startswith(ALLOWED_PACKAGES)]
        check(not outside, f"{name}: files outside io/meridian {outside[:5]}")
        tests = [e for e in classes if re.search(r"Tests?(\$.*)?\.class$|^org/junit/", e)]
        check(not tests, f"{name}: test classes {tests[:5]}")
        for entry in classes:
            scan(f"{name}!{entry}", jar.read(entry))
    print(f"  {name}: {len(data):,} bytes, {sum(e.endswith('.class') for e in classes)} classes")


def shipped_modules(lockfile: Path) -> set[str]:
    modules = set()
    for line in lockfile.read_text().splitlines():
        coordinate, _, configurations = line.partition("=")
        if "releaseRuntimeClasspath" not in configurations.split(","):
            continue
        group, artifact, version = coordinate.split(":")
        if not artifact.endswith("-bom"):  # a version list, no code
            modules.add((group, artifact, version))
    # "-jvm" and "-android" variants are the same module as their base artifact when both resolve.
    result = set()
    for group, artifact, version in modules:
        base = re.sub(r"-(jvm|android)$", "", artifact)
        if base != artifact and (group, base, version) in modules:
            continue
        result.add(f"{group}:{artifact}:{version}")
    return result


def main() -> int:
    zip_path, lockfile = Path(sys.argv[1]), Path(sys.argv[2])
    root = zip_path.stem
    version = root.removeprefix("meridian-android-")
    expected = {
        f"{root}/{name}"
        for name in (
            f"meridian-engine-{version}.aar",
            f"meridian-storage-sqlite-{version}.aar",
            "LICENSE",
            "THIRD-PARTY-NOTICES.md",
            "CREDITS.md",
            "README.txt",
        )
    }
    print(f"{zip_path.name}: {zip_path.stat().st_size:,} bytes")
    with zipfile.ZipFile(zip_path) as package:
        files = {e for e in package.namelist() if not e.endswith("/")}
        check(files == expected, f"zip files differ: extra {sorted(files - expected)}, missing {sorted(expected - files)}")
        if errors:
            return report()
        for entry in sorted(files):
            data = package.read(entry)
            if entry.endswith(".aar"):
                inspect_aar(entry.split("/")[1], data)
        licence = package.read(f"{root}/LICENSE").decode()
        check("Apache License" in licence and "Version 2.0" in licence, "LICENSE is not Apache 2.0")
        credits = package.read(f"{root}/CREDITS.md").decode()
        for credit in CREDITS:
            check(credit in credits, f"CREDITS.md lacks: {credit}")
        notices = package.read(f"{root}/THIRD-PARTY-NOTICES.md").decode()

    section = notices.partition("**Android (")[2].partition("**iOS (")[0]
    listed = set(re.findall(r"`([\w.-]+:[\w.-]+:[\w.-]+)`", section))
    shipped = shipped_modules(lockfile)
    check(bool(shipped), f"no releaseRuntimeClasspath modules in {lockfile}")
    check(not shipped - listed, f"THIRD-PARTY-NOTICES.md (Android) lacks: {sorted(shipped - listed)}")
    check(not listed - shipped, f"THIRD-PARTY-NOTICES.md (Android) lists modules an app does not get: {sorted(listed - shipped)}")
    print(f"  modules an app ships: {len(shipped)}, listed in THIRD-PARTY-NOTICES.md: {len(listed)}")
    return report()


def report() -> int:
    for error in errors:
        print(f"ERROR: {error}", file=sys.stderr)
    print("FAILED" if errors else "OK")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
