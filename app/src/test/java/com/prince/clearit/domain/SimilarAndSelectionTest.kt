package com.prince.clearit.domain

import com.prince.clearit.domain.usecase.KeepRule
import com.prince.clearit.domain.usecase.LargeFilter
import com.prince.clearit.domain.usecase.LargeFiles
import com.prince.clearit.domain.usecase.LargeSort
import com.prince.clearit.domain.usecase.PhotoSignature
import com.prince.clearit.domain.usecase.SameNameFinder
import com.prince.clearit.domain.usecase.SimilarPhotoGrouper
import com.prince.clearit.domain.usecase.SmartSelection
import com.prince.clearit.domain.model.FileKind
import com.prince.clearit.testItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarPhotoGrouperTest {
    @Test fun `near hashes cluster and distant ones do not`() {
        val base = 0x0F0F_0F0F_0F0F_0F0FL
        val sigs = listOf(
            PhotoSignature(testItem("a", modified = 1), base, 100f),
            PhotoSignature(testItem("b", modified = 2), base xor 0b101L, 300f), // 2 bits away
            PhotoSignature(testItem("c", modified = 3), base.inv(), 100f),      // 64 bits away
        )
        val g = SimilarPhotoGrouper.group(sigs).single()
        assertEquals(setOf("a", "b"), g.items.map { it.id }.toSet())
        assertEquals("b", g.suggestedKeepId) // sharpest
    }

    @Test fun `identical hashes group and blur is flagged`() {
        val sigs = listOf(
            PhotoSignature(testItem("a"), 5L, 10f), PhotoSignature(testItem("b"), 5L, 200f),
        )
        val g = SimilarPhotoGrouper.group(sigs).single()
        assertEquals(setOf("a"), g.blurryIds)
    }

    @Test fun `hashes differing by 7 bits across chunks are still found`() {
        val a = 0L
        val b = 0b1111111L shl 8 // 7 bits, all in one chunk; other 7 chunks identical
        assertEquals(1, SimilarPhotoGrouper.group(listOf(PhotoSignature(testItem("a"), a, 1f), PhotoSignature(testItem("b"), b, 1f)), 7).size)
    }
}

class SmartSelectionTest {
    private val g = SameNameFinder.find(
        listOf(testItem("a", modified = 1, name = "r.pdf", kind = FileKind.DOCUMENT),
            testItem("b", modified = 2, name = "r (1).pdf", kind = FileKind.DOCUMENT),
            testItem("c", modified = 3, name = "r (2).pdf", kind = FileKind.DOCUMENT)),
    ).single()

    @Test fun `same-name copies are normalised`() {
        assertEquals("report.pdf", SameNameFinder.normalize("Report (1).pdf"))
        assertEquals("a.jpg", SameNameFinder.normalize("Copy of a - Copy.jpg"))
        assertTrue(SameNameFinder.find(listOf(testItem("x", name = "a.jpg"), testItem("y", name = "a.jpg"))).isEmpty())
    }

    @Test fun `keep newest and oldest always leave exactly one`() {
        assertEquals(setOf("a", "b"), SmartSelection.selectForRemoval(listOf(g), KeepRule.NEWEST))
        assertEquals(setOf("b", "c"), SmartSelection.selectForRemoval(listOf(g), KeepRule.OLDEST))
    }

    @Test fun `cannot select every copy`() {
        assertFalse(SmartSelection.wouldRemoveAll(g, setOf("a"), "b"))
        assertTrue(SmartSelection.wouldRemoveAll(g, setOf("a", "b"), "c"))
        assertFalse(SmartSelection.wouldRemoveAll(g, setOf("a", "b", "c"), "c")) // deselecting is always fine
    }
}

class LargeFilesTest {
    private val now = 100L * 24 * 3600
    private val items = listOf(
        testItem("v", 500, 1, kind = FileKind.VIDEO, path = "Movies/"),
        testItem("d", 900, 2, kind = FileKind.DOCUMENT, path = "Download/"),
        testItem("old", 50, 1, path = "Pictures/Screenshots/"),
        testItem("new", 60, now - 10, path = "Pictures/Screenshots/"),
    )

    @Test fun `sorts and filters`() {
        assertEquals(listOf("d", "v", "new", "old"), LargeFiles.apply(items, LargeFilter.ALL, LargeSort.SIZE, now).map { it.id })
        assertEquals(listOf("d"), LargeFiles.apply(items, LargeFilter.DOWNLOADS, LargeSort.SIZE, now).map { it.id })
        assertEquals(listOf("old"), LargeFiles.apply(items, LargeFilter.OLD_SCREENSHOTS, LargeSort.SIZE, now).map { it.id })
    }
}
