package com.prince.clearit.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "recent_files")
data class RecentFileEntity(@PrimaryKey val uri: String, val name: String, val mime: String?, val openedAt: Long)

@Entity(tableName = "favorite_files")
data class FavoriteEntity(@PrimaryKey val uri: String, val name: String, val mime: String?, val addedAt: Long)

/** Last position per file: PDF page, text line, or media position in ms. */
@Entity(tableName = "reader_state")
data class ReaderStateEntity(@PrimaryKey val uri: String, val position: Long, val updatedAt: Long)

@Entity(tableName = "bookmarks", indices = [Index("uri")])
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String, val position: Long, val label: String, val createdAt: Long,
)

@Dao
interface ReaderDao {
    @Query("SELECT * FROM recent_files ORDER BY openedAt DESC LIMIT 50")
    fun recents(): Flow<List<RecentFileEntity>>
    @Upsert suspend fun upsertRecent(entity: RecentFileEntity)
    @Query("DELETE FROM recent_files WHERE uri NOT IN (SELECT uri FROM recent_files ORDER BY openedAt DESC LIMIT 50)")
    suspend fun trimRecents()
    @Query("DELETE FROM recent_files") suspend fun clearRecents()

    @Query("SELECT * FROM favorite_files ORDER BY addedAt DESC") fun favorites(): Flow<List<FavoriteEntity>>
    @Query("SELECT EXISTS(SELECT 1 FROM favorite_files WHERE uri = :uri)") fun isFavorite(uri: String): Flow<Boolean>
    @Upsert suspend fun addFavorite(entity: FavoriteEntity)
    @Query("DELETE FROM favorite_files WHERE uri = :uri") suspend fun removeFavorite(uri: String)

    @Query("SELECT * FROM reader_state WHERE uri = :uri") suspend fun state(uri: String): ReaderStateEntity?
    @Upsert suspend fun saveState(entity: ReaderStateEntity)

    @Query("SELECT * FROM bookmarks WHERE uri = :uri ORDER BY position") fun bookmarks(uri: String): Flow<List<BookmarkEntity>>
    @Query("SELECT * FROM bookmarks WHERE uri = :uri AND position = :position LIMIT 1")
    suspend fun bookmarkAt(uri: String, position: Long): BookmarkEntity?
    @Insert suspend fun addBookmark(entity: BookmarkEntity)
    @Query("DELETE FROM bookmarks WHERE id = :id") suspend fun deleteBookmark(id: Long)
}
