package com.prince.clearit.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert

/**
 * Cached hashes keyed by file id + size + modified date: if any of the three changes the row no longer matches,
 * so stale hashes are never reused. [key] is FileItem.id (MediaStore IDs collide across tables, so it is a string).
 */
@Entity(tableName = "hash_cache", primaryKeys = ["key", "size", "dateModified"])
data class HashCacheEntity(
    val key: String,
    val size: Long,
    val dateModified: Long,
    val partialHash: String? = null,
    val fullHash: String? = null,
    val perceptualHash: Long? = null,
    val sharpness: Float? = null,
)

@Dao
interface HashCacheDao {
    @Query("SELECT * FROM hash_cache WHERE `key` = :key AND size = :size AND dateModified = :dateModified")
    suspend fun find(key: String, size: Long, dateModified: Long): HashCacheEntity?

    @Upsert
    suspend fun upsert(entity: HashCacheEntity)

    @Query("DELETE FROM hash_cache")
    suspend fun clear()
}

@Database(
    entities = [
        HashCacheEntity::class, RecentFileEntity::class, FavoriteEntity::class,
        ReaderStateEntity::class, BookmarkEntity::class, TrashEntity::class,
    ],
    version = 3, // debug builds rebuild the DB on a version bump; release builds use the migrations in AppModule
    exportSchema = false,
)
abstract class ClearitDatabase : RoomDatabase() {
    abstract fun hashCacheDao(): HashCacheDao
    abstract fun readerDao(): ReaderDao
    abstract fun trashDao(): TrashDao
}
