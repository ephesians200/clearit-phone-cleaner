package com.prince.clearit.data.reader

import com.prince.clearit.data.db.BookmarkEntity
import com.prince.clearit.data.db.FavoriteEntity
import com.prince.clearit.data.db.ReaderDao
import com.prince.clearit.data.db.ReaderStateEntity
import com.prince.clearit.data.db.RecentFileEntity
import com.prince.clearit.domain.model.Bookmark
import com.prince.clearit.domain.model.ReaderTarget
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class ReaderRepository @Inject constructor(private val dao: ReaderDao) {
    val recents: Flow<List<ReaderTarget>> = dao.recents().map { l -> l.map { ReaderTarget(it.uri, it.name, it.mime) } }
    val favorites: Flow<List<ReaderTarget>> = dao.favorites().map { l -> l.map { ReaderTarget(it.uri, it.name, it.mime) } }

    suspend fun recordOpen(t: ReaderTarget) {
        dao.upsertRecent(RecentFileEntity(t.uri, t.name, t.mime, System.currentTimeMillis()))
        dao.trimRecents()
    }

    suspend fun clearRecents() = dao.clearRecents()

    fun isFavorite(uri: String): Flow<Boolean> = dao.isFavorite(uri)

    suspend fun setFavorite(t: ReaderTarget, favorite: Boolean) {
        if (favorite) dao.addFavorite(FavoriteEntity(t.uri, t.name, t.mime, System.currentTimeMillis())) else dao.removeFavorite(t.uri)
    }

    suspend fun savedPosition(uri: String): Long? = dao.state(uri)?.position
    suspend fun savePosition(uri: String, position: Long) = dao.saveState(ReaderStateEntity(uri, position, System.currentTimeMillis()))

    fun bookmarks(uri: String): Flow<List<Bookmark>> = dao.bookmarks(uri).map { l -> l.map { Bookmark(it.id, it.position, it.label) } }

    suspend fun deleteBookmark(id: Long) = dao.deleteBookmark(id)

    /** Adds a bookmark at [position], or removes it if one already exists there. */
    suspend fun toggleBookmark(uri: String, position: Long, label: String) {
        val existing = dao.bookmarkAt(uri, position)
        if (existing != null) dao.deleteBookmark(existing.id)
        else dao.addBookmark(BookmarkEntity(uri = uri, position = position, label = label, createdAt = System.currentTimeMillis()))
    }
}
