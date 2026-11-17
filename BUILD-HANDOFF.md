# PatronHubDevs Mobile Cleaner — Build Handoff

**Status: source complete; NEVER built with Android tooling.** No APK exists, Android compilation has not succeeded,
and nothing has run on an emulator or device. Everything below under "Verified" refers to JVM-only checks.

## 1. What was verified, blocked, unverified
| Area | Status |
|---|---|
| Android-free core, 208 unit tests (`./scripts/verify-core.sh`) | **Verified** (JVM, not Gradle) |
| Migration SQL on real SQLite, 16 checks | **Verified** (not through Room) |
| Android adapter files type-checked against hand-written stubs | **Verified weakly** (not Android compilation) |
| `testDebugUnitTest`, `assembleDebug`, `lintDebug`, KSP/Room codegen, Compose compile | **Blocked** (network policy) — never executed |
| Room schema validation, `RoomMigrationTest` | **Unverified** (needs device) |
| SAF/MediaStore/consent/permissions/UI on any API level | **Unverified** (no device) |
Details: `reports/` (build-log.txt, test-report-core.txt, lint-report.md, room-migration-report.md, static-checks.md, MISSING-DEPENDENCIES.md).

## 2. Toolchain required
- **JDK 17+** (AGP 8.7.3 needs 17; project targets Java/Kotlin 17). Android Studio's bundled JBR is fine. JDK 21 was used here only for the JVM scripts.
- **Android Studio** Ladybug (2024.2.1) or newer (AGP 8.7.3).
- **Gradle 8.11.1** via wrapper (AGP 8.7 needs >= 8.9). Note: the committed `gradle-wrapper.jar` was copied from a Gradle 8.14.3 install while
  `gradle-wrapper.properties` points at 8.11.1; this combination is valid, but if the wrapper complains run `gradle wrapper --gradle-version 8.11.1`.
- **Android SDK** (set `sdk.dir` in `local.properties` or `ANDROID_HOME`; neither is shipped):
  - `platforms;android-35` (compileSdk/targetSdk 35; minSdk 26)
  - `build-tools;34.0.0` or newer (not pinned; AGP 8.7.3 selects its default, 34.0.0 to my knowledge)
  - `platform-tools`, `cmdline-tools;latest`
  - For device tests: `emulator` and system images listed in section 4
- Plugins/libraries (resolved by Gradle): AGP 8.7.3, Kotlin + Compose plugin 2.0.21, KSP 2.0.21-1.0.28, Compose BOM 2024.12.01, Room 2.6.1,
  coroutines 1.9.0, activity-compose 1.9.3, lifecycle 2.8.7, navigation-compose 2.8.5, documentfile 1.0.1, androidx.test ext-junit 1.2.1 / runner 1.6.2 / room-testing 2.6.1.
  (androidx.test versions were chosen without resolution; bump if unavailable.)

## 3. Commands (run from the project root)
```bash
chmod +x gradlew
./gradlew --version                              # confirm JDK + Gradle
./scripts/verify-core.sh                         # optional JVM-only sanity (needs `gradle` on PATH)
./gradlew testDebugUnitTest                      # unit tests (expect all of src/test, incl. the 208 core tests)
./gradlew lintDebug                              # report: app/build/reports/lint-results-debug.html
./gradlew assembleDebug                          # APK: app/build/outputs/apk/debug/app-debug.apk (applicationId ...mobilecleaner.debug)
sha256sum app/build/outputs/apk/debug/app-debug.apk
./gradlew connectedDebugAndroidTest              # needs a running emulator/device; runs RoomMigrationTest
python3 scripts/verify-room-migration.py         # SQLite-level migration check
# capture everything:
./gradlew testDebugUnitTest lintDebug assembleDebug --stacktrace 2>&1 | tee build-log-real.txt
```
Room exports schemas to `app/schemas/` on the first build (`room.schemaLocation`); commit them.

