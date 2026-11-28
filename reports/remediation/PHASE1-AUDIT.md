# PatronHubDevs Mobile Cleaner — Phase 1 Android / Gradle Enterprise Audit

**Mode:** READ-ONLY. No project file, build file, dependency, signing setting or device was modified. All checks ran against a scratch copy.
**Audited artifact:** `PatronHubDevsMobileCleaner-v1.0.0-b2-source.zip`, SHA-256 `2aa3b6fdc8191d951c29506dc6081a27962f93f32b856f70369a92e0c62d2280`
**Audit date:** 2026-11-17
**Evidence labels:** **VERIFIED** = executed here, output captured. **OBSERVED** = read directly in a file or in the user's pasted log. **INFERRED** = reasoned from code, not executed. **NOT TESTED** = no evidence either way.

---

## A. Scope and executive summary

**Scope.** Single-module Android app (`:app`), 62 Kotlin files in `src/main`, unit tests, one instrumented test, Gradle Kotlin DSL build, version catalog, wrapper, helper scripts, handoff docs.
**Out of scope / not possible here:** a real Android build, lint, APK, R8 output, emulator or device runs, Play Console policy review, MASVS assessment.

**Executive summary**

1. **The code was never compiled by Gradle/AGP in this audit.** The proxy returns 403 for every Gradle/Google/Maven host and there is no Android SDK. The only real-build evidence is the user's Windows log: configuration and dependency resolution reached `compileDebugKotlin`, then failed with 3 `Unresolved reference 'Modifier'` errors. The one-line fix was applied but has **not been re-built by anyone**. (F-01)
2. **Pure-JVM core logic is well tested and behaves as designed:** 208 tests pass under a custom kotlinc harness, and the Room v1→v2 migration SQL passes 16/16 checks on real SQLite. Neither is a Gradle/JUnit/Android run.
3. **The deletion design is conservative:** explicit confirmation, system consent on API 29+, success counted only after verified absence, uncached SHA-256 revalidation before deleting duplicates, no `INTERNET`, no `MANAGE_EXTERNAL_STORAGE`, no `QUERY_ALL_PACKAGES`, only one exported component, `allowBackup=false`.
4. **Build integrity is the weakest area:** wrapper has no `distributionSha256Sum`, no dependency lock or `verification-metadata.xml`, no CI, no signing setup, and the shipped `SOURCE-MANIFEST.sha256` fails its own check (reproduced). (F-02..F-04)
5. **Highest functional risk:** the "temp files" classifier flags any directory named `cache`/`tmp`/`temp` anywhere in a scanned tree, which can offer user data for deletion. The confirmation step mitigates, but it is a data-loss hazard. (F-05)

**Release decision: NOT READY** (compile, lint, R8, device behaviour and policy review are NOT ASSESSED). See L.

Findings: 1 High, 4 Medium, 8 Low, 3 Informational.

---

## B. Environment and toolchain inventory

### B.1 Audit sandbox

| Item | Value | Status |
|---|---|---|
| OS | Linux 6.18 (cloud container) | OBSERVED |
| JDK | 21 | OBSERVED |
| Gradle on host | 8.14.3 at `/opt/gradle-8.14.3` (used only for its bundled kotlinc) | OBSERVED |
| Android SDK / build-tools / NDK | absent | OBSERVED |
| Network | proxy 403 for services.gradle.org, Google Maven, Maven Central, plugin portal; only npm/PyPI reachable | VERIFIED |

### B.2 Declared project toolchain (from files)

| Item | Declared | Source | Status |
|---|---|---|---|
| Gradle wrapper | 8.11.1 (`-bin`), no `distributionSha256Sum` | `gradle/wrapper/gradle-wrapper.properties` | OBSERVED |
| AGP | 8.7.3 | `gradle/libs.versions.toml` | OBSERVED |
| Kotlin | 2.0.21 | catalog | OBSERVED |
| KSP | 2.0.21-1.0.28 | catalog | OBSERVED |
| Compose BOM | 2024.12.01 | catalog | OBSERVED |
| Room | 2.6.1 (KSP; schema export to `app/schemas`) | catalog, `app/build.gradle.kts` | OBSERVED |
| Coroutines | 1.9.0 | catalog | OBSERVED |
| compileSdk / targetSdk / minSdk | 35 / 35 / 26 | `app/build.gradle.kts` | OBSERVED |
| JVM target | 17 (`kotlinOptions`, lines 46–48; also `-opt-in=kotlin.RequiresOptIn`, redundant since Kotlin 1.7, harmless) | `app/build.gradle.kts` | OBSERVED |
| DSL | Kotlin DSL, version catalog; no buildSrc, no convention plugins, no included builds | tree | OBSERVED |
| Flavors | none; build types `debug` (`.debug` suffix, `-debug` versionName) and `release` (`isMinifyEnabled = true` line 28, shrink resources, `proguard-rules.pro` 2 lines) | `app/build.gradle.kts` | OBSERVED |
| Signing | **no `signingConfig` anywhere** → `assembleRelease` yields an unsigned APK | grep | OBSERVED |
| Versioning | `version.properties` drives versionName/versionCode and ZIP name | `app/build.gradle.kts`, `scripts/package-zip.sh` | OBSERVED |
| UI | Jetpack Compose + Material 3, single Activity | sources | OBSERVED |
| Not present | Hilt/Dagger/Koin, Retrofit/OkHttp, Firebase, Play services, WorkManager, DataStore, NDK/CMake, WebView, Services, Receivers, Providers | manifest + build files | OBSERVED (merged manifest NOT INSPECTED) |
| JDK on the user's Windows machine | unknown | — | NOT TESTED |

