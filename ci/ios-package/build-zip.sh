#!/usr/bin/env bash
# Builds the Meridian iOS zip. Run from the repository root after assembleMeridianSharedReleaseXCFramework.
# Usage: ci/ios-package/build-zip.sh <version> <output-dir>
set -euo pipefail
version="${1:?version}"; out="${2:?output dir}"
name="meridian-ios-${version}"
stage="$(mktemp -d)/${name}"
mkdir -p "$stage" "$out"
out="$(cd "$out" && pwd)"
xcf=engine/build/XCFrameworks/release/MeridianShared.xcframework
[ -d "$xcf" ] || { echo "XCFramework not found: $xcf" >&2; exit 1; }
cp -R "$xcf" "$stage/"
cp LICENSE THIRD-PARTY-NOTICES.md "$stage/"
cp ci/ios-package/CREDITS.md ci/ios-package/README.txt "$stage/"
(cd "$(dirname "$stage")" && zip -qry "$out/${name}.zip" "$name")
unzip -l "$out/${name}.zip"
ls -l "$out/${name}.zip"
