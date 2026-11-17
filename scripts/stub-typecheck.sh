#!/usr/bin/env bash
# Type-checks the Android adapter files against HAND-WRITTEN stubs (scripts/stub-typecheck/*.kt) of the Android,
# AndroidX DocumentFile and Room signatures they use. This is NOT Android compilation: the stubs reflect my
# understanding of the SDK and could mask a wrong assumption. Real validation is ./gradlew assembleDebug.
# Compose screens, ViewModels, MobileCleanerApp and the other Android-dependent files are not covered.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
GRADLE_BIN="$(readlink -f "$(command -v gradle)")"
LIB="${GRADLE_LIB:-$(dirname "$GRADLE_BIN")/../lib}"
OUT="${OUT:-$ROOT/build/stub-typecheck}"
jar() { ls "$LIB"/$1 | head -n1; }
CP="$(jar 'kotlin-compiler-embeddable-*.jar'):$(jar 'kotlin-stdlib-2*.jar'):$(jar 'kotlin-script-runtime-*.jar'):$(jar 'kotlin-reflect-*.jar'):$(jar 'kotlin-daemon-embeddable-*.jar'):$(jar 'trove4j-*.jar'):$(jar 'annotations-*.jar'):$(jar 'kotlinx-coroutines-core-jvm-*.jar')"
RUN="$(jar 'kotlin-stdlib-2*.jar'):$(jar 'kotlinx-coroutines-core-jvm-*.jar')"
M="$ROOT/app/src/main/java/com/patronhubdevs/mobilecleaner"
mapfile -t PURE < <(grep -rLE '^import (android|androidx)\.' --include='*.kt' "$ROOT/app/src/main")
EXTRA=("$M/storage/SafSupport.kt" "$M/permissions/PermissionStateProviderImpl.kt" "$M/storage/FileSourceProviderImpl.kt" \
  "$M/storage/SafEnumerator.kt" "$M/storage/DocumentFileNode.kt" "$M/storage/MediaStoreEnumerator.kt" \
  "$M/cleaner/AndroidFileDeleter.kt" "$M/duplicates/ContentHasherImpl.kt" "$M/data/Repositories.kt" "$M/data/db/Database.kt")
rm -rf "$OUT"; mkdir -p "$OUT"
java -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -cp "$RUN" -d "$OUT" -nowarn \
  "$ROOT"/scripts/stub-typecheck/*.kt "${PURE[@]}" "${EXTRA[@]}"
echo "stub type-check OK (not an Android compile)"