### B.3 Commands run and results

| # | Command (on scratch copy) | Exit | Result | Status |
|---|---|---|---|---|
| 1 | `scripts/verify-core.sh` (kotlinc 2.x from Gradle 8.14.3 lib, coroutines **1.6.4** jar) | 0 | `OK (208 tests)` | VERIFIED |
| 2 | `scripts/stub-typecheck.sh` | 0 | "stub type-check OK (not an Android compile)" | VERIFIED (limited) |
| 3 | `scripts/verify-room-migration.py` | 0 | SQLite 3.53.1, 16/16 checks | VERIFIED |
| 4 | `./gradlew tasks` | 1 | `Unable to tunnel through proxy. Proxy returns "HTTP/1.1 403 Forbidden"` on wrapper download | VERIFIED |
| 5 | `sha256sum -c SOURCE-MANIFEST.sha256` (live tree and the b2 ZIP) | non-zero | `SOURCE-MANIFEST.sha256: FAILED` | VERIFIED |
| — | `projects`, `dependencies`, `dependencyInsight`, `lintDebug`, `testDebugUnitTest`, `assembleDebug`, `assembleRelease` | not run | Gradle could not start | **NOT TESTED** |

Evidence file: `…/scratchpad/audit-evidence.txt`.

**Caveats on the green checks.** The harness uses coroutines 1.6.4 while the project declares 1.9.0. It runs JUnit-style tests through a custom runner, not the Gradle/JUnit path. The stub type-check uses hand-written Android stubs, so it proves nothing about real Android API signatures.

### B.4 Only real-build evidence (user log, OBSERVED)

`./gradlew assembleDebug` on Windows PowerShell failed at `:app:compileDebugKotlin` with 3 × `Unresolved reference 'Modifier'` in `DeletionHost.kt` (lines 70, 89, 105). This shows that wrapper download, plugin resolution, dependency resolution, KSP and the Compose compiler configuration got as far as Kotlin compilation on that machine. Later phases are unknown. The import was added afterwards and is unverified.

---

## C. Module / dependency / build graph

```
settings.gradle.kts  (repos: google[content-filtered], mavenCentral, gradlePluginPortal; FAIL_ON_PROJECT_REPOS)
   └── :app  (com.android.application, kotlin-android, ksp, compose)
         ├── presentation/   Compose screens, ViewModels, DeletionController, DeletionHost
         ├── domain/         models + repository ports        (pure Kotlin)
         ├── cleaner/        CleanupExecutor, Safe/Media/Saf deleters, planner, audit   (pure Kotlin + AndroidFileDeleter adapter)
         ├── scanner/        ScanEngine, CleanerClassifier   (pure)
         ├── duplicates/     StreamHasher, DuplicateDetector/Revalidator, CachingContentHasher (pure) + ContentHasherImpl (adapter)
         ├── storage/        SafTreeWalker (pure), FileIndexer, SafSupport, MediaStore enumerators, DocumentFileNode (adapters)
         ├── security/       PathGuard
         ├── appmanager/ monitor/ settings/ permissions/ about/
         └── data (Room v2: deletion_audit, hash_cache; MIGRATION_1_2)
Manual DI: MobileCleanerApp.AppContainer (lazies, lines ~50–85)
```

- **Build graph:** single project, no cross-module edges, no cycles at module level. Intra-package cycles NOT TOOL-CHECKED.
- **Dependency graph:** declared top-level coordinates are in the catalog, all pinned (no `+`, no ranges, no `latest.release`). The **resolved transitive graph is NOT AVAILABLE** (`dependencies` could not run). Therefore: no CVE/licence scan, and the merged manifest has not been inspected.
- **Boundary enforcement:** pure-core vs Android adapter separation is by convention (package + imports), not by a module boundary. The compiler does not prevent `android.*` leaking into core. (See I.)

---

## D. Android component and permission inventory

### D.1 Components (OBSERVED, `AndroidManifest.xml`)

