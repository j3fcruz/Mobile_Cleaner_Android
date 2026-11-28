# PatronHubDevs Mobile Cleaner

Offline-first Android storage cleaner by PatronHubDevs IT Services. Kotlin, Jetpack Compose, Material 3, MVVM + clean layering, Coroutines/Flow, Room, SAF, MediaStore, PackageManager. minSdk 26, compile/target SDK 35.

No account, no ads, no telemetry, and **no INTERNET permission**. Scanned file names and contents never leave the device; scan history stores aggregate totals only.

## Build

```
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease   # debug APK: app/build/outputs/apk/debug/
./scripts/verify-core.sh                      # JVM-only core tests (266), no Android SDK/network needed
./scripts/test-package-zip.sh                 # ZIP + SOURCE-MANIFEST integrity regression test
./scripts/generate-dependency-integrity.sh    # run once on a networked machine: verification metadata + lockfile
```
CI: `.github/workflows/ci.yml` (written, not yet run). Gradle distribution checksum is pinned in `gradle-wrapper.properties`.
Requires JDK 17+, Android SDK platform 35 (`ANDROID_HOME` or `local.properties`), network access to Google Maven / Maven Central / Gradle services.

## Layers (package `com.patronhubdevs.mobilecleaner`)

| Package | Role |
|---|---|
| `domain` | Models + repository interfaces (pure Kotlin) |
| `storage`, `scanner`, `cleaner`, `duplicates`, `security`, `permissions` | Business rules; the pure parts are JVM-tested |
| `data`, `settings`, `monitor`, `appmanager` | Android implementations (Room, SharedPreferences, MediaStore/SAF, PackageManager, ActivityManager) |
| `presentation`, `navigation` | Compose screens, ViewModels, theme, drawer navigation |
| `MobileCleanerApp.kt` | Manual DI container |

## Deletion safety model

1. Candidates come only from the user's media library and folders the user authorized via SAF.
2. `CleanupSafetyPolicy` blocks: path traversal, `Android/` (data/obb), top-level storage folders, non-empty/unknown folders, `.nomedia`, SAF items without authorization.
3. UI path is preview dialog -> explicit Delete -> execution. `ConfirmedDeletion` can only be produced from a `DeletionPlan`.
4. Policy is re-checked immediately before each delete; folders are re-verified empty at delete time (SAF delete is recursive).
5. Success is reported **only after the item is verified absent**. Protected, inaccessible, declined-consent and lying-provider cases are reported as failures and contribute 0 freed bytes.
6. Android 11+: protected media uses `MediaStore.createDeleteRequest` (system dialog); the dialog result code is ignored and existence is verified.
7. Duplicate groups always keep one copy (enforced in `DuplicateSelection`, not only the UI).
8. APK files are listed, never opened or executed.

## Permissions

| Permission | Why |
|---|---|
| `READ_MEDIA_IMAGES/VIDEO/AUDIO`, `READ_MEDIA_VISUAL_USER_SELECTED` (API 33+), `READ_EXTERNAL_STORAGE` (<=32) | Scan the media library. Optional; partial grant works. |
| `WRITE_EXTERNAL_STORAGE` (<=28) | Direct media deletion on Android 8-9 only |
| `REQUEST_DELETE_PACKAGES` | System uninstall confirmation |
| `PACKAGE_USAGE_STATS` (special access, user-granted) | App sizes and "possibly unused" hints; otherwise shown as Unavailable |
| `<queries>` launcher intent | Package visibility limited to launchable apps |

Not requested: `INTERNET`, `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`.

### Google Play notes
* `QUERY_ALL_PACKAGES`: not used. The app lists launchable apps only. A full inventory would need the permission and a Play declaration; an app-manager/uninstaller core function may qualify, but it needs review. Add the permission and a declaration only if that trade-off is accepted.
* `MANAGE_EXTERNAL_STORAGE` (all-files access): intentionally not implemented. Play restricts it to a short list of core use cases and requires a declaration; a file cleaner is not guaranteed eligible. If ever needed, isolate it as an optional capability (separate flavor) and submit the Permissions Declaration Form.
* `PACKAGE_USAGE_STATS` and `REQUEST_DELETE_PACKAGES` are also reviewed during Play submission; justify them with the features above.

