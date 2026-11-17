# Static checks (none of these is an Android build)
| Check | How to rerun | Result in the source environment | What it does NOT prove |
|---|---|---|---|
| Android-free core + unit tests | `./scripts/verify-core.sh` | OK, 208 tests (see test-report-core.txt) | Uses coroutines 1.6.4 + Kotlin 2.0.21 jars bundled with Gradle 8.14.3, not the project's coroutines 1.9.0; Compose, Room, ViewModels are excluded |
| Real-SQLite migration SQL | `python3 scripts/verify-room-migration.py` | 16/16 checks (room-migration-sqlite.json) | Room's own identity-hash / TableInfo validation |
| Stub type-check of 10 Android adapter files | `./scripts/stub-typecheck.sh` | exit 0, no errors | Stubs were hand-written from memory of the SDK; Compose/ViewModel/App files not covered |
| Syntax-only parse of all main + androidTest Kotlin | (ad-hoc kotlinc, not scripted) | 0 syntax errors; ~2,350 errors, all missing Android/Compose types | Everything else |
