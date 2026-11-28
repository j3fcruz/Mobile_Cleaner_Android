# Audit Remediation Report — PatronHubDevs Mobile Cleaner 1.0.1 (build 3)

Specification: Phase 1 Android / Gradle Enterprise Audit, 2026-11-17 (`PHASE1-AUDIT.md`, same folder).
Status vocabulary: **FIXED** = implemented and verified at the level stated; **PARTIALLY FIXED**; **BLOCKED** = cannot be done in this environment; **NOT IMPLEMENTED**.
"Verified" below means executed in the sandbox on the JVM. **Nothing in this report is an Android compile, lint, APK, emulator or device result.**

## Exact build status
| Command | Result |
|---|---|
| `./gradlew --version`, `projects`, `tasks`, `testDebugUnitTest`, `lintDebug`, `assembleDebug`, `assembleRelease`, `dependencies` | **All attempted; all exit 1.** `Unable to tunnel through proxy. Proxy returns "HTTP/1.1 403 Forbidden"` while downloading `gradle-8.11.1-bin.zip`. Full output: `build-attempts.txt` |
| `scripts/verify-core.sh` | exit 0, **266 tests OK** (53 Android-free files; coroutines 1.6.4 harness, not the project's 1.9.0) |
| `scripts/test-package-zip.sh` | exit 0, 139 files verified, outer checksum OK, tamper detected |
| `scripts/stub-typecheck.sh` | exit 0 (hand-written stubs; not an Android compile) |
| `scripts/verify-room-migration.py` | exit 0, 16/16 on SQLite 3.53.1 |
| `.github/workflows/ci.yml` | YAML parses; **never executed** |
Evidence: `local-checks.txt`, `build-attempts.txt`. The only real Android build on record is the user's Windows run (3 `Modifier` errors, since fixed, not re-run).

## Finding-by-finding
| ID | Finding | Status | What was done / evidence | Remaining |
|---|---|---|---|---|
| F-01 | No real build evidence | **BLOCKED** | All 8 requested Gradle commands attempted, exact errors recorded (`build-attempts.txt`). CI workflow added so the first networked run produces the evidence | Run the commands (or CI) on a networked machine |
| F-02 | `SOURCE-MANIFEST.sha256` hashed itself | **FIXED** | `scripts/package-zip.sh`: single file list excludes the manifest, hashed into a temp file, atomically moved; the script extracts the finished ZIP and requires `sha256sum -c` to pass or no ZIP is written; independent `<zip>.sha256`; `BUILD-HANDOFF.md` §7 corrected. Regression test `scripts/test-package-zip.sh` (generate, extract, `sha256sum -c` exit 0, manifest does not list itself, count matches, no overwrite, tampering detected) | None known |
| F-03 | Wrapper unpinned | **FIXED** (CI part unexecuted) | `distributionSha256Sum=f397b287023acdba1e9f6fc5ea72d22dd63669d59ed4a289a29b1a76eee151c6`, matching gradle.org/release-checksums (read 2026-11-18). `gradle-wrapper.jar` SHA-256 `7d3a4ac4…6172` is the value Gradle lists for its 8.14–8.14.5 wrapper JARs, i.e. an official JAR (newer than the 8.11.1 distribution, valid). CI runs `gradle/actions/wrapper-validation@v4` and checks the property | The distribution zip itself could not be downloaded here, so the checksum was compared with the official page, not recomputed from the zip. CI validation not yet run |
| F-04 | No locking / verification / CI | **PARTIALLY FIXED** | CI added (JDK 21, Android SDK, tests, lint, debug+release, dependency review on PRs, wrapper validation). `dependencyLocking { lockAllConfigurations() }` enabled in `app/build.gradle.kts` (lenient until a lockfile exists). `scripts/generate-dependency-integrity.sh` produces both files from real resolution | **BLOCKED:** `verification-metadata.xml` and `app/gradle.lockfile` cannot be generated without Gradle resolution; none were fabricated. Actions are major-version pinned, not SHA pinned |
| F-05 | Over-broad temp classification | **FIXED** (JVM-verified) | `CleanerClassifier.tempVerdict`: known caches (`.thumbnails`, temp/partial extensions, `~` backups) -> `TEMP_FILE`; generic names (`cache`, `tmp`, `temp`, `caches`, `temporary`, `.cache`, ...) at any depth -> `TEMP_REVIEW`; look-alikes (`cached-notes`, `Template`) and unknown places -> not suggested. REVIEW is never pre-selected, excluded from "select all"/bulk selection and from reclaimable bytes (`CleanerScreen` disables the category checkbox); preview shows full path + reason (`FileLine(fullPath, reason)`, `DeletionHost`). `TempClassificationSafetyTest` is table-driven (16 cases incl. the 3 required: `Documents/Temp/Tax-2025.pdf` REVIEW, `Projects/cache/exports/data.zip` REVIEW, `DCIM/.thumbnails/image.jpg` cache) plus selection/preview tests | Compose rendering not compiled or seen on a device |
| F-06 | Monitor polling ignored lifecycle | **FIXED** (logic JVM-verified) | `MonitorPoller` runs only while auto-refresh is on AND the UI is STARTED; `MonitorScreen` maps `ON_START`/`ON_STOP` to it. `MonitorPollerTest` (7 tests) proves zero reads while stopped, immediate read on resume, no duplicate loops, cancellation | Compose lifecycle wiring uncompiled |
| F-07 | Swallowed errors, cancellation | **FIXED** (JVM-verified) | Typed `FailureReason` (adds `INVALID_URI`, `PROVIDER_ERROR`, `INTERNAL_ERROR`; provider errors keep only the exception type); `CancellationException` rethrown in executor, reconcile, verify/revalidate, platform deleters and controller; `failSafely` verifies per item. No `Log.` calls exist, so no paths reach logs. `DeletionFailureTests` covers permission, invalid URI, provider error, report text without paths, cancellation | None known |
| F-08 | Unbounded `createDeleteRequest` | **FIXED** (JVM-verified) | `ConsentChunker` (250 per request), sequential rounds, partial-success reporting, declined batch marks the rest NOT_ATTEMPTED, success only by verified absence. 5,000-item fake-consent test asserts `chunker.rounds(5000)` rounds | 250 is a conservative choice, not a measured Binder limit; real devices untested |
| F-09 | Process death lost consent state | **FIXED** (JVM-verified) | `PendingDeletionStore` (atomic private no-backup file; codec rejects corrupt data) saved at confirm; `DeletionController.restorePending()` re-validates read-only, reports verified-gone, drops changed, and re-previews survivors requiring a **new** confirmation. Never deletes from restored state. `PendingRestorationTest` (13 tests). Behaviour when state is unrecoverable: discarded, nothing offered, nothing deleted (documented in `BUILD-HANDOFF.md` §5) | Used a file instead of `SavedStateHandle` on purpose (Bundle size limits with thousands of items). Not run on a device |
| F-10 | Stale hash-cache not tested | **FIXED** | `StaleHashCacheTest`: identical size/mtime + different content serves a stale scan hash, and uncached `DuplicateRevalidator` rejects it; revalidation reads every time; changed keeper rejects the group | None known |
| F-11 | Recursive own-cache traversal | **FIXED** (JVM-verified) | `CacheTree`: iterative, depth/entry bounded, symlinks never followed, link removed as a link only; `CacheTreeTest` incl. deeply nested tree, symlink loops, outside-base refusal | `CacheRepositoryImpl` integration uncompiled |
| F-12 | Implicit `ACTION_VIEW`, `*/*` fallback | **NOT IMPLEMENTED** | Not in the remediation scope; code unchanged (`Components.kt` `openWithSystemViewer`) | Low severity; hide "Open" for unknown MIME |
| F-13 | Obscure duplicate-callback assertion | **FIXED** | Replaced by `duplicateCallbackAfterCompletionDoesNotRunTheExecutorAgainAndKeepsTheSameReport` and `duplicateCallbackWhileVerifyingIsIgnored` (executor call counts + report identity) | None |
| F-14 | No release pipeline | **NOT IMPLEMENTED** (partial CI) | CI builds `assembleRelease` (unsigned, R8 on). No signing, mapping retention policy or crash reporting added (needs keystore decisions) | Out of scope for this pass |
| F-15 | Room schemas not exported | **BLOCKED** | Generated by the first real KSP run (`room.schemaLocation`) | Commit `app/schemas/` after first build |
| F-16 | Play policy items | **NOT IMPLEMENTED** | Requires a scoped policy review; no compliance is claimed | Permission declarations, Data-safety form |

## Other changes
Version 1.0.1 build 3 with a matching About changelog entry (enforced by `AboutTest`); README and `BUILD-HANDOFF.md` updated; permissions unchanged (no `INTERNET`, `MANAGE_EXTERNAL_STORAGE` or `QUERY_ALL_PACKAGES`).

## Remaining blockers (all require a networked machine with the Android SDK)
1. Run `./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease`; fix whatever the first real compile/lint reports.
2. Run `scripts/generate-dependency-integrity.sh`; commit `gradle/verification-metadata.xml`, `app/gradle.lockfile`, `app/schemas/`.
3. Push to GitHub and confirm the CI workflow runs (wrapper validation included).
4. Device matrix in `BUILD-HANDOFF.md` §4, especially real consent flows, chunked batches and process-death restoration.
