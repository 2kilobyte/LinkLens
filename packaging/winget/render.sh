#!/usr/bin/env bash
# Render the winget manifests for one release.
# Usage: render.sh <version> <installer-url> <sha256> <release-date YYYY-MM-DD> <release-notes-url> <out-dir>
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
v="$1"; url="$2"; sha="$(echo "$3" | tr 'a-f' 'A-F')"; date="$4"; notes="$5"; out="$6/manifests/t/TimelineSoft/LinkLens/$v"
mkdir -p "$out"
for f in "$here"/templates/*.yaml; do
  sed -e "s|__VERSION__|$v|g" -e "s|__URL__|$url|g" -e "s|__SHA256__|$sha|g" -e "s|__DATE__|$date|g" -e "s|__NOTES__|$notes|g" "$f" > "$out/$(basename "$f")"
done
echo "$out"
