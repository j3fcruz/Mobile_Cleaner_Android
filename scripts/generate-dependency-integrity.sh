#!/usr/bin/env bash
# Generates gradle/verification-metadata.xml (artifact checksums) and app/gradle.lockfile from REAL Gradle resolution.
# Audit F-04. Run on a machine that can reach Gradle/Google/Maven (the audit sandbox cannot), then REVIEW and commit both files.
# Nothing here is hand-written: if resolution fails, no file is produced.
set -euo pipefail
cd "$(dirname "$0")/.."
TASKS=(testDebugUnitTest lintDebug assembleDebug assembleRelease assembleDebugAndroidTest)

echo "== 1/2 verification metadata (sha256) =="
./gradlew --write-verification-metadata sha256 "${TASKS[@]}"

echo "== 2/2 dependency lockfiles =="
./gradlew "${TASKS[@]}" --write-locks

echo
echo "Review before committing:"
ls -l gradle/verification-metadata.xml app/gradle.lockfile
echo "Re-run './gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease' afterwards; Gradle now verifies every checksum."
echo "Optional hardening once stable: set dependencyLocking { lockMode = LockMode.STRICT } in app/build.gradle.kts."
