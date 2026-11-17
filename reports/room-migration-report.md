# Room migration verification
## Verified (real SQLite 3.53.1, `scripts/verify-room-migration.py`, 16/16 checks)
The actual `MIGRATION_1_2` SQL is extracted from `Database.kt` and executed on a real database file seeded as v1:
v1 rows (2 folders incl. cleanup-target flag, 1 scan summary) identical after migration; `deletion_audit` and `hash_cache` created
with column type / NOT NULL / PK identical to the Room entity definitions; AUTOINCREMENT ids; REPLACE on the hash_cache key; every DAO
query in `Database.kt` valid against the migrated schema; reopen after migration; integrity_check ok; migration idempotent; fresh
creation gives the same four-table layout. Machine-readable: `reports/room-migration-sqlite.json`.
## NOT verified
Room's own validation (identity hash + TableInfo comparison) and KSP schema export. `app/src/androidTest/.../RoomMigrationTest.kt`
(creates a raw v1 DB, opens via `Room.databaseBuilder(...).addMigrations(MIGRATION_1_2)`, checks data + reopen) exists but has never run:
`./gradlew connectedDebugAndroidTest` needs an emulator/device. No `schemas/1.json` exists because v1 was never built by Gradle.
