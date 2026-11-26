package com.prince.clearit.core

import com.prince.clearit.core.storage.RemovalFlow
import com.prince.clearit.core.storage.RemovalState
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.FileSource
import com.prince.clearit.domain.model.TrashedItem
import com.prince.clearit.domain.repository.TrashRepository
import com.prince.clearit.testItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory stand-in for the Room-backed trash. */
class FakeTrash(var failWith: Exception? = null) : TrashRepository {
    val rows = MutableStateFlow<List<TrashedItem>>(emptyList())
    override fun observe(): Flow<List<TrashedItem>> = rows
    override suspend fun trashedIds() = rows.value.map { it.item.id }.toSet()
    override suspend fun moveToTrash(items: List<FileItem>) {
        failWith?.let { throw it }
        rows.value = rows.value + items.map { TrashedItem(it, 1L) }
    }
    override suspend fun restore(items: List<FileItem>) = forget(items.map { it.id })
    override suspend fun forget(ids: Collection<String>) { rows.value = rows.value.filterNot { it.item.id in ids } }
}

class RemovalFlowTest {
    private val a = testItem("a", 100)
    private val b = testItem("b", 200)
    private val saf = testItem("s", 50).copy(source = FileSource.SAF)

    private fun <T> withScope(block: suspend (CoroutineScope) -> T): T = runBlocking {
        val job = Job()
        try { block(CoroutineScope(job + Dispatchers.Unconfined)) } finally { job.cancel() }
    }

    @Test fun `removing moves files to Clearit's trash without any system dialog`() = withScope { scope ->
        val trash = FakeTrash(); val removed = mutableListOf<FileItem>()
        val flow = RemovalFlow(trash, scope, { removed += it }, {})
        flow.start(listOf(a, b, saf))
        val done = flow.state.value as RemovalState.Done
        assertEquals(listOf(a, b, saf), done.trashed)
        assertEquals(350L, done.trashedBytes)
        assertTrue(done.canUndo)
        assertEquals(setOf("a", "b", "s"), trash.trashedIds())
        assertEquals(listOf(a, b, saf), removed)
    }

    @Test fun `undo takes the last batch back out of the trash`() = withScope { scope ->
        val trash = FakeTrash(); val restored = mutableListOf<FileItem>()
        val flow = RemovalFlow(trash, scope, {}, { restored += it })
        flow.start(listOf(a)); flow.undo()
        assertEquals(RemovalState.Restored(1), flow.state.value)
        assertEquals(listOf(a), restored)
        assertTrue(trash.trashedIds().isEmpty())
    }

    @Test fun `a failure is reported and nothing is claimed as removed`() = withScope { scope ->
        val removed = mutableListOf<FileItem>()
        val flow = RemovalFlow(FakeTrash(RuntimeException("db")), scope, { removed += it }, {})
        flow.start(listOf(a))
        assertEquals(RemovalState.Failed, flow.state.value)
        assertTrue(removed.isEmpty())
    }

    @Test fun `a finished result does not block the next removal`() = withScope { scope ->
        val trash = FakeTrash()
        val flow = RemovalFlow(trash, scope, {}, {})
        flow.start(listOf(a)); flow.start(listOf(b))
        assertEquals(setOf("a", "b"), trash.trashedIds())
        assertFalse(flow.state.value is RemovalState.Working)
    }
}
