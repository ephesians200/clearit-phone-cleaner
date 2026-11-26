package com.prince.clearit.domain

import com.prince.clearit.domain.model.CompressionPreset
import com.prince.clearit.domain.model.CustomOptions
import com.prince.clearit.domain.model.VideoSource
import com.prince.clearit.domain.usecase.CompressionPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressionPlannerTest {
    private fun src(w: Int, h: Int, bps: Int, ms: Long = 60_000, size: Long = 300_000_000) =
        VideoSource("content://v", "v.mp4", size, ms, w, h, bps)

    @Test fun `4K source with Balanced goes to 720p at 2_5 Mbps and shrinks`() {
        val p = CompressionPlanner.plan(src(3840, 2160, 40_000_000), CompressionPreset.BALANCED)
        assertEquals(1280, p.targetWidth); assertEquals(720, p.targetHeight)
        assertEquals(2_500_000, p.videoBitrate)
        assertTrue(p.scales && p.likelyShrinks)
        assertEquals((2_500_000 + 128_000L) * 60_000 / 8000, p.estimatedBytes)
    }

    @Test fun `never upscales and never exceeds the source bit rate`() {
        val p = CompressionPlanner.plan(src(854, 480, 1_000_000, size = 7_500_000), CompressionPreset.HIGH)
        assertEquals(480, p.targetHeight); assertFalse(p.scales)
        assertTrue(p.videoBitrate <= (1_000_000 - 128_000) * 0.9)
    }

    @Test fun `dimensions are always even`() {
        val p = CompressionPlanner.plan(src(1001, 563, 8_000_000), CompressionPreset.SMALL)
        assertEquals(0, p.targetWidth % 2); assertEquals(0, p.targetHeight % 2)
    }

    @Test fun `portrait video keeps its aspect ratio`() {
        val p = CompressionPlanner.plan(src(1080, 1920, 12_000_000), CompressionPreset.BALANCED)
        assertEquals(720, p.targetHeight) // height is the limiting side for this preset
        assertEquals(404, p.targetWidth)
    }

    @Test fun `custom options are clamped and still capped by the source`() {
        val high = CompressionPlanner.plan(src(1920, 1080, 20_000_000), CompressionPreset.CUSTOM, CustomOptions(480, 999_999))
        assertEquals(480, high.targetHeight)
        assertEquals(12_000_000.coerceAtMost((20_000_000 - 128_000) * 9 / 10), high.videoBitrate.coerceAtMost(12_000_000))
        val low = CompressionPlanner.plan(src(1920, 1080, 0), CompressionPreset.CUSTOM, CustomOptions(720, 1))
        assertEquals(CompressionPlanner.MIN_KBPS * 1000, low.videoBitrate)
    }

    @Test fun `unknown duration gives no estimate and unknown source gives a sane plan`() {
        val p = CompressionPlanner.plan(src(0, 0, 0, ms = 0), CompressionPreset.BALANCED)
        assertNull(p.estimatedBytes); assertFalse(p.likelyShrinks); assertEquals(720, p.targetHeight)
    }

    @Test fun `already tiny video is flagged as unlikely to shrink`() {
        val p = CompressionPlanner.plan(src(640, 360, 700_000, ms = 60_000, size = 4_000_000), CompressionPreset.SMALL)
        assertFalse(p.likelyShrinks)
    }

    @Test fun `custom 4K keeps a 4K source at full size with a high bit rate`() {
        val p = CompressionPlanner.plan(src(3840, 2160, 60_000_000), CompressionPreset.CUSTOM, CustomOptions(2160, 20_000))
        assertEquals(2160, p.targetHeight); assertEquals(3840, p.targetWidth)
        assertFalse(p.scales)
        assertEquals(20_000_000, p.videoBitrate)
    }

    @Test fun `custom 2K scales a 4K source to 1440p`() {
        val p = CompressionPlanner.plan(src(3840, 2160, 60_000_000), CompressionPreset.CUSTOM, CustomOptions(1440, 10_000))
        assertEquals(1440, p.targetHeight); assertEquals(2560, p.targetWidth)
        assertTrue(p.scales)
    }

    @Test fun `4K and 2K are never used to enlarge a smaller video`() {
        val p = CompressionPlanner.plan(src(1920, 1080, 12_000_000), CompressionPreset.CUSTOM, CustomOptions(2160, 20_000))
        assertEquals(1080, p.targetHeight); assertFalse(p.scales)
    }

    @Test fun `plan is capped to what the phone encoder supports`() {
        val p = CompressionPlanner.plan(src(3840, 2160, 60_000_000), CompressionPreset.CUSTOM, CustomOptions(2160, 20_000), maxEncodeHeight = 1080)
        assertEquals(1080, p.targetHeight); assertTrue(p.scales)
    }

    @Test fun `custom heights include 2K and 4K and each has a usable bit rate range`() {
        assertTrue(2160 in CompressionPlanner.customHeights && 1440 in CompressionPlanner.customHeights)
        for (h in CompressionPlanner.customHeights) {
            assertTrue(CompressionPlanner.suggestedKbps(h) in CompressionPlanner.MIN_KBPS..CompressionPlanner.maxKbps(h))
            assertTrue(CompressionPlanner.maxKbps(h) <= CompressionPlanner.MAX_KBPS)
        }
    }
}
