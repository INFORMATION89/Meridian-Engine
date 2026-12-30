#!/bin/bash
set -euo pipefail
sample_dir=$(cd -- "$(dirname -- "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
sdk=$(xcrun --sdk macosx --show-sdk-path)
xcrun swiftc -swift-version 6 -parse-as-library -sdk "$sdk" -target "$(uname -m)-apple-macosx13.0" \
  -module-cache-path "$work/modules" "$sample_dir"/{Forecast,Formatting,CommandRunner,PreviewModel,Tests}.swift -o "$work/test-preview"
"$work/test-preview" "$sample_dir/../../meridian-cli/src/test/resources/examples"
xcrun swiftc -swift-version 6 -parse-as-library -sdk "$sdk" -target "$(uname -m)-apple-macosx13.0" \
  -module-cache-path "$work/modules" -typecheck "$sample_dir"/{Forecast,Formatting,CommandRunner,PreviewModel,Panel,PreviewApp}.swift
