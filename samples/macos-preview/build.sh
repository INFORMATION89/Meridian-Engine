#!/bin/bash
set -euo pipefail

if [[ $# != 3 ]]; then
  echo "Usage: bash $0 <packaged-meridian.app> <CLI-version> <output-directory>" >&2
  exit 2
fi

sample_dir=$(cd -- "$(dirname -- "$0")" && pwd)
repo_dir=$(cd -- "$sample_dir/../.." && pwd)
cli=$(cd -- "$(dirname -- "$1")" && pwd)/$(basename -- "$1")
version=$2
mkdir -p "$3"
out=$(cd -- "$3" && pwd)
name="Meridian Desktop Preview.app"
[[ ! -e "$out/$name" ]] || { echo "Choose an output directory without an existing preview." >&2; exit 2; }
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "Supply the packaged CLI version." >&2; exit 2; }
[[ -x "$cli/Contents/MacOS/meridian" ]] || { echo "The packaged CLI launcher is missing." >&2; exit 2; }
codesign --verify --deep --strict "$cli"
staging=$(mktemp -d "$out/.meridian-preview.XXXXXX")
trap 'rm -rf "$staging"' EXIT
app="$staging/$name"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Helpers" "$app/Contents/Resources"
ditto "$cli" "$app/Contents/Helpers/meridian.app"
ditto "$repo_dir/LICENSE" "$app/Contents/Resources/LICENSE"
ditto "$repo_dir/THIRD-PARTY-NOTICES.md" "$app/Contents/Resources/THIRD-PARTY-NOTICES.md"
cat > "$app/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "https://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleIdentifier</key><string>io.meridian.desktop-preview</string>
  <key>CFBundleName</key><string>Meridian Desktop Preview</string>
  <key>CFBundleExecutable</key><string>MeridianDesktopPreview</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleShortVersionString</key><string>0.1.0</string>
  <key>CFBundleVersion</key><string>1</string>
  <key>LSMinimumSystemVersion</key><string>13.0</string>
  <key>LSUIElement</key><true/>
  <key>MeridianCLIVersion</key><string>$version</string>
</dict>
</plist>
PLIST
sdk=$(xcrun --sdk macosx --show-sdk-path)
xcrun swiftc -swift-version 6 -O -parse-as-library -sdk "$sdk" -target "$(uname -m)-apple-macosx13.0" \
  -module-cache-path "$staging/modules" \
  "$sample_dir"/{Forecast,Formatting,CommandRunner,PreviewModel,Panel,PreviewApp}.swift \
  -o "$app/Contents/MacOS/MeridianDesktopPreview"
codesign --force --sign - "$app"
codesign --verify --deep --strict "$app"
mv "$app" "$out/$name"
echo "$out/$name"
