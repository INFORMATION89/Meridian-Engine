#!/usr/bin/env bash
# Builds the Meridian Android library zip. Run from the repository root after the AARs are built.
# Usage: ci/android-package/build-zip.sh <version> <output-dir>
set -euo pipefail
version="${1:?version}"; out="${2:?output dir}"
name="meridian-android-${version}"
stage="$(mktemp -d)/${name}"
mkdir -p "$stage" "$out"
out="$(cd "$out" && pwd)"
engine="$(find engine/build/outputs/aar -name '*.aar' | head -n1)"
storage="$(find meridian-storage-sqlite/build/outputs/aar -name '*.aar' | head -n1)"
[ -n "$engine" ] && [ -n "$storage" ] || { echo "AAR files not found" >&2; exit 1; }
cp "$engine" "$stage/meridian-engine-${version}.aar"
cp "$storage" "$stage/meridian-storage-sqlite-${version}.aar"
cp LICENSE THIRD-PARTY-NOTICES.md "$stage/"
cp ci/android-package/CREDITS.md ci/android-package/README.txt "$stage/"
(cd "$(dirname "$stage")" && zip -qr "$out/${name}.zip" "$name")
unzip -l "$out/${name}.zip"