| Type | Name | Exported | Filter | Notes |
|---|---|---|---|---|
| Application | `.MobileCleanerApp` | — | — | `allowBackup="false"` (line 42), no `networkSecurityConfig`, no `usesCleartextTraffic` (no network code present) |
| Activity | `.presentation.MainActivity` | true | MAIN/LAUNCHER only | `adjustResize`; no deep links, no custom schemes, no data filters |
| Service / Receiver / Provider | none declared | — | — | merged manifest NOT INSPECTED (libraries may add some) |
| `<queries>` | launcher intent only | — | — | no `QUERY_ALL_PACKAGES` |

### D.2 Permissions (OBSERVED)

| Permission | Lines | Actual use | Risk / note |
|---|---|---|---|
| `READ_EXTERNAL_STORAGE` (≤32) | 11–13 | media scan on API 26–32 | legacy, bounded |
| `READ_MEDIA_IMAGES` / `VIDEO` / `AUDIO` | 14–16 | media scan API 33+ | Play photo/video permission policy review NOT ASSESSED |
| `READ_MEDIA_VISUAL_USER_SELECTED` | 17 | partial access path API 34+ | correct companion declaration |
| `WRITE_EXTERNAL_STORAGE` (≤28) | 20–22 | direct media delete API 26–28 | bounded by maxSdk |
| `REQUEST_DELETE_PACKAGES` | 25 | `ACTION_DELETE` `package:` URI, `AppsScreen.kt` ~140–146 | Play policy-sensitive; user-confirmed by system UI |
| `PACKAGE_USAGE_STATS` | 29–30 (`tools:ignore="ProtectedPermissions"`) | optional app sizes/"unused" hints; user grants in Settings | lint suppression legitimate for special access; Play declaration NOT ASSESSED |
| `INTERNET` | absent | — | VERIFIED by manifest read; **merged manifest not checked** |
| `MANAGE_EXTERNAL_STORAGE` | absent | — | OBSERVED |

### D.3 Implicit intents / PendingIntents

- `openWithSystemViewer` (`presentation/common/Components.kt:179–190`): implicit `ACTION_VIEW`, `setDataAndType(uri, mime ?: "*/*")`, `FLAG_GRANT_READ_URI_PERMISSION`. User-initiated. See F-12.
- `ACTION_DELETE` with `package:` URI (`AppsScreen.kt` ~140–146): system uninstall UI.
- `MediaStore.createDeleteRequest(...).intentSender` and per-file `RecoverableSecurityException` sender (`AndroidFileDeleter.kt:95, 46–55`): platform-created, launched via Activity Result API. No app-created `PendingIntent` found in the files read → mutability issue not applicable (not exhaustively grepped across all files).
- Persisted SAF tree grants: `SafSupport.hasPersistedAccess` gates every SAF read/delete.

---

## E. Findings register (ordered by risk)

Mappings are Android/MASVS references for orientation only, not a MASVS verification.

### F-01 — Delivered source has no successful Android compile, lint, unit-test (Gradle) or device evidence — **High** (release gate)
- **Confidence:** High. **Status:** VERIFIED (absence) + OBSERVED (user log).
- **Location:** whole project; user log failing at `:app:compileDebugKotlin` (`DeletionHost.kt` 70/89/105, now patched).
- **Root cause:** build environment cannot reach Gradle/Google/Maven; the one external build predates the fix; the previous refactor deleted an import without a real compile to catch it.
- **Failure scenario:** more compile, KSP/Room, lint (e.g. `NewApi`, `MissingPermission`, `ProtectedPermissions`), or R8 errors surface on first full build; shipped behaviour on API 29/30/33/34/35 unknown.
- **Impact:** any claim of "builds"/"works on device" would be unfounded.
- **Mapping:** MASVS-CODE-1/-4 (build/update hygiene), general release-engineering.
- **Fix:** on a networked machine run `./gradlew --version projects tasks testDebugUnitTest lintDebug assembleDebug assembleRelease dependencies`, capture exit codes and reports; commit generated `app/schemas`.
- **Regression test:** CI job running the above on every change (see J).
- **Reproduced / inferred:** reproduced (gap); compile state of everything except the 3 fixed errors is unknown.

### F-02 — `SOURCE-MANIFEST.sha256` fails its own verification; handoff doc claims it works — **Medium**
- **Confidence:** High. **Status:** **Reproduced** (live tree and b2 ZIP, manifest line 4: `6c02f029…311b30  SOURCE-MANIFEST.sha256`).
- **Location:** `scripts/package-zip.sh:16–17` (`find . -type f … | xargs sha256sum > SOURCE-MANIFEST.sha256`; the output file is created by the redirect before `find` runs, so it is listed and hashed while empty); `BUILD-HANDOFF.md` §7.
- **Root cause:** the manifest is not excluded from its own file list.
- **Scenario:** recipient runs the documented integrity check, sees FAILED, cannot distinguish tampering from a bug.
- **Impact:** the integrity control is unusable and the documentation overstates it.
- **Mapping:** CWE-353 (missing integrity-check support, loosely); MASVS-CODE (supply-chain hygiene).
- **Fix:** exclude the manifest (`find . -type f ! -name SOURCE-MANIFEST.sha256`), generate to a temp path then move, correct §7; ship the outer ZIP `.sha256` as the primary check.
- **Regression test:** packaging script test: build ZIP, extract to temp, run `sha256sum -c`, expect exit 0.