## 4. Device matrix (none run yet)
| API | Why | Must test |
|---|---|---|
| 29 (Android 10) | `RecoverableSecurityException`, per-file dialog, retry | delete protected media: approve, deny, 2+ files sequential, rotate during dialog |
| 30 or 31 | `createDeleteRequest` batch dialog | approve/deny, partial batch, rotate during dialog |
| 33 | granular `READ_MEDIA_*` | grant one kind only; others reported "not scanned" |
| 34 / 35 | `READ_MEDIA_VISUAL_USER_SELECTED` partial access | "Select photos" grant; scan must not claim full coverage |
| 26–28 (smoke) | direct delete, `WRITE_EXTERNAL_STORAGE` | delete own-authored media; protected media must fail honestly |
For every API: SAF folder grant + app restart (persisted permission), revoke folder in system settings mid-scan, large file (>1 GB) hashing with cancel,
duplicate set with one file modified during hashing, unreadable document, empty folders, Room upgrade from a Phase-1 install if one exists.

## 5. Known limitations / unverified behavior
- Entire Android layer (Compose UI, ViewModels, `AppContainer`, adapters, Room KSP output) uncompiled; expect first-build fixes.
- Assumptions about platform behavior that need device confirmation: a null/empty documents-provider cursor means "document gone" (only trusted while read access is granted);
  `DocumentFile.delete()` semantics; `MediaStore` `limit` URI parameter below API 30 and `format <> 12289` filter below API 29; `createDeleteRequest` on very large batches.
- Process death during a consent dialog drops pending items (nothing deleted; files reappear on rescan). Activity recreation is handled in `DeletionController`.
- Core tests ran on coroutines 1.6.4, the project uses 1.9.0 — rerun via Gradle.
- Lint with default `abortOnError` may fail the build on first run (e.g. `NewApi`); no lint results exist.
- `DocumentFile` is slow on huge trees (several provider queries per entry).
- No Git history: the directory is not a repository (`.gitignore` is provided).
- Phase 3 correction already applied (not a new defect): consent state moved into `DeletionController` and the Android 10 retry into `FileDeleter.afterConsentDialog`.

- **First real build (user's machine, `assembleDebug`):** KSP/Room passed; `compileDebugKotlin` failed with 3 errors, all a missing `import androidx.compose.ui.Modifier` in `DeletionHost.kt`. Fixed (one import). Rerun to see whether further errors surface.

- **About screen (PatronHubDevs About Signature 1.1), Settings -> About:** values read at runtime (PackageInfo version/build number, `context.packageName`,
  `BuildConfig.BUILD_TYPE`, `Build.VERSION`), bundled offline changelog keyed to the installed version (`1.0.0-debug` -> `1.0.0` notes; unknown versions show none),
  publisher https://patronhubdevs.com, dynamic copyright year. **No product website is shown: none is assigned/verified for this app** (`ProductIdentity.WEBSITE = null`);
  set it to the real assigned HTTPS URL when available. No Technology section (no LibVLC/significant embedded engine). Logic is JVM-tested (`about/AboutTest`, 11 tests);
  the Compose screen, navigation, link intent, offline and light/dark behavior are NOT compiled or run (verify on device: tap link opens default browser; airplane mode; both themes).

## 6. Why this environment could not build (exact network dependencies)
Egress proxy answered **403 to CONNECT** for: `services.gradle.org`, `plugins.gradle.org`, `repo.maven.apache.org`, `repo1.maven.org`,
`maven.google.com`, `dl.google.com`, `jitpack.io`. Only `registry.npmjs.org` and `pypi.org` were reachable. No Android SDK, no Gradle cache,
no emulator. A network-enabled machine needs HTTPS access to at least: `services.gradle.org`, `plugins.gradle.org`, `repo.maven.apache.org`, `dl.google.com`
(Google Maven + SDK downloads), and `maven.google.com`.

## 7. Integrity
`SOURCE-MANIFEST.sha256` (inside the ZIP) lists a SHA-256 for every file: `sha256sum -c SOURCE-MANIFEST.sha256`.
The ZIP's own checksum is in the sidecar `.sha256` file delivered next to it.
Excluded from the ZIP: `.gradle/`, `build/`, `local.properties`, IDE files, and the Phase 2 backup directory.
