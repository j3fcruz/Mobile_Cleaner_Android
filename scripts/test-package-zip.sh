#!/usr/bin/env bash
# Packaging regression test (audit F-02):
#   1. generate the source ZIP  2. extract it to a temp dir  3. run `sha256sum -c SOURCE-MANIFEST.sha256`
#   4. require exit code 0      5. check the outer ZIP checksum independently
#   6. tamper with an extracted file and require the check to FAIL (proves the check is meaningful).
# Runs on a copy of the project, so the real tree and handoff folder are untouched.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
mkdir -p "$T/src" "$T/out" "$T/extract"
base="$(basename "$ROOT")"
cp -a "$ROOT" "$T/src/$base"
rm -f "$T/src/$base/SOURCE-MANIFEST.sha256"
"$T/src/$base/scripts/package-zip.sh" "$T/out" > "$T/log.txt"
zip="$(ls "$T"/out/*-source.zip)"
( cd "$T/out" && sha256sum -c "$(basename "$zip").sha256" >/dev/null ) || { echo "FAIL: outer ZIP checksum" >&2; exit 1; }
unzip -q "$zip" -d "$T/extract"
cd "$T/extract/$base"
sha256sum -c SOURCE-MANIFEST.sha256 >/dev/null || { echo "FAIL: sha256sum -c exit != 0" >&2; exit 1; }
grep -q ' SOURCE-MANIFEST.sha256$' SOURCE-MANIFEST.sha256 && { echo "FAIL: manifest lists itself" >&2; exit 1; }
n_manifest=$(wc -l < SOURCE-MANIFEST.sha256)
n_files=$(find . -type f ! -name SOURCE-MANIFEST.sha256 | wc -l)
[[ "$n_manifest" -eq "$n_files" ]] || { echo "FAIL: manifest lists $n_manifest files, ZIP has $n_files" >&2; exit 1; }
# a second run with the same version must refuse to overwrite
if "$T/src/$base/scripts/package-zip.sh" "$T/out" >/dev/null 2>&1; then echo "FAIL: overwrote existing ZIP" >&2; exit 1; fi
# tamper detection
echo x >> version.properties
if sha256sum -c SOURCE-MANIFEST.sha256 >/dev/null 2>&1; then echo "FAIL: tampering not detected" >&2; exit 1; fi
echo "package-zip test OK ($n_files files verified, outer checksum OK, tamper detected)"
