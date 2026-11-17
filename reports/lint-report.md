# Lint report
NOT PRODUCED. `./gradlew lintDebug` could not start (Gradle distribution download denied by the egress proxy, see build-log.txt).
No lint results exist; none are claimed. Expect to review on first real build: `NewApi` around `RecoverableSecurityException`
and `createDeleteRequest` (guarded by `@RequiresApi` + SDK checks), `Range`/`ScopedStorage`, and unused resources.
