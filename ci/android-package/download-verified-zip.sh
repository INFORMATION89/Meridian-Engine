#!/usr/bin/env bash
# Download an immutable byte source before inspecting or extracting the Meridian AARs.
set -euo pipefail
: "${GH_REPO:?Requires the GitHub repository}"
dir="${1:?Pass the destination directory}"
mkdir -p "$dir"
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT

verify() {
  local file="$1" digest="$2"
  [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "Package checksum is unavailable" >&2; exit 1; }
  local actual
  actual="$(sha256sum "$file")"
  [[ "${actual%% *}" == "${digest#sha256:}" ]] || { echo "Package checksum mismatch" >&2; exit 1; }
}

if [[ -n "${RELEASE_TAG:-}" && -z "${DEV_PACKAGE_RUN:-}" ]]; then
  [[ "$RELEASE_TAG" =~ ^v[0-9][0-9A-Za-z.+-]*$ ]] || { echo "Invalid draft release tag" >&2; exit 1; }
  id="$(gh release view "$RELEASE_TAG" --json isDraft,databaseId --jq 'select(.isDraft) | .databaseId')"
  [[ "$id" =~ ^[0-9]+$ ]] || { echo "Expected an existing draft release" >&2; exit 1; }
  name="meridian-android-$RELEASE_TAG.zip"
  gh api "repos/$GH_REPO/releases/$id" > "$scratch/release.json"
  jq -e '.draft' "$scratch/release.json" >/dev/null
  digest="$(jq -er --arg name "$name" '.assets[] | select(.name == $name) | .digest' "$scratch/release.json")"
  gh release download "$RELEASE_TAG" --pattern "$name" --dir "$dir"
  verify "$dir/$name" "$digest"
elif [[ -z "${RELEASE_TAG:-}" && "${DEV_PACKAGE_RUN:-}" =~ ^[0-9]+$ ]]; then
  run="repos/$GH_REPO/actions/runs/$DEV_PACKAGE_RUN"
  gh api "$run" | jq -e --arg repo "$GH_REPO"     '.event == "workflow_dispatch" and .conclusion == "success" and .path == ".github/workflows/android-package.yml" and .head_repository.full_name == $repo' >/dev/null
  gh api "$run/artifacts?name=meridian-android-zip" > "$scratch/artifacts.json"
  filter='.artifacts[] | select(.name == "meridian-android-zip" and .expired == false)'
  id="$(jq -er "$filter | .id" "$scratch/artifacts.json")"
  [[ "$id" =~ ^[0-9]+$ ]] || { echo "Expected a single package artifact" >&2; exit 1; }
  digest="$(jq -er "$filter | .digest" "$scratch/artifacts.json")"
  gh api "repos/$GH_REPO/actions/artifacts/$id/zip" > "$scratch/artifact.zip"
  verify "$scratch/artifact.zip" "$digest"
  python3 - "$scratch/artifact.zip" "$dir" <<'PYTHON'
import re
import shutil
import sys
from pathlib import Path
from zipfile import ZipFile

with ZipFile(sys.argv[1]) as artifact:
    names = artifact.namelist()
    if len(names) != 1 or not re.fullmatch(r"meridian-android-dev-[0-9a-f]{40}\.zip", names[0]):
        raise SystemExit("Expected exactly one dev Android ZIP")
    target = Path(sys.argv[2], names[0])
    with artifact.open(names[0]) as source, target.open("xb") as output:
        shutil.copyfileobj(source, output)
PYTHON
else
  echo "Select exactly one draft release tag or dev package run" >&2
  exit 1
fi
