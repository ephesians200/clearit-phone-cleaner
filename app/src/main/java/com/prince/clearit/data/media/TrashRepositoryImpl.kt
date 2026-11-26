package com.prince.clearit.data.media

import com.prince.clearit.data.db.TrashDao
import com.prince.clearit.data.db.toTrashEntity
import com.prince.clearit.data.db.toTrashedItem
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.TrashedItem
import com.prince.clearit.domain.repository.TrashRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Clearit's own trash, kept in the app database. Moving to trash and restoring never touch the files themselves,
 * so they cannot fail on any phone; real deletion happens later through [FileEraserImpl].
 */
@Singleton
class TrashRepositoryImpl @Inject constructor(
    private val dao: TrashDao,
    @IoDispatcher private val io: CoroutineDispatcher,
) : TrashRepository {

    override fun observe(): Flow<List<TrashedItem>> = dao.observeAll().map { rows -> rows.map { it.toTrashedItem() } }

    override suspend fun trashedIds(): Set<String> = withContext(io) { dao.ids().toHashSet() }

    override suspend fun moveToTrash(items: List<FileItem>) = withContext(io) {
        val now = System.currentTimeMillis()
        dao.upsertAll(items.map { it.toTrashEntity(now) })
    }

    override suspend fun restore(items: List<FileItem>) = forget(items.map { it.id })

    // SQLite caps the number of bound variables per statement, so large batches are split.
    override suspend fun forget(ids: Collection<String>) = withContext(io) {
        ids.distinct().chunked(500).forEach { dao.delete(it) }
    }
}
