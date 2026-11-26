package com.prince.clearit.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.FileKind
import com.prince.clearit.domain.model.FileSource
import com.prince.clearit.domain.model.TrashedItem
import kotlinx.coroutines.flow.Flow

/** One row per file in Clearit's trash. [id] is FileItem.id. Everything needed to show and later delete the file is kept. */
@Entity(tableName = "trash_items")
data class TrashEntity(
    @PrimaryKey val id: String,
    val uri: String,
    val name: String,
    val size: Long,
    val dateModifiedSec: Long,
    val mime: String?,
    val kind: String,
    val source: String,
    val relativePath: String?,
    val durationMs: Long?,
    val trashedAtMs: Long,
)

@Dao
interface TrashDao {
    @Query("SELECT * FROM trash_items ORDER BY trashedAtMs DESC, name ASC")
    fun observeAll(): Flow<List<TrashEntity>>

    @Query("SELECT id FROM trash_items")
    suspend fun ids(): List<String>

    @Upsert suspend fun upsertAll(rows: List<TrashEntity>)

    @Query("DELETE FROM trash_items WHERE id IN (:ids)")
    suspend fun delete(ids: List<String>)
}

fun FileItem.toTrashEntity(nowMs: Long) = TrashEntity(
    id = id, uri = uri, name = name, size = size, dateModifiedSec = dateModifiedSec, mime = mime,
    kind = kind.name, source = source.name, relativePath = relativePath, durationMs = durationMs, trashedAtMs = nowMs,
)

fun TrashEntity.toTrashedItem() = TrashedItem(
    item = FileItem(
        id = id, uri = uri, name = name, size = size, dateModifiedSec = dateModifiedSec, mime = mime,
        kind = runCatching { FileKind.valueOf(kind) }.getOrDefault(FileKind.OTHER),
        source = runCatching { FileSource.valueOf(source) }.getOrDefault(FileSource.MEDIASTORE),
        relativePath = relativePath, durationMs = durationMs,
    ),
    trashedAtMs = trashedAtMs,
)
