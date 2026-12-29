#!/usr/bin/env bash
# Called by both tag packagers. The workflow jobs share a concurrency group per tag.
set -euo pipefail
: "${VERSION:?Requires the existing version tag}"
: "${GH_REPO:?Requires the GitHub repository}"
zip="${1:?Pass the ZIP from this workflow run}"
name="${zip##*/}"
case "$name" in
  "meridian-android-$VERSION.zip"|"meridian-ios-$VERSION.zip") ;;
  *) echo "Unexpected ZIP name" >&2; exit 1 ;;
esac
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
if gh release view "$VERSION" --json databaseId,isDraft,body > "$scratch/release.json" 2>/dev/null; then
  jq -e '.isDraft' "$scratch/release.json" >/dev/null || { echo "Version release is already public" >&2; exit 1; }
else
  gh release create "$VERSION" --draft --verify-tag --title "Meridian $VERSION (experimental)" --notes-file ci/android-package/RELEASE-NOTES.md
  gh release view "$VERSION" --json databaseId,isDraft,body > "$scratch/release.json"
fi

gh release upload "$VERSION" "$zip" --clobber
release_id="$(jq -er '.databaseId' "$scratch/release.json")"
gh api "repos/$GH_REPO/releases/$release_id" > "$scratch/assets.json"
asset_digest="$(jq -er --arg name "$name" '.assets[] | select(.name == $name) | .digest' "$scratch/assets.json")"
local_digest="sha256:$(sha256sum "$zip" | cut -d ' ' -f 1)"
[[ "$asset_digest" == "$local_digest" ]] || { echo "Uploaded ZIP digest mismatch" >&2; exit 1; }
gh api --method POST "repos/$GH_REPO/releases/generate-notes" -f tag_name="$VERSION" --jq .body > "$scratch/changes.md"

python3 - "$VERSION" "$scratch" <<'PYTHON'
import json
import re
from pathlib import Path
from string import Template
import sys

version = sys.argv[1]
scratch = Path(sys.argv[2])
assets = json.loads((scratch / "assets.json").read_text())["assets"]
old = json.loads((scratch / "release.json").read_text())["body"] or ""
checksums = []
for platform in ("android", "ios"):
    name = f"meridian-{platform}-{version}.zip"
    digest = next((asset.get("digest") for asset in assets if asset["name"] == name), None)
    if digest and re.fullmatch(r"sha256:[0-9a-f]{64}", digest):
        checksums.append(f"- `{name}` — SHA-256 `{digest.split(':', 1)[1]}`")
    else:
        checksums.append(f"- `{name}` — awaiting a verified upload.")
template = Template(Path("ci/android-package/RELEASE-NOTES.md").read_text())
notes = template.substitute(
    version=version,
    changes=(scratch / "changes.md").read_text().strip(),
    checksums="\n".join(checksums),
)
# Keep public API notes and verification evidence that an owner added using the draft editor.
for section in ("Public API", "Verification"):
    heading = f"## {section}\n"
    if old.startswith(f"# Meridian {version}\n") and heading in old:
        previous = old.split(heading, 1)[1].split("\n## ", 1)[0]
        current = notes.split(heading, 1)[1].split("\n## ", 1)[0]
        notes = notes.replace(heading + current, heading + previous, 1)
(scratch / "notes.md").write_text(notes)
PYTHON
gh release edit "$VERSION" --draft --notes-file "$scratch/notes.md"
