package com.patronhubdevs.mobilecleaner.about

import java.net.URI

/** Official PatronHubDevs publisher identity (Android About Signature standard 1.1). Never per-product. */
object Publisher {
    const val NAME = "PatronHubDevs IT Services"
    const val WEBSITE = "https://patronhubdevs.com"
    const val WEBSITE_LABEL = "Official Website"
    const val PRODUCT_WEBSITE_LABEL = "Official Product Website"
}

/**
 * This product's own website. It has NOT been assigned or verified, so it stays null and the About screen
 * omits the entry. Set it only to the real, assigned HTTPS URL; never guess or reuse another product's URL.
 */
object ProductIdentity {
    val WEBSITE: String? = null
}

data class WebLink(val label: String, val url: String)

enum class ChangeKind(val title: String) {
    NEW_FEATURES("New features"),
    IMPROVEMENTS("Improvements"),
    BUG_FIXES("Bug fixes"),
    PERFORMANCE("Performance"),
    SECURITY("Security"),
}

data class ChangeSection(val kind: ChangeKind, val items: List<String>)
data class ChangelogEntry(val version: String, val sections: List<ChangeSection>)

/**
 * Version-specific release notes, bundled so the About screen works offline. Keyed by the base version
 * (the Gradle versionName without any build-type suffix such as "-debug"). Add a new entry for every release;
 * a build with no matching entry shows "no release notes", never another version's notes.
 */
object ChangelogCatalog {
    val entries: List<ChangelogEntry> = listOf(
        ChangelogEntry(
            version = "1.0.1",
            sections = listOf(
                ChangeSection(
                    ChangeKind.BUG_FIXES,
                    listOf(
                        "Folders merely named cache, tmp or temp are no longer suggested as junk: they are listed for review, never pre-selected",
                        "The deletion preview shows each file's full path and why it was suggested",
                        "Deletion failures now say why (permission, invalid address, provider error) without exposing file paths",
                        "Large cleanups ask Android for confirmation in bounded batches instead of one oversized request",
                        "Cancelling a cleanup no longer risks a wrong result",
                    ),
                ),
                ChangeSection(
                    ChangeKind.IMPROVEMENTS,
                    listOf(
                        "Device Monitor refreshes only while the app is on screen",
                        "A cleanup interrupted by the system is re-checked and needs your confirmation again before anything is deleted",
                    ),
                ),
                ChangeSection(
                    ChangeKind.SECURITY,
                    listOf("Build integrity: pinned Gradle distribution checksum and verified source packaging"),
                ),
            ),
        ),
        ChangelogEntry(
            version = "1.0.0",
            sections = listOf(
                ChangeSection(
                    ChangeKind.NEW_FEATURES,
                    listOf(
                        "Dashboard whose storage figures come from actual scan results",
                        "Smart Cleaner with a preview and explicit confirmation before anything is deleted",
                        "Storage Analyzer for browsing files by category, size and folder",
                        "Duplicate Finder: groups by size, confirms identical content with SHA-256, always keeps one copy",
                        "Application Manager and Device Monitor",
                        "Deletion history kept on this device only, clearable in Settings",
                    ),
                ),
                ChangeSection(
                    ChangeKind.IMPROVEMENTS,
                    listOf(
                        "Folders are added through the Storage Access Framework with persisted permission",
                        "Media access follows each Android version's permission model",
                    ),
                ),
                ChangeSection(
                    ChangeKind.PERFORMANCE,
                    listOf("Paged media queries and 64 KiB streaming hashing keep memory use low on large libraries"),
                ),
                ChangeSection(
                    ChangeKind.SECURITY,
                    listOf(
                        "No internet permission: everything is processed on your device",
                        "Deleted space is counted only after the file is verified gone",
                        "Protected and system locations are blocked from cleanup",
                    ),
                ),
            ),
        ),
    )

    /** "1.0.0-debug" -> "1.0.0". */
    fun baseVersion(versionName: String): String = versionName.trim().substringBefore('-')

    /** Notes for exactly the installed version, or null. Never falls back to a different release. */
    fun forInstalled(versionName: String): ChangelogEntry? = baseVersion(versionName).let { v -> entries.firstOrNull { it.version == v } }
}

object SafeLinks {
    /** Returns [url] only when it is a well-formed absolute https URL with a host and no embedded credentials. */
    fun httpsOrNull(url: String?): String? {
        val candidate = url?.trim().orEmpty()
        if (candidate.isEmpty() || candidate.any { it.isWhitespace() || it.isISOControl() }) return null
        val uri = try { URI(candidate) } catch (_: Exception) { return null }
        if (uri.scheme?.lowercase() != "https") return null
        if (uri.host.isNullOrBlank() || uri.userInfo != null) return null
        return candidate
    }
}

object Copyright {
    fun notice(year: Int) = "© $year ${Publisher.NAME}. All rights reserved."
}

/** Values read from the platform at runtime (see AboutInfoProvider); nothing here is hardcoded. */
data class RuntimeAboutSource(
    val appName: String,
    val versionName: String?,
    val versionCode: Long,
    val applicationId: String,
    val buildType: String,
    val androidRelease: String,
    val sdkInt: Int,
    val year: Int,
)

data class AboutInfo(
    val appName: String,
    val versionName: String,
    val buildNumber: Long,
    val publisher: String,
    val applicationId: String,
    val buildType: String,
    val androidVersion: String,
    val releaseNotes: ChangelogEntry?,
    /** Null when no verified HTTPS product website is assigned; the UI then omits the entry. */
    val productWebsite: WebLink?,
    val publisherWebsite: WebLink,
    val copyright: String,
)

object AboutInfoFactory {
    fun create(source: RuntimeAboutSource, productWebsite: String? = ProductIdentity.WEBSITE): AboutInfo {
        val versionName = source.versionName?.takeIf { it.isNotBlank() } ?: "Unknown"
        return AboutInfo(
            appName = source.appName,
            versionName = versionName,
            buildNumber = source.versionCode,
            publisher = Publisher.NAME,
            applicationId = source.applicationId,
            buildType = source.buildType.replaceFirstChar { it.uppercase() },
            androidVersion = "Android ${source.androidRelease} (API ${source.sdkInt})",
            releaseNotes = ChangelogCatalog.forInstalled(versionName),
            productWebsite = SafeLinks.httpsOrNull(productWebsite)?.let { WebLink(Publisher.PRODUCT_WEBSITE_LABEL, it) },
            publisherWebsite = WebLink(Publisher.WEBSITE_LABEL, Publisher.WEBSITE),
            copyright = Copyright.notice(source.year),
        )
    }
}
