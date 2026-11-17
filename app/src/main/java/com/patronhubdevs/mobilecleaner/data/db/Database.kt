package com.patronhubdevs.mobilecleaner.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "authorized_folders")
data class FolderEntity(
    @PrimaryKey val id: String,
    val uri: String,
    val displayName: String,
    val isCleanupTarget: Boolean,
    val addedAtMillis: Long,
)

/** Aggregate numbers only. File names and paths are never written to the database. */
@Entity(tableName = "scan_summaries")
data class ScanSummaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val finishedAtMillis: Long,
    val durationMillis: Long,
    val scannedCount: Int,
    val inaccessibleCount: Int,
    val itemCount: Int,
    val reclaimableBytes: Long,
    val categories: String,
)

@Dao
interface FolderDao {
    @Query("SELECT * FROM authorized_folders ORDER BY addedAtMillis")
    fun observeAll(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM authorized_folders ORDER BY addedAtMillis")
    suspend fun getAll(): List<FolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FolderEntity)

    @Query("DELETE FROM authorized_folders WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE authorized_folders SET isCleanupTarget = :enabled WHERE id = :id")
    suspend fun setCleanupTarget(id: String, enabled: Boolean)
}

@Dao
interface ScanSummaryDao {
    @Query("SELECT * FROM scan_summaries ORDER BY finishedAtMillis DESC LIMIT 1")
    fun observeLatest(): Flow<ScanSummaryEntity?>

    @Insert
    suspend fun insert(entity: ScanSummaryEntity)

    @Query("DELETE FROM scan_summaries WHERE id NOT IN (SELECT id FROM scan_summaries ORDER BY finishedAtMillis DESC LIMIT :keep)")
    suspend fun trim(keep: Int)

    @Query("DELETE FROM scan_summaries")
    suspend fun clear()
}

/** Local deletion history. Relative path only (never an absolute path or URI); clearable from Settings. */
@Entity(tableName = "deletion_audit")
data class DeletionAuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMillis: Long,
    val operation: String,
    val name: String,
    val relativePath: String,
    val sizeBytes: Long,
    val outcome: String,
    val reason: String?,
)

/** SHA-256 cache keyed by file identity; an entry is only valid while size and modification time match. */
@Entity(tableName = "hash_cache")
data class HashCacheEntity(
    @PrimaryKey val uri: String,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val sha256: String,
    val cachedAtMillis: Long,
)

@Dao
interface DeletionAuditDao {
    @Insert
    suspend fun insertAll(entries: List<DeletionAuditEntity>)

    @Query("SELECT * FROM deletion_audit ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<DeletionAuditEntity>>

    @Query("DELETE FROM deletion_audit WHERE id NOT IN (SELECT id FROM deletion_audit ORDER BY timestampMillis DESC, id DESC LIMIT :keep)")
    suspend fun trim(keep: Int)

    @Query("DELETE FROM deletion_audit")
    suspend fun clear()
}

@Dao
interface HashCacheDao {
    @Query("SELECT * FROM hash_cache WHERE uri = :uri")
    suspend fun get(uri: String): HashCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: HashCacheEntity)

    @Query("DELETE FROM hash_cache WHERE cachedAtMillis < :olderThanMillis")
    suspend fun prune(olderThanMillis: Long)
}

@Database(
    entities = [FolderEntity::class, ScanSummaryEntity::class, DeletionAuditEntity::class, HashCacheEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
    abstract fun scanSummaryDao(): ScanSummaryDao
    abstract fun auditDao(): DeletionAuditDao
    abstract fun hashCacheDao(): HashCacheDao
}

/** Additive only: existing folders and scan history are preserved. Never use destructive migration. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `deletion_audit` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`timestampMillis` INTEGER NOT NULL, `operation` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                "`relativePath` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `outcome` TEXT NOT NULL, `reason` TEXT)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `hash_cache` (`uri` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, " +
                "`lastModifiedMillis` INTEGER NOT NULL, `sha256` TEXT NOT NULL, `cachedAtMillis` INTEGER NOT NULL, " +
                "PRIMARY KEY(`uri`))",
        )
    }
}