### F-03 — Gradle wrapper downloaded without checksum pinning — **Medium**
- **Confidence:** High (file read). Wrapper JAR integrity NOT TESTED (host blocked).
- **Location:** `gradle/wrapper/gradle-wrapper.properties` (no `distributionSha256Sum`).
- **Root cause:** property omitted.
- **Scenario:** compromised mirror/proxy or MITM on a developer/CI machine serves a modified distribution that executes with build-time privileges (signing keys, secrets).
- **Impact:** build-host code execution.
- **Mapping:** CWE-494 (download of code without integrity check); MASVS-CODE-1.
- **Fix:** add the official `distributionSha256Sum` for 8.11.1 (take from gradle.org/release-checksums, do not copy from memory) and verify `gradle-wrapper.jar` against Gradle's published wrapper checksums.
- **Regression test:** CI step "validate Gradle wrapper" (`gradle/actions/wrapper-validation`) must pass.
- **Status:** statically inferred.

### F-04 — No dependency lock/verification and no CI — **Medium**
- **Confidence:** High. **Status:** OBSERVED (`gradle/verification-metadata.xml`, `*.lockfile`, `.github/` all absent).
- **Root cause:** versions are pinned in the catalog, but transitive versions float with BOM/repo state and artifacts are unverified.
- **Scenario:** a transitive or plugin artifact is replaced/republished; nothing detects it. A regression ships because no automated gate exists.
- **Impact:** non-reproducible builds, supply-chain exposure.
- **Mapping:** CWE-1357 (reliance on insecure/uncontrolled components); MASVS-CODE-3.
- **Fix:** `./gradlew --write-verification-metadata sha256 help`, enable dependency locking for `classpath`/`releaseRuntimeClasspath`, add CI (build, unit tests, lint, dependency review).
- **Regression test:** CI fails on unknown checksums/lock drift.
- **Status:** statically inferred.

### F-05 — Over-broad "temp file" classification can surface user data for deletion — **Medium**
- **Confidence:** High on behaviour (read), Medium on frequency.
- **Location:** `scanner/CleanerClassifier.kt:47–51` (`isTemporary` = any path directory segment in set) and `:62` (`TEMP_DIRECTORY_NAMES = {".thumbnails", ".cache", "tmp", "temp", "cache"}`).
- **Root cause:** segment-name matching at any depth, case-insensitive, with generic names.
- **Scenario:** `Documents/Temp/Tax-2025.pdf` or `Projects/cache/exports/…` in a user-granted SAF tree is shown as junk; a hurried user confirms the batch.
- **Impact:** irreversible deletion of user data (all deletion paths are permanent).
- **Mapping:** no clean CWE (product-safety/data-loss); MASVS-STORAGE not applicable.
- **Mitigations present:** preview, explicit confirm, system consent, per-item list, audit.
- **Fix:** restrict generic names to known app-cache roots (`Android/data/*/cache`, `.thumbnails`); classify other matches as "review" tier, never pre-selected; show origin path; add age/size heuristics.
- **Regression test:** table-driven classifier tests: `Documents/Temp/x.pdf` ≠ junk; `DCIM/.thumbnails/x` = junk.
- **Status:** statically inferred (logic read; not exercised on a device).

### F-06 — Monitor polling not tied to app lifecycle — **Low**
- **Confidence:** Medium. **Status:** statically inferred.
- **Location:** `presentation/screens/MonitorScreen.kt:36` (`DisposableEffect(Unit) { onDispose { vm.pause() } }`), `presentation/viewmodels/OtherViewModels.kt:98` (`pause()` only flips `autoRefresh` off) and the polling loop ~88–98 in `viewModelScope`.
- **Root cause:** pause is bound to leaving composition, not to `ON_STOP`.
- **Scenario:** user leaves the app on the Monitor tab with auto-refresh on; the composition remains, the loop keeps polling `DeviceRepositoryImpl` while backgrounded until the process is cached/killed.
- **Impact:** avoidable battery/CPU; no data exposure.
- **Mapping:** Android lifecycle best practice (`repeatOnLifecycle`); MASVS-PLATFORM n/a.
- **Fix:** collect/poll inside `repeatOnLifecycle(STARTED)` or observe lifecycle in the effect.
- **Regression test:** ViewModel test with a fake clock + instrumented test moving the activity to STOPPED, asserting no further reads.