## Storage engine (Phase 2)

| Concern | Pure, unit-tested logic | Android adapter |
|---|---|---|
| SAF enumeration | `SafTreeWalker` (cycle/depth/entry limits, `PathGuard`, revoked access, cancellation) | `DocumentFileNode`, `SafEnumerator` |
| MediaStore | `MediaStoreScanner` (keyset pagination, stalled-page guard), `MediaRowMapper` | `ResolverMediaCollection`, `MediaCollections` |
| Deletion | `SafDeleter`, `MediaDeleter`, `RoutingFileDeleter`, `CleanupExecutor` (revalidates, verifies absence) | `AndroidDeletion`, `DocumentFileSafOps`, `ResolverMediaDeleteOps`, `AndroidDeletionConsent` |
| Hashing | `StreamHasher` (64 KiB blocks), `CachingContentHasher`, `DuplicateRevalidator` | `ContentHasherImpl`, `RoomHashCache` |
| Audit | `AuditMapper`, `AuditSink` | `RoomAuditHistoryRepository` (Room v2, `MIGRATION_1_2`) |

Consent: Android 11+ `MediaStore.createDeleteRequest` (one batch dialog); Android 10 `RecoverableSecurityException` (one dialog per file, delete retried, then verified); Android 8-9 direct delete only.
Reclaimed bytes are counted only after the file is verified absent. Duplicate deletion re-hashes (uncached) every selected copy and the preserved copy right before the preview.

**Verification status:** `./scripts/verify-core.sh` runs the Android-free core (208 tests). `./scripts/verify-room-migration.py` runs the real migration SQL on SQLite. The Android layer has NOT been compiled (no SDK, build hosts blocked, see `reports/`); run `./gradlew testDebugUnitTest lintDebug assembleDebug connectedDebugAndroidTest` before release.

Consent state (`awaitingConsent`) lives in the ViewModel-scoped `DeletionController`, so an activity recreation neither opens a second dialog nor loses which items the open dialog decides; the Android 10 retry runs in the deleter layer (`FileDeleter.afterConsentDialog`). Process death drops pending items (nothing was deleted; files remain and reappear on rescan).

## Known limitations (by design of Android)

* Android 13+ MediaStore exposes only images/video/audio; documents, APKs and archives are found only in SAF folders the user authorizes (Settings or Cleaner > "Add a folder"). Only shared-storage folders (`com.android.externalstorage.documents`) are accepted; cloud providers and volume roots are rejected.
* Empty directories are discoverable only inside authorized folders (MediaStore has no folder entries on API 29+).
* Android 10 (API 29): protected media needs a per-file `RecoverableSecurityException` flow, which is **not implemented**; such files are reported "not deleted".
* Other apps' caches/data cannot be cleared. Settings offers system storage screens and an `ACTION_CLEAR_APP_CACHE` consent request; whether it is honored depends on the device/OEM.
* App sizes and last-used times require Usage Access; otherwise unavailable.
* No RAM boosting, process killing or performance scores.

## Audit remediation (Phase 1 audit, 2026-11-17)
See `reports/remediation/AUDIT-REMEDIATION-REPORT.md`. Smart Cleaner now suggests only defensible junk (known caches, partial downloads, editor backups);
files under folders merely *named* cache/tmp/temp are REVIEW items: never pre-selected, never bulk-selected, not counted as reclaimable.
The preview shows each file's full path and the reason it was suggested. Nothing in this list has been compiled with Android tooling.

## Handoff
See `BUILD-HANDOFF.md` for toolchain, exact commands, device matrix and verification status; evidence is in `reports/`.

## Versioning
`version.properties` is the single source for the app version and the delivered ZIP name (`scripts/package-zip.sh`). Build number in Settings -> About == the ZIP's `-b<N>`.
