# PatronHubDevs Mobile Cleaner — Build Handoff

**Status: source complete; NEVER built with Android tooling.** No APK exists, Android compilation has not succeeded,
and nothing has run on an emulator or device. Everything below under "Verified" refers to JVM-only checks.

## 1. What was verified, blocked, unverified
| Area | Status |
|---|---|
| Android-free core, 266 unit tests (`./scripts/verify-core.sh`, exit 0) | **Verified** (JVM, not Gradle) |
| Source packaging: ZIP -> extract -> `sha256sum -c` exit 0, tamper detected (`./scripts/test-package-zip.sh`) | **Verified** |
| Gradle distribution SHA-256 pinned; value matches gradle.org/release-checksums; wrapper JAR equals Gradle's published 8.14.x wrapper JAR checksum | **Verified against the official page** (not by downloading the distribution) |
| `.github/workflows/ci.yml` (wrapper validation, tests, lint, debug+release build, dependency review) | **Written, YAML parses; never executed** |
| Dependency `verification-metadata.xml` and lockfiles | **Blocked** (need real Gradle resolution): run `scripts/generate-dependency-integrity.sh` on a networked machine |
| Migration SQL on real SQLite, 16 checks | **Verified** (not through Room) |
| Android adapter files type-checked against hand-written stubs | **Verified weakly** (not Android compilation) |
| `testDebugUnitTest`, `assembleDebug`, `assembleRelease`, `lintDebug`, `projects`, `tasks`, `dependencies` | **Blocked** — all attempted, all exit 1 (wrapper download 403); exact output in `reports/remediation/build-attempts.txt` |
| Room schema validation, `RoomMigrationTest` | **Unverified** (needs device) |
| SAF/MediaStore/consent/permissions/UI on any API level | **Unverified** (no device) |
Remediation of the Phase 1 audit: `reports/remediation/AUDIT-REMEDIATION-REPORT.md`. Details: `reports/` (build-log.txt, test-report-core.txt, lint-report.md, room-migration-report.md, static-checks.md, MISSING-DEPENDENCIES.md).

## 2. Toolchain required
- **JDK 17+** (AGP 8.7.3 needs 17; project targets Java/Kotlin 17). Android Studio's bundled JBR is fine. JDK 21 was used here only for the JVM scripts.
- **Android Studio** Ladybug (2024.2.1) or newer (AGP 8.7.3).
- **Gradle 8.11.1** via wrapper (AGP 8.7 needs >= 8.9). `distributionSha256Sum` is pinned to the official value for `gradle-8.11.1-bin.zip`
  (`f397b287…51c6`, from gradle.org/release-checksums). The committed `gradle-wrapper.jar` is the official Gradle **8.14.x** wrapper JAR
  (SHA-256 `7d3a4ac4…6172`, listed by Gradle for 8.14–8.14.5); it downloads and verifies the 8.11.1 distribution. If you prefer a 8.11.1 JAR, run
  `./gradlew wrapper --gradle-version 8.11.1 --gradle-distribution-sha256-sum f397b287023acdba1e9f6fc5ea72d22dd63669d59ed4a289a29b1a76eee151c6`.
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
- Process death during a deletion: in-flight items are saved to a private no-backup file (`PendingDeletionStore`). On next start each item is re-checked read-only;
  items already gone are reported as verified, changed items are left alone, items still present get a NEW preview and need a fresh confirmation. Nothing is ever deleted from restored state alone.
  If the saved file is unreadable it is discarded: nothing is offered, nothing is deleted. Behaviour on a real device is unverified.
- Android 11+ consent is requested in bounded chunks of 250 items (`ConsentChunker`); the 250 figure is a conservative choice, not a measured Binder limit.
- Generic folder names (cache, tmp, temp, ...) only produce REVIEW suggestions (never pre-selected); `Components.openWithSystemViewer` (audit F-12) is unchanged.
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

## 6b. ZIP versioning
ZIPs are named `PatronHubDevsMobileCleaner-v<VERSION_NAME>-b<VERSION_CODE>-source.zip` by `scripts/package-zip.sh` from `version.properties`.
`VERSION_NAME`/`VERSION_CODE` also drive `versionName`/`versionCode` in `app/build.gradle.kts`, so the ZIP's `-b<N>` equals the **Build number**
in Settings -> About of the APK built from it. Bump `VERSION_CODE` for every delivered ZIP (current: 1.0.1, build 3). The Gradle read of
`version.properties` has not been compiled here (unverified until your first build).

## 7. Integrity
Two independent layers, both created by `scripts/package-zip.sh` (which refuses to leave a ZIP behind if its own self-check fails):
1. **Outer ZIP checksum** - the sidecar `<zip>.sha256`. Verify *before* extracting: `sha256sum -c PatronHubDevsMobileCleaner-v1.0.1-b3-source.zip.sha256`.
2. **`SOURCE-MANIFEST.sha256`** inside the ZIP - SHA-256 of every *other* file (it never lists itself). After extracting, from the project folder: `sha256sum -c SOURCE-MANIFEST.sha256` (expect exit 0).
`./scripts/test-package-zip.sh` runs the whole chain on a copy of the tree (generate, extract, verify, tamper must fail).
Excluded from the ZIP: `.gradle/`, `build/`, `local.properties`, IDE files, the manifest's temp file.
Both checksums prove the ZIP is intact and unmodified since packaging; they say nothing about whether the code is correct or safe.

## 8. CI and dependency integrity
`.github/workflows/ci.yml` (never run yet): wrapper validation, packaging test, `testDebugUnitTest`, `lintDebug`, `assembleDebug`, `assembleRelease` (unsigned), dependency review on pull requests.
Dependency locking is enabled in `app/build.gradle.kts` (lenient until a lockfile exists). `verification-metadata.xml` and `app/gradle.lockfile` do **not** exist yet:
run `scripts/generate-dependency-integrity.sh` on a networked machine, review, commit.