### F-07 — Swallowed exceptions without logging/diagnostics — **Low**
- **Confidence:** High on code; impact Medium-Low.
- **Location:** `cleaner/AndroidFileDeleter.kt:59–61` (`exists` → null), `:96–98` (`createDeleteRequest` failure → null → items silently "not deleted"), `:125–127`, `:133–135`, `:140–142`; `presentation/common/Components.kt:188–190`; `presentation/common/DeletionController.kt:74` and `:105` (`catch (e: Exception)`). Whether these two blocks rethrow `CancellationException` was **not confirmed**.
- **Scenario:** `createDeleteRequest` throws (bad URI, oversized request) → user sees a generic "not deleted" result with no cause available to them or to support.
- **Impact:** poor diagnosability; fail-safe direction (nothing is wrongly reported deleted).
- **Mapping:** CWE-390 (error condition without action), CWE-755.
- **Fix:** map to typed failure reasons shown in the report; local-only debug logging (no paths in release logs); rethrow `CancellationException`.
- **Regression test:** fake ops throwing `IllegalArgumentException`/`SecurityException` → report contains the specific reason; cancellation test for the controller.

### F-08 — API 30+ consent request built for the whole batch with no chunking — **Low**
- **Confidence:** Low. **Status:** INFERRED, NOT TESTED.
- **Location:** `cleaner/AndroidFileDeleter.kt:93–98` (`createDeleteRequest(resolver, items.map { Uri.parse(it.uri) })`).
- **Scenario:** thousands of URIs in one request may exceed Binder transaction limits (`TransactionTooLargeException`) or provider limits; the `catch (_: Exception)` at line 96 converts that to "no dialog" and every item fails.
- **Impact:** large cleanups fail wholesale (safe direction).
- **Fix:** chunk (e.g. a few hundred URIs), run consent rounds sequentially, aggregate the report.
- **Regression test:** controller test with 5 000 items and a fake consent source asserting multiple rounds; device test with a large media set.

### F-09 — Process death during a consent dialog loses controller state — **Low**
- **Confidence:** Medium. **Status:** INFERRED.
- **Location:** `presentation/common/DeletionController.kt` (state held in ViewModel scope, not `SavedStateHandle`); `ConsentRecreationTest` covers configuration change only.
- **Scenario:** system kills the app while the Photos-style consent dialog is open; on return there is no plan, so nothing is verified or reported.
- **Impact:** UX gap; no false success (state is never assumed). Audit row may be incomplete (audit write timing not confirmed).
- **Fix:** persist pending plan IDs in `SavedStateHandle` or Room; on cold start re-verify pending items.
- **Regression test:** instrumented "don't keep activities" + process kill test; ViewModel `SavedStateHandle` restoration test.

### F-10 — Hash-cache key can serve stale hashes during scanning — **Low**
- **Confidence:** Medium. **Status:** INFERRED.
- **Location:** `duplicates/HashingSupport.kt:62` (`cache.get(item.uri, item.sizeBytes, item.lastModifiedMillis)`).
- **Scenario:** a file is modified keeping size and mtime (coarse-granularity filesystems, tools that preserve mtime); scan groups it as a duplicate using the old hash.
- **Impact:** a wrong duplicate group is *displayed*; deletion is guarded by the uncached `DuplicateRevalidator` (keeper invariant) so data loss is mitigated.
- **Fix:** keep as is for scanning; surface "verified at delete time" in the UI; optionally validate via live `FileStatProvider` on cache hit.
- **Regression test:** `CachingContentHasher` test with same size/mtime, different content → revalidator rejects.

### F-11 — `CacheRepositoryImpl.sizeOf` recursion unbounded — **Low**
- **Confidence:** Medium. **Location:** `cleaner/CacheRepositoryImpl.kt` (`sizeOf`; exact line not re-captured). The clearing path is symlink-safe; `ownCache()` is at line 19.
- **Scenario:** pathological deep directory inside the app's own cache → `StackOverflowError`; practically only self-inflicted.
- **Fix:** iterative walk with depth cap and symlink skip.
- **Regression test:** 10 000-deep tree fixture.

### F-12 — Implicit `ACTION_VIEW` with wildcard MIME fallback — **Low**
- **Confidence:** Medium. **Location:** `presentation/common/Components.kt:179–190`.
- **Scenario:** a file with unknown MIME opens with `*/*`; any installed handler can be selected by the user and receives a read grant for that single URI.
- **Impact:** user-initiated, single-URI, read-only; residual risk is exposure of that file to a handler the user picks.
- **Mapping:** CWE-927 (implicit intent), MASVS-PLATFORM-1.
- **Fix:** disable "Open" when MIME unknown; use `Intent.createChooser`; handle `ActivityNotFoundException` explicitly and report.
- **Regression test:** Robolectric/instrumented: unknown MIME → action hidden.

