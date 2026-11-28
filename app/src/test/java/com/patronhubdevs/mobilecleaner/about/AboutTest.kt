package com.patronhubdevs.mobilecleaner.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class AboutTest {
    private fun source(version: String? = "1.0.0", code: Long = 7, type: String = "release", year: Int = 2026) = RuntimeAboutSource(
        appName = "PatronHubDevs Mobile Cleaner", versionName = version, versionCode = code,
        applicationId = "com.patronhubdevs.mobilecleaner", buildType = type, androidRelease = "14", sdkInt = 34, year = year,
    )

    // ---- identity

    @Test fun publisherIdentityIsExactlyTheOfficialOne() {
        assertEquals("PatronHubDevs IT Services", Publisher.NAME)
        assertEquals("https://patronhubdevs.com", Publisher.WEBSITE)
        assertEquals("Official Website", Publisher.WEBSITE_LABEL)
        val info = AboutInfoFactory.create(source())
        assertEquals(WebLink("Official Website", "https://patronhubdevs.com"), info.publisherWebsite)
        assertEquals("PatronHubDevs IT Services", info.publisher)
        assertEquals("https", info.publisherWebsite.url.substringBefore(':'))
    }

    @Test fun valuesComeFromTheRuntimeSourceNotConstants() {
        val info = AboutInfoFactory.create(source(version = "1.0.0-debug", code = 42, type = "debug"))
        assertEquals("1.0.0-debug", info.versionName)
        assertEquals(42L, info.buildNumber)
        assertEquals("Debug", info.buildType)
        assertEquals("com.patronhubdevs.mobilecleaner", info.applicationId)
        assertEquals("Android 14 (API 34)", info.androidVersion)
        assertEquals("PatronHubDevs Mobile Cleaner", info.appName)
    }

    @Test fun missingVersionNameIsShownAsUnknownNeverInvented() {
        assertEquals("Unknown", AboutInfoFactory.create(source(version = null)).versionName)
        assertEquals("Unknown", AboutInfoFactory.create(source(version = "  ")).versionName)
        assertNull(AboutInfoFactory.create(source(version = null)).releaseNotes)
    }

    // ---- product website

    @Test fun productWebsiteIsOmittedUntilAssigned() {
        assertNull("no product site is assigned to this app", ProductIdentity.WEBSITE)
        assertNull(AboutInfoFactory.create(source()).productWebsite)
        assertNull(AboutInfoFactory.create(source(), productWebsite = null).productWebsite)
    }

    @Test fun assignedProductWebsiteMustBeHttpsAndIsLabelledSeparately() {
        val ok = AboutInfoFactory.create(source(), productWebsite = "https://mobile-cleaner.example.com").productWebsite
        assertEquals(WebLink("Official Product Website", "https://mobile-cleaner.example.com"), ok)
        assertTrue(ok!!.label != Publisher.WEBSITE_LABEL && ok.url != Publisher.WEBSITE)
        assertNull(AboutInfoFactory.create(source(), productWebsite = "http://mobile-cleaner.example.com").productWebsite)
    }

    // ---- link safety

    @Test fun onlyWellFormedHttpsUrlsPass() {
        assertEquals("https://patronhubdevs.com", SafeLinks.httpsOrNull("https://patronhubdevs.com"))
        assertEquals("https://a.b/c?d=1", SafeLinks.httpsOrNull("  https://a.b/c?d=1 "))
        listOf(
            null, "", "http://patronhubdevs.com", "javascript:alert(1)", "intent://x#Intent;end", "file:///sdcard/x", "content://x/y",
            "ftp://x.y", "https://", "https:///path", "//patronhubdevs.com", "patronhubdevs.com", "https://user:pw@patronhubdevs.com",
            "https://exa mple.com", "https://a.b/\nx", "https://[bad",
        ).forEach { assertNull("rejected: $it", SafeLinks.httpsOrNull(it)) }
    }

    // ---- changelog / version mapping

    @Test fun releaseNotesMatchExactlyTheInstalledVersion() {
        assertEquals("1.0.0", AboutInfoFactory.create(source("1.0.0")).releaseNotes?.version)
        assertEquals("debug suffix maps to the same release", "1.0.0", AboutInfoFactory.create(source("1.0.0-debug")).releaseNotes?.version)
        assertNull("a newer version must not show 1.0.0 notes", AboutInfoFactory.create(source("2.0.0")).releaseNotes)
        assertNull("an unrelated version must not match by prefix", AboutInfoFactory.create(source("1.0.01")).releaseNotes)
        assertNull(ChangelogCatalog.forInstalled("0.9.0"))
    }

    @Test fun changelogIsWellFormed() {
        assertTrue(ChangelogCatalog.entries.isNotEmpty())
        assertEquals("one entry per version", ChangelogCatalog.entries.size, ChangelogCatalog.entries.map { it.version }.toSet().size)
        ChangelogCatalog.entries.forEach { e ->
            assertTrue(e.version.matches(Regex("\\d+\\.\\d+\\.\\d+")))
            assertTrue(e.sections.isNotEmpty())
            assertEquals("one section per kind", e.sections.size, e.sections.map { it.kind }.toSet().size)
            e.sections.forEach { s -> assertTrue(s.items.isNotEmpty() && s.items.all { it.isNotBlank() }) }
        }
    }

    @Test fun gradleVersionNameHasMatchingChangelog() {
        val props = listOf(File("version.properties"), File("../version.properties")).firstOrNull { it.exists() }
        assumeTrue("version.properties not reachable from the working directory", props != null)
        val versionName = Regex("""(?m)^VERSION_NAME=(.+)$""").find(props!!.readText())?.groupValues?.get(1)?.trim()
        assertNotNull("VERSION_NAME not found in ${props.path}", versionName)
        assertTrue("VERSION_CODE must be a positive integer", Regex("""(?m)^VERSION_CODE=([1-9]\d*)\s*$""").containsMatchIn(props.readText()))
        assertNotNull("add a ChangelogCatalog entry for $versionName", ChangelogCatalog.forInstalled(versionName!!))
    }

    // ---- copyright

    @Test fun copyrightUsesCurrentYearAndPublisherOnly() {
        assertEquals("© 2026 PatronHubDevs IT Services. All rights reserved.", Copyright.notice(2026))
        assertEquals("© 2031 PatronHubDevs IT Services. All rights reserved.", AboutInfoFactory.create(source(year = 2031)).copyright)
        assertFalse(Copyright.notice(2026).contains("Mobile Cleaner"))
    }

    @Test fun noLibVlcOrOtherUnrelatedTechnologyEntryExists() {
        val text = ChangelogCatalog.entries.joinToString { e -> e.sections.joinToString { it.items.joinToString() } }
        assertFalse(text.contains("VLC", ignoreCase = true))
    }
}
