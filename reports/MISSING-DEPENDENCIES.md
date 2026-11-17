# Exact blockers (egress proxy answers 403 to CONNECT)
Hosts: services.gradle.org, plugins.gradle.org, repo.maven.apache.org, repo1.maven.org, maven.google.com, dl.google.com, jitpack.io.
Reachable: registry.npmjs.org, pypi.org (irrelevant for Android artifacts). Gradle cache (~/.gradle/caches/modules-2) is empty; no Android SDK.
Needed offline or allow-listed:
- Gradle 8.11.1 distribution (wrapper) or any Gradle >= 8.9 (system 8.14.3 is present, but plugins still need resolving)
- Plugins: com.android.application 8.7.3, org.jetbrains.kotlin.android + plugin.compose 2.0.21, com.google.devtools.ksp 2.0.21-1.0.28
- Android SDK: platforms;android-35, build-tools 34+/35, platform-tools (+ emulator & system images API 29/30/33/34 for device tests)
- Libraries from the version catalog: compose-bom 2024.12.01, material3, room 2.6.1 (+room-testing), activity-compose 1.9.3, lifecycle 2.8.7,
  navigation-compose 2.8.5, documentfile 1.0.1, core-ktx 1.15.0, coroutines 1.9.0, androidx.test ext-junit 1.2.1 / runner 1.6.2
Compatibility reasoning (not verified by resolution): AGP 8.7.3 needs Gradle >= 8.9 and JDK 17+ (JDK 21 present); KSP 2.0.21-1.0.28 matches Kotlin 2.0.21;
Compose compiler comes from the Kotlin 2.0.21 compose plugin (no composeOptions pin); compileSdk 35 is supported by AGP 8.7.