### F-13 — Test with an obscure assertion, name does not match behaviour — **Low**
- **Confidence:** High. **Location:** `app/src/test/.../cleaner/ConsentRecreationTest.kt:74–80` (`resultWhileAlreadyVerifyingIsIgnored`; line 79 `assertEquals(1, failed.size + deleted.size - 1)` is an indirect "total == 2" check and does not assert the second callback was ignored).
- **Impact:** false confidence in duplicate-callback handling.
- **Fix:** record executor invocations (call count == 1) and assert report identity unchanged.
- **Status:** OBSERVED.

### F-14 — Release pipeline absent: unsigned release, R8 untested, minimal keep rules — **Informational**
- **Location:** `app/build.gradle.kts:28` (minify on), no `signingConfig`, `app/proguard-rules.pro` (2 lines).
- **Note:** intentional (no keystore handling in this phase). Room and Compose ship consumer rules, but the R8 result is NOT TESTED. Mapping-file retention, crash reporting and rollback are undefined (no network by design; crash reporting would need an offline/user-share design).

### F-15 — Room schema export and migration test depend on a first build — **Informational**
- **Location:** `app/build.gradle.kts` (`room.schemaLocation` → `app/schemas`, directory not yet generated), `androidTest/.../RoomMigrationTest.kt`.
- **Note:** migration SQL is VERIFIED on real SQLite (16/16), but the instrumented test has never run and exported schema JSON for v1/v2 does not exist in the repo; confirm that the test's schema source is present before expecting it to pass.

### F-16 — Play policy items unassessed — **Informational**
- Sensitive permissions in use: `REQUEST_DELETE_PACKAGES`, `PACKAGE_USAGE_STATS`, `READ_MEDIA_*`. Declarations/Data-safety form/Permissions-declaration review **NOT ASSESSED**. No Play compliance claim is made.

### Considered and not raised
- `allowBackup=false` → no cloud/device-transfer backup of Room data. Retention/purging policy of `deletion_audit` was **not found in files read** — NOT CONFIRMED either way.
- `PathGuard` (`security/PathGuard.kt:8,18`) rejects `%2e`, `%2f`, `%5c` encoded traversal; its coverage of SAF provider-supplied names was not independently fuzzed.
- `MainActivity.kt:81` `collectAsState(initial = AppSettings())`: the repository is `StateFlow`-backed (`SharedPrefsSettingsRepository.kt:19`), so the first value arrives immediately; the declared type is `Flow`, so a one-frame default could theoretically render before the stored value. Cosmetic; not raised.

---

## F. Data-flow and threat assessment

### F.1 Flows

```
[User] → Settings: grant SAF tree ──persisted URI grant──► SafSupport.hasPersistedAccess (gate on every op)
[Scan]  SAF DocumentsProvider / MediaStore ─► SafTreeWalker / MediaStoreScanner ─► FileIndexer (in-memory) ─► UI
[Hash]  ContentResolver.openInputStream ─► StreamHasher (64 KiB, stat before/after) ─► Room hash_cache
[Delete] UI preview ─► DeletionPlan.confirm() ─► CleanupExecutor ─► SafDeleter / MediaDeleter
           └► API30+: createDeleteRequest │ API29: RecoverableSecurityException │ API26–28: direct
           └► verify absence ─► report ─► Room deletion_audit ─► FileIndexer.remove (StorageViewModel.kt:55 / FileIndexer.kt:69)
[Apps]  PackageManager (+ UsageStats if granted) ─► UI ─► ACTION_DELETE package:  (system UI decides)
[Cache] own app cache only, symlink-safe
[Network] none (no INTERNET declared)
```

### F.2 Trust boundaries and threats

| Boundary | Threat | Control present | Residual / status |
|---|---|---|---|
| Third-party DocumentsProvider → app | hostile names/sizes/mtimes, cycles, huge trees, lying `exists`/size | persisted-grant gate, `PathGuard`, live stat before delete, verified absence, uncached revalidation | cycle/depth/entry caps in `SafTreeWalker` NOT CONFIRMED; no fuzzing |
| App → deletion | wrong-file / stale-file deletion | stat before/after, `FileModifiedException`, keeper invariant, explicit confirm | classifier over-breadth (F-05) |
| Consent dialogs | false success after declined/recreated dialog | success only on verified absence; controller-held `awaitingConsent`; 7 unit tests in `ConsentRecreationTest` | process death (F-09); device behaviour NOT TESTED |
| Local storage | other apps reading Room/prefs | app-private storage, `allowBackup=false` | plaintext audit paths; root/ADB out of scope |
| Exported surface | intent injection | single exported launcher activity, no data filters | merged manifest NOT INSPECTED |
| Exfiltration | data leaves device | no `INTERNET`, no network libs | VERIFIED for declared manifest only |
| Supply chain | tampered wrapper/plugin/library | pinned catalog, content-filtered repos | F-03, F-04 |
| Logging | file paths in logs | none found in files read | full grep for `Log.` across all sources not performed → NOT CONFIRMED |

