package com.patronhubdevs.mobilecleaner.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.patronhubdevs.mobilecleaner.data.db.AppDatabase
import com.patronhubdevs.mobilecleaner.data.db.DeletionAuditEntity
import com.patronhubdevs.mobilecleaner.data.db.HashCacheEntity
import com.patronhubdevs.mobilecleaner.data.db.MIGRATION_1_2
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real SQLite + real Room. A version-1 database is created with raw SQL exactly as the Phase 1 entities
 * define it (no exported schema JSON is needed), then opened through Room with [MIGRATION_1_2]. Room itself
 * validates every table against the current entities when the database opens, so a wrong migration fails here.
 *
 * Run on a device/emulator: ./gradlew connectedDebugAndroidTest
 */
@RunWith(AndroidJUnit4::class)
class RoomMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-test.db"

    @Before fun clean() { context.deleteDatabase(name) }
    @After fun cleanup() { context.deleteDatabase(name) }

    private fun createVersion1() {
        val helper = object : SQLiteOpenHelper(context, name, null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE `authorized_folders` (`id` TEXT NOT NULL, `uri` TEXT NOT NULL, `displayName` TEXT NOT NULL, `isCleanupTarget` INTEGER NOT NULL, `addedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE `scan_summaries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `finishedAtMillis` INTEGER NOT NULL, `durationMillis` INTEGER NOT NULL, `scannedCount` INTEGER NOT NULL, `inaccessibleCount` INTEGER NOT NULL, `itemCount` INTEGER NOT NULL, `reclaimableBytes` INTEGER NOT NULL, `categories` TEXT NOT NULL)")
                db.execSQL("INSERT INTO authorized_folders VALUES ('f1','content://com.android.externalstorage.documents/tree/primary%3ADownload','Download',1,1700000000000)")
                db.execSQL("INSERT INTO scan_summaries (finishedAtMillis,durationMillis,scannedCount,inaccessibleCount,itemCount,reclaimableBytes,categories) VALUES (1700000001000,1500,1234,2,17,987654321,'CACHE:3:100')")
            }
            override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) = Unit
        }
        helper.writableDatabase.close()
        helper.close()
    }

    private fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(MIGRATION_1_2).build()

    private suspend fun <T> withDb(block: suspend (AppDatabase) -> T): T {
        val db = open()
        try { return block(db) } finally { db.close() }
    }

    @Test fun migrationPreservesFoldersAndHistoryAndValidatesSchema() = runBlocking {
        createVersion1()
        val db = open()
        val folders = db.folderDao().getAll()
        assertEquals(1, folders.size)
        assertEquals("Download", folders[0].displayName)
        assertEquals(true, folders[0].isCleanupTarget)
        assertNotNull(db.query("SELECT 1 FROM scan_summaries WHERE reclaimableBytes = 987654321", null).use { if (it.moveToFirst()) 1 else null })
        db.close()
    }

    @Test fun newTablesWorkAndSurviveReopen() = runBlocking {
        createVersion1()
        withDb { db ->
            db.auditDao().insertAll(listOf(DeletionAuditEntity(timestampMillis = 1, operation = "cleaner", name = "a.tmp", relativePath = "Download/a.tmp", sizeBytes = 10, outcome = "DELETED", reason = null)))
            db.hashCacheDao().put(HashCacheEntity("content://x", 5, 6, "ab".repeat(32), 7))
        }
        withDb { db ->
            assertEquals(1, db.folderDao().getAll().size)
            assertEquals("ab".repeat(32), db.hashCacheDao().get("content://x")?.sha256)
            assertNull(db.hashCacheDao().get("content://missing"))
        }
    }

    @Test fun freshDatabaseCreatesCurrentSchema() = runBlocking {
        withDb { db ->
            assertEquals(0, db.folderDao().getAll().size)
            db.auditDao().trim(10)
        }
    }
}
