package com.patronhubdevs.mobilecleaner.domain

import com.patronhubdevs.mobilecleaner.DAY
import com.patronhubdevs.mobilecleaner.NOW
import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.AppEntry
import com.patronhubdevs.mobilecleaner.domain.model.AppFilter
import com.patronhubdevs.mobilecleaner.domain.model.AppListOps
import com.patronhubdevs.mobilecleaner.domain.model.AppQuery
import com.patronhubdevs.mobilecleaner.domain.model.AppSettings
import com.patronhubdevs.mobilecleaner.domain.model.AppSort
import com.patronhubdevs.mobilecleaner.domain.model.CategorySummaryCodec
import com.patronhubdevs.mobilecleaner.domain.model.CategoryTotal
import com.patronhubdevs.mobilecleaner.domain.model.CleanerCategory
import com.patronhubdevs.mobilecleaner.domain.model.ItemSelection
import com.patronhubdevs.mobilecleaner.domain.model.UnusedAppPolicy
import com.patronhubdevs.mobilecleaner.permissions.DeleteStrategy
import com.patronhubdevs.mobilecleaner.permissions.MediaAccessLevel
import com.patronhubdevs.mobilecleaner.permissions.StoragePermissionPolicy as P
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemSelectionTest {
    private val items = listOf(fileItem("a", 10), fileItem("b", 20), fileItem("c", 30))

    @Test fun individualAndBatchSelection() {
        var s = ItemSelection()
        s = s.toggle("id:a")
        assertTrue(s.contains("id:a"))
        s = s.toggle("id:a")
        assertFalse(s.contains("id:a"))
        s = s.selectAll(items.map { it.id })
        assertEquals(3, s.size)
        assertEquals(60, s.selectedBytes(items))
        s = s.deselect(listOf("id:b"))
        assertEquals(listOf("id:a", "id:c"), s.selectedItems(items).map { it.id })
        assertEquals(0, s.clear().size)
    }

    @Test fun retainOnlyDropsStaleIds() {
        val s = ItemSelection(setOf("id:a", "gone")).retainOnly(setOf("id:a", "id:b"))
        assertEquals(setOf("id:a"), s.ids)
    }
}

class StoragePermissionPolicyTest {
    @Test fun requestablePermissionsPerApiLevel() {
        assertEquals(listOf(P.READ_EXTERNAL_STORAGE), P.requestable(26))
        assertEquals(listOf(P.READ_EXTERNAL_STORAGE), P.requestable(32))
        assertEquals(3, P.requestable(33).size)
        assertTrue(P.READ_MEDIA_VISUAL_USER_SELECTED in P.requestable(34))
        assertFalse(P.READ_MEDIA_VISUAL_USER_SELECTED in P.requestable(33))
    }

    @Test fun legacyAccess() {
        assertEquals(MediaAccessLevel.FULL, P.evaluate(30, setOf(P.READ_EXTERNAL_STORAGE)))
        assertEquals(MediaAccessLevel.NONE, P.evaluate(30, emptySet()))
    }

    @Test fun granularAccessFullPartialNone() {
        val all = setOf(P.READ_MEDIA_IMAGES, P.READ_MEDIA_VIDEO, P.READ_MEDIA_AUDIO)
        assertEquals(MediaAccessLevel.FULL, P.evaluate(33, all))
        assertEquals(MediaAccessLevel.PARTIAL, P.evaluate(33, setOf(P.READ_MEDIA_IMAGES)))
        assertEquals(MediaAccessLevel.NONE, P.evaluate(33, emptySet()))
        assertEquals(MediaAccessLevel.NONE, P.evaluate(33, setOf(P.READ_EXTERNAL_STORAGE)))
    }

    @Test fun selectedPhotosAccessOnAndroid14IsPartial() {
        assertEquals(MediaAccessLevel.PARTIAL, P.evaluate(34, setOf(P.READ_MEDIA_VISUAL_USER_SELECTED)))
        assertEquals(MediaAccessLevel.NONE, P.evaluate(33, setOf(P.READ_MEDIA_VISUAL_USER_SELECTED)))
    }

    @Test fun revokedPermissionsDowngradeAccess() {
        val granted = mutableSetOf(P.READ_MEDIA_IMAGES, P.READ_MEDIA_VIDEO, P.READ_MEDIA_AUDIO)
        assertEquals(MediaAccessLevel.FULL, P.evaluate(34, granted))
        granted.remove(P.READ_MEDIA_VIDEO)
        assertEquals(MediaAccessLevel.PARTIAL, P.evaluate(34, granted))
        granted.clear()
        assertEquals(MediaAccessLevel.NONE, P.evaluate(34, granted))
    }