OWASP MASVS areas touched (for orientation, **not assessed**): STORAGE, PLATFORM, CODE, RESILIENCE (no anti-tamper claims are made), PRIVACY. Not applicable by design: NETWORK, AUTH, CRYPTO beyond SHA-256 file hashing (an integrity/identity use, not a security control).

---

## G. Gradle / build reproducibility and supply-chain assessment

| Check | Finding | Status |
|---|---|---|
| Wrapper distribution checksum | absent (F-03) | OBSERVED |
| Wrapper JAR integrity | unchecked | NOT TESTED |
| Plugin repositories | `gradlePluginPortal`, `google`, `mavenCentral`; `google()` content-filtered; `FAIL_ON_PROJECT_REPOS` | OBSERVED (good) |
| Dynamic versions | none seen in catalog | OBSERVED |
| BOM usage | Compose BOM pins Compose artifacts; transitive set unresolved | OBSERVED / graph NOT AVAILABLE |
| Dependency locking / verification | absent (F-04) | OBSERVED |
| Version catalog | present, single source | OBSERVED |
| Convention plugins / buildSrc | none; fine for a single module | OBSERVED |
| `gradle.properties` | `-Xmx3g`, parallel, build cache, AndroidX, non-transitive R class | OBSERVED |
| Configuration cache | not enabled; compatibility NOT TESTED | NOT TESTED |
| Reproducible output | no `-Pandroid.…` reproducibility flags, no archive normalisation checked; two builds never compared | NOT TESTED |
| Source ZIP reproducibility | `package-zip.sh` sorts file list; ZIP timestamps/ordering determinism NOT checked; manifest bug F-02 | OBSERVED |
| `.gitignore` | present; no Git repository in the audited tree | OBSERVED |
| CI | none | OBSERVED |
| Secrets in repo | none seen in files read; no keystore, no `local.properties` shipped; full secret scan tool NOT RUN | OBSERVED / NOT TESTED |
| Version skew risk | AGP 8.7.3 ↔ Gradle 8.11.1 ↔ Kotlin 2.0.21 ↔ KSP 2.0.21-1.0.28 are mutually compatible by published matrices as far as known; user's configure phase succeeded | OBSERVED (partial) |

---

## H. Testing / device / API compatibility gaps

| Area | Present | Gap |
|---|---|---|
| Local JVM tests | 208 tests pass in the custom harness (VERIFIED) | never run via `testDebugUnitTest`; coroutines 1.6.4 vs 1.9.0; JUnit runner differences |
| Room migration | SQL verified 16/16 on real SQLite | `MigrationTestHelper` instrumented run NOT TESTED; schemas not exported |
| Instrumented tests | `RoomMigrationTest` only | no deletion, SAF, MediaStore or consent tests on a device |
| Compose UI tests | none | recomposition, state restoration, accessibility (TalkBack, touch targets, font scale) NOT TESTED |
| Consent flows | unit-level fakes for API 29 and 30+ | real `RecoverableSecurityException` / `createDeleteRequest` NOT TESTED |
| SAF behaviour | fake `SafDeleteOps` | real DocumentsProviders (Drive, SD card, USB-OTG, Downloads) NOT TESTED |
| Partial media access | declared (`READ_MEDIA_VISUAL_USER_SELECTED`) | behaviour on API 34+ NOT TESTED |
| Edge-to-edge / predictive back (target 35) | — | NOT TESTED |
| Process death, "Don't keep activities" | recreation unit tests | NOT TESTED on device |
| Security tests | none | no lint security checks, no SAST/secret scan, no fuzzing of providers |
| Performance | none | no benchmark/Macrobenchmark; large-tree scan memory/time unknown |
| Flakiness | no timers/sleeps seen in tests read | unknown |

**Recommended device/API matrix (min):** API 26 (direct delete), 28 (WRITE_EXTERNAL_STORAGE edge), 29 (per-file consent), 30–32 (`createDeleteRequest`, READ_EXTERNAL), 33 (READ_MEDIA_*), 34 (partial access), 35 (target); at least one phone with SD card/USB storage; one low-RAM device; one large-media library (≥ 50 k items).

---

## I. Proposed target architecture

Keep it small; the current layering is sound. The change is to make the boundary compiler-enforced.

```
:core   (pure Kotlin/JVM module; no android.*)
  domain models + ports, scanner, duplicates (hash/revalidate), cleaner (planner/executor/deleter logic), PathGuard
  tests: plain JUnit, run on any machine without the Android SDK
:app    (Android)
  adapters: ContentResolver/SAF/MediaStore, Room, SharedPreferences, UsageStats, PackageManager
  presentation: Compose, ViewModels, DeletionController host
  manual DI (AppContainer) — Hilt not warranted at this size
```

Why: it turns today's by-convention separation into a build error if Android types leak; it lets 200+ tests run under standard Gradle/JUnit with no emulator; it removes the need for the custom kotlinc harness. Also recommended: a `Result`/typed-failure model replacing swallowed exceptions (F-07), `SavedStateHandle`-backed pending-deletion state (F-09), a tiered classifier (safe / review / never) (F-05), and `repeatOnLifecycle` collection (F-06). Not recommended: Hilt/multi-module sprawl/dynamic features — cost exceeds benefit for ~60 files.

