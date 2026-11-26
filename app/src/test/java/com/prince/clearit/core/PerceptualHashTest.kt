package com.prince.clearit.core

import com.prince.clearit.core.hash.PerceptualHash
import com.prince.clearit.core.media.FileKinds
import com.prince.clearit.domain.model.FileKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerceptualHashTest {
    @Test fun `gradients give all-zero or all-one hashes`() {
        val rising = IntArray(72) { it % 9 * 10 }
        val falling = IntArray(72) { (8 - it % 9) * 10 }
        assertEquals(0L, PerceptualHash.dHash(rising))
        assertEquals(-1L, PerceptualHash.dHash(falling))
        assertEquals(64, PerceptualHash.hamming(0L, -1L))
    }

    @Test fun `flat image has zero laplacian variance and edges raise it`() {
        val flat = IntArray(100) { 128 }
        val checker = IntArray(100) { if ((it / 10 + it % 10) % 2 == 0) 0 else 255 }
        assertEquals(0f, PerceptualHash.laplacianVariance(flat, 10, 10), 0f)
        assertTrue(PerceptualHash.laplacianVariance(checker, 10, 10) > 1000f)
    }

    @Test fun `kinds classify by extension then mime`() {
        assertEquals(FileKind.APK, FileKinds.classify("a.apk", null))
        assertEquals(FileKind.DOCUMENT, FileKinds.classify("a.PDF", "application/pdf"))
        assertEquals(FileKind.PHOTO, FileKinds.classify("a.heic", "image/heic"))
        assertEquals(FileKind.ARCHIVE, FileKinds.classify("a.zip", "application/zip"))
        assertEquals(FileKind.OTHER, FileKinds.classify("a.bin", null))
    }
}
