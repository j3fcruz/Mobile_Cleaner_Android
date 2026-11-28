#!/usr/bin/env bash
# Builds the versioned source ZIP, its integrity manifest and an independent outer checksum.
#   name: PatronHubDevsMobileCleaner-v<VERSION_NAME>-b<VERSION_CODE>-source.zip
# <VERSION_CODE> is the "Build number" shown in the app under Settings -> About.
# Bump VERSION_CODE in version.properties before every delivery. Refuses to overwrite an existing ZIP of the same version.
#
# Integrity model (two independent layers):
#   1. <zip>.sha256            - SHA-256 of the whole ZIP (verify BEFORE extracting).
#   2. SOURCE-MANIFEST.sha256  - per-file SHA-256 inside the ZIP (verify AFTER extracting).
#      It never lists itself: the file list is taken first, filtered, hashed into a temp file and moved into place.
# The script extracts the finished ZIP into a temp dir and runs `sha256sum -c` on it; any failure aborts with no ZIP left behind.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:-$ROOT/../handoff}"
MANIFEST="SOURCE-MANIFEST.sha256"
name="$(sed -n 's/^VERSION_NAME=//p' "$ROOT/version.properties" | tr -d '[:space:]')"
code="$(sed -n 's/^VERSION_CODE=//p' "$ROOT/version.properties" | tr -d '[:space:]')"
[[ -n "$name" && "$code" =~ ^[1-9][0-9]*$ ]] || { echo "bad version.properties" >&2; exit 1; }
zip_name="PatronHubDevsMobileCleaner-v${name}-b${code}-source.zip"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
[[ ! -e "$OUT/$zip_name" ]] || { echo "$zip_name already exists: bump VERSION_CODE" >&2; exit 1; }

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cd "$ROOT"

# One file list drives both the manifest and the ZIP, so they cannot disagree.
# Excluded: build outputs, Gradle caches, machine-local files, IDE files, and the manifest (+ its temp file) itself.
list_files() {
  find . -type f \
    ! -path '*/build/*' ! -path '*/.gradle/*' ! -path '*/.idea/*' ! -path '*/.git/*' \
    ! -name 'local.properties' ! -name '*.iml' \
    ! -name "$MANIFEST" ! -name ".${MANIFEST}.*.tmp" \
    | sed 's|^\./||' | LC_ALL=C sort
}
list_files > "$work/files.txt"
[[ -s "$work/files.txt" ]] || { echo "no files to package" >&2; exit 1; }

# Manifest: hash into a temp file in the same directory, then atomically replace.
tmp_manifest="$(mktemp "$ROOT/.${MANIFEST}.XXXXXX.tmp")"
trap 'rm -rf "$work" "$tmp_manifest"' EXIT
xargs -d '\n' sha256sum < "$work/files.txt" > "$tmp_manifest"
mv -f "$tmp_manifest" "$ROOT/$MANIFEST"

# ZIP: manifest + exactly the listed files, stored under the project folder name.
base="$(basename "$ROOT")"
stage="$work/stage"; mkdir -p "$stage"
ln -s "$ROOT" "$stage/$base"
tmp_zip="$work/$zip_name"
{ cat "$work/files.txt"; echo "$MANIFEST"; } | sed "s|^|$base/|" | LC_ALL=C sort | (cd "$stage" && zip -q -X "$tmp_zip" -@)

# Self-check: extract the ZIP and require `sha256sum -c` to succeed, and that the manifest does not list itself.
mkdir -p "$work/check"
unzip -q "$tmp_zip" -d "$work/check"
( cd "$work/check/$base" \
  && ! grep -q " ${MANIFEST}\$" "$MANIFEST" \
  && sha256sum --quiet -c "$MANIFEST" ) || { echo "self-check FAILED: manifest does not verify; no ZIP written" >&2; exit 1; }

mv "$tmp_zip" "$OUT/$zip_name"
( cd "$OUT" && sha256sum "$zip_name" > "$zip_name.sha256" && sha256sum --quiet -c "$zip_name.sha256" && cat "$zip_name.sha256" )
echo "files: $(wc -l < "$work/files.txt") + $MANIFEST; self-check OK"