---

## J. Prioritized remediation roadmap

| Pri | Item | Closes | Effort |
|---|---|---|---|
| P0 | First real build on a networked machine: `./gradlew --version projects tasks testDebugUnitTest lintDebug assembleDebug dependencies`; save reports and exit codes; commit `app/schemas` | F-01, F-15 | S |
| P0 | Fix `package-zip.sh` manifest self-entry; correct `BUILD-HANDOFF.md` §7; add packaging self-test | F-02 | XS |
| P0 | Add `distributionSha256Sum`; wrapper validation | F-03 | XS |
| P0 | Tighten classifier; tiered "review" results; tests | F-05 | S |
| P1 | CI (build, unit, lint, dependency review); `verification-metadata.xml`; dependency locking | F-04 | S–M |
| P1 | Typed failures + local diagnostics; rethrow `CancellationException`; chunked consent rounds | F-07, F-08 | M |
| P1 | Lifecycle-aware monitor polling; `SavedStateHandle` for pending deletion | F-06, F-09 | S |
| P1 | Strengthen/rename `ConsentRecreationTest` case; hash-cache stale test; deep-tree cache test | F-13, F-10, F-11 | XS |
| P1 | Instrumented device matrix (section H) incl. real consent + SAF providers | gaps in H | M–L |
| P2 | Release pipeline: keystore outside repo, Play App Signing, mapping-file retention, R8 smoke tests on release build | F-14 | M |
| P2 | Play policy review (permissions declarations, Data-safety, photo/video permission policy), privacy policy | F-16 | M |
| P2 | Extract `:core` module (section I) | architecture | M |
| P3 | Macrobenchmark/baseline profile, large-library perf budget; Compose accessibility tests | performance, UI | M |

---

## K. Evidence-based scorecard

**Rubric.** Each category has 5 criteria × 20 points. Per criterion: 20 = VERIFIED good; 15 = OBSERVED good, not executed; 10 = partially met / minor gaps; 5 = weak; 0 = absent or NOT TESTED. Scores are assessments, not certifications, and are capped by missing evidence.

| Category | Criteria and points | Score |
|---|---|---|
| **Architecture** | ports/adapters & dependency direction 18 · lifecycle/state ownership 15 · DI & testability 17 · module enforcement (single module, by convention) 8 · abstraction hygiene (not tool-checked) 14 | **72** |
| **Build integrity** | wrapper integrity 8 · version pinning 15 · repository hygiene 15 · lock/verification 0 · build evidence (never completed here) 0 | **38** |
| **Security (static)** | permission minimality 18 · exported surface 19 · intent handling 13 · secrets/logging (partial grep) 12 · scan/lint evidence 0 | **62** |
| **Data protection** | backup posture 18 · Room schema/migration (SQL verified) 15 · deletion safety 17 · retention/audit privacy (unconfirmed) 10 · encryption-at-rest (none; acceptable?) 5 | **65** |
| **Reliability** | consent + recreation 16 · hashing integrity 17 · partial-failure handling 15 · lifecycle polling 10 · process death 8 | **66** |
| **Performance** | dispatcher discipline 14 · streaming/memory 15 · large-tree scalability (in-memory index) 8 · startup (not measured) 5 · Compose recomposition (not measured) 5 | **47** |
| **Test quality** | JVM breadth (harness) 16 · real-SQLite migration 14 · instrumented 3 · UI/a11y 0 · assertion quality 11 | **44** |
| **Release readiness** | versioning 14 · signing 0 · R8 verified 0 · CI/crash/rollback 5 · policy review 3 | **22** |
| **Unweighted mean** | | **52 / 100** |

Interpretation: design quality is ahead of verification. The low scores come mostly from missing evidence (build, lint, device, release pipeline), not from discovered defects.

---

## L. Release decision

**NOT READY.**

Reasons: (1) no successful Gradle build, lint or APK exists for this source (F-01); (2) no device or API-matrix evidence for deletion/consent flows; (3) integrity controls for the build/hand-off are broken or absent (F-02..F-04); (4) a user-data-loss hazard in the classifier (F-05); (5) no signing, R8, policy or privacy review.

- **Not assessed:** compile, lint, R8, APK size, device behaviour, Play compliance, MASVS conformance, legal/privacy compliance.
- **Path to "CONDITIONALLY READY for a defined scope"** (e.g. sideload/internal testers on API 29–35): complete P0 items and the P1 device matrix with evidence attached.
- **Path to "READY FOR A DEFINED SCOPE" (store distribution):** add P2 items and a scoped policy review.

*Everything above marked VERIFIED was executed in the audit sandbox; everything else is a static reading and must be confirmed by the P0 build.*