    @Test fun deleteStrategyPerApiLevel() {
        assertEquals(DeleteStrategy.DIRECT, P.deleteStrategy(26))
        assertEquals(DeleteStrategy.DIRECT, P.deleteStrategy(28))
        assertEquals(DeleteStrategy.RECOVERABLE_EXCEPTION, P.deleteStrategy(29))
        assertEquals(DeleteStrategy.BATCH_CONSENT_REQUEST, P.deleteStrategy(30))
        assertEquals(DeleteStrategy.BATCH_CONSENT_REQUEST, P.deleteStrategy(35))
        assertFalse(P.securityExceptionMeansConsent(28))
        assertTrue(P.securityExceptionMeansConsent(33))
    }
}

class AppModelsTest {
    private fun app(
        pkg: String, label: String = pkg, system: Boolean = false, size: Long? = null,
        installed: Long = NOW - 300 * DAY, lastUsed: Long? = null,
    ) = AppEntry(pkg, label, "1.0", 1, system, false, true, installed, installed, size, lastUsed)

    @Test fun filtersByTypeAndText() {
        val apps = listOf(app("com.a", "Alpha"), app("com.b", "Beta", system = true), app("com.gamma", "Gamma"))
        assertEquals(listOf("Alpha", "Gamma"), AppListOps.apply(apps, AppQuery(filter = AppFilter.USER)).map { it.label })
        assertEquals(listOf("Beta"), AppListOps.apply(apps, AppQuery(filter = AppFilter.SYSTEM)).map { it.label })
        assertEquals(listOf("Gamma"), AppListOps.apply(apps, AppQuery(text = "GAM", filter = AppFilter.ALL)).map { it.label })
        assertEquals(listOf("Gamma"), AppListOps.apply(apps, AppQuery(text = "com.gamma", filter = AppFilter.ALL)).map { it.label })
    }

    @Test fun unavailableSizesSortLastAndAreNeverZero() {
        val apps = listOf(app("a", size = null), app("b", size = 500), app("c", size = 10))
        val sorted = AppListOps.apply(apps, AppQuery(filter = AppFilter.ALL, sort = AppSort.SIZE))
        assertEquals(listOf("b", "c", "a"), sorted.map { it.packageName })
        assertNull(sorted.last().sizeBytes)
    }

    @Test fun unusedDetectionRequiresReliableUsageData() {
        val stale = app("a", lastUsed = NOW - 120 * DAY)
        assertNull("no usage access", UnusedAppPolicy.isPotentiallyUnused(stale, NOW, 60, false, 90))
        assertNull("window shorter than threshold", UnusedAppPolicy.isPotentiallyUnused(stale, NOW, 60, true, 30))
        assertNull("system apps are never judged", UnusedAppPolicy.isPotentiallyUnused(app("s", system = true), NOW, 60, true, 90))
        assertEquals(true, UnusedAppPolicy.isPotentiallyUnused(stale, NOW, 60, true, 90))
        assertEquals(false, UnusedAppPolicy.isPotentiallyUnused(app("b", lastUsed = NOW - 5 * DAY), NOW, 60, true, 90))
        assertEquals(true, UnusedAppPolicy.isPotentiallyUnused(app("c", lastUsed = null), NOW, 60, true, 90))
    }

    @Test fun recentlyInstalledAppsAreNotFlaggedUnused() {
        assertEquals(false, UnusedAppPolicy.isPotentiallyUnused(app("n", installed = NOW - 3 * DAY), NOW, 60, true, 90))
    }
}

class SettingsAndCodecTest {
    @Test fun settingsAreSanitized() {
        val s = AppSettings(largeFileThresholdMb = -5, oldApkAgeDays = 0, oldDownloadAgeDays = 99_999, unusedAppDays = 1).sanitized()
        assertEquals(1, s.largeFileThresholdMb)
        assertEquals(1, s.oldApkAgeDays)
        assertEquals(3650, s.oldDownloadAgeDays)
        assertEquals(7, s.unusedAppDays)
    }

    @Test fun scanConfigConvertsMegabytes() {
        assertEquals(100L * 1024 * 1024, AppSettings().toScanConfig(emptySet()).largeFileThresholdBytes)
    }

    @Test fun codecRoundTripsAndIgnoresGarbage() {
        val map = mapOf(CleanerCategory.TEMP_FILE to CategoryTotal(3, 1024), CleanerCategory.LARGE_FILE to CategoryTotal(1, 9_999_999_999L))
        assertEquals(map, CategorySummaryCodec.decode(CategorySummaryCodec.encode(map)))
        assertEquals(emptyMap<CleanerCategory, CategoryTotal>(), CategorySummaryCodec.decode(""))
        val tolerant = CategorySummaryCodec.decode("BOGUS:1:2;TEMP_FILE:x:2;EMPTY_FILE:2:4;broken")
        assertEquals(mapOf(CleanerCategory.EMPTY_FILE to CategoryTotal(2, 4)), tolerant)
    }
}
