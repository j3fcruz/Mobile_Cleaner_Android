#!/usr/bin/env bash
# Offline verification of the Android-free core (domain, security, scanner, cleaner, duplicates,
# storage logic, selection, permission policy, deletion controller) and its unit tests.
#
# It needs no Android SDK and no network: it reuses the Kotlin 2.x compiler, kotlinx-coroutines
# and JUnit 4 that ship inside a Gradle distribution. Every source file that imports
# android.* / androidx.* is excluded, so this script proves ONLY the pure-JVM subset.
# The full build (`./gradlew testDebugUnitTest assembleDebug`) is still required for the rest.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
GRADLE_BIN="$(readlink -f "$(command -v gradle)")"
LIB="${GRADLE_LIB:-$(dirname "$GRADLE_BIN")/../lib}"
OUT="${OUT:-$ROOT/build/verify-core}"

jar() { ls "$LIB"/$1 | head -n1; }
COMPILER_CP="$(jar 'kotlin-compiler-embeddable-*.jar'):$(jar 'kotlin-stdlib-2*.jar'):$(jar 'kotlin-script-runtime-*.jar'):$(jar 'kotlin-reflect-*.jar'):$(jar 'kotlin-daemon-embeddable-*.jar'):$(jar 'trove4j-*.jar'):$(jar 'annotations-*.jar'):$(jar 'kotlinx-coroutines-core-jvm-*.jar')"
RUN_CP="$(jar 'kotlin-stdlib-2*.jar'):$(jar 'kotlinx-coroutines-core-jvm-*.jar'):$(jar 'junit-4*.jar'):$(jar 'hamcrest-core-*.jar')"

rm -rf "$OUT" && mkdir -p "$OUT/classes"

mapfile -t SOURCES < <(grep -rLE '^import (android|androidx)\.' --include='*.kt' "$ROOT/app/src/main" "$ROOT/app/src/test")
echo "Compiling ${#SOURCES[@]} Android-free source files..."

java -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -cp "$RUN_CP" -d "$OUT/classes" -nowarn "${SOURCES[@]}"

mapfile -t TESTS < <(cd "$OUT/classes" && find . -name '*Test.class' ! -name '*$*' | sed 's|^\./||; s|\.class$||; s|/|.|g' | sort)
echo "Running ${#TESTS[@]} test classes..."
java -cp "$OUT/classes:$RUN_CP" org.junit.runner.JUnitCore "${TESTS[@]}"
