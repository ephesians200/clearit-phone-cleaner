package com.prince.clearit.domain

import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.repository.FileHasher
import com.prince.clearit.domain.usecase.ExactDuplicateFinder
import com.prince.clearit.testItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeHasher(val content: Map<String, String>, val partialOnly: Set<String> = emptySet()) : FileHasher {
    val partialCalls = mutableListOf<String>()
    val fullCalls = mutableListOf<String>()
    override suspend fun partialHash(item: FileItem): String? { partialCalls += item.id; return content[item.id]?.take(3) }
    override suspend fun fullHash(item: FileItem): String? { fullCalls += item.id; return content[item.id] }
}

class ExactDuplicateFinderTest {
    private val big = 10L * FileHasher.PARTIAL_BYTES

    @Test fun `unique sizes are never hashed`() = runTest {
        val h = FakeHasher(emptyMap())
        val groups = ExactDuplicateFinder(h).find(listOf(testItem("a", 1), testItem("b", 2)))
        assertTrue(groups.isEmpty()); assertTrue(h.partialCalls.isEmpty())
    }

    @Test fun `large files with equal partial but different content are split by full hash`() = runTest {
        val h = FakeHasher(mapOf("a" to "abcX", "b" to "abcX", "c" to "abcY"))
        val items = listOf(testItem("a", big, 3), testItem("b", big, 1), testItem("c", big, 2))
        val groups = ExactDuplicateFinder(h).find(items)
        assertEquals(1, groups.size)
        assertEquals(listOf("b", "a"), groups[0].items.map { it.id }) // sorted oldest first
        assertEquals("b", groups[0].suggestedKeepId)
        assertEquals(3, h.fullCalls.size)
    }

    @Test fun `small files skip the full hash because partial covers them`() = runTest {
        val h = FakeHasher(mapOf("a" to "xyz", "b" to "xyz"))
        val groups = ExactDuplicateFinder(h).find(listOf(testItem("a", 50), testItem("b", 50)))
        assertEquals(1, groups.size); assertTrue(h.fullCalls.isEmpty())
    }

    @Test fun `unreadable files are ignored and zero-byte files skipped`() = runTest {
        val h = FakeHasher(mapOf("a" to "xyz"))
        val groups = ExactDuplicateFinder(h).find(listOf(testItem("a", 50), testItem("b", 50), testItem("z1", 0), testItem("z2", 0)))
        assertTrue(groups.isEmpty())
    }

    @Test fun `reclaimable bytes exclude the kept copy`() = runTest {
        val h = FakeHasher(mapOf("a" to "xyz", "b" to "xyz", "c" to "xyz"))
        val g = ExactDuplicateFinder(h).find(listOf(testItem("a", 50), testItem("b", 50), testItem("c", 50))).single()
        assertEquals(100L, g.reclaimableBytes)
    }
}
