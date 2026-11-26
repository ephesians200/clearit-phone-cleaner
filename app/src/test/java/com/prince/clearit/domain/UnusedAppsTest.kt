package com.prince.clearit.domain

import com.prince.clearit.domain.model.InstalledApp
import com.prince.clearit.domain.usecase.AppSort
import com.prince.clearit.domain.usecase.UnusedAge
import com.prince.clearit.domain.usecase.UnusedApps
import com.prince.clearit.domain.usecase.UnusedApps.DAY_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnusedAppsTest {
    private val now = 1_000L * DAY_MS
    private fun app(name: String, usedDaysAgo: Long?, installedDaysAgo: Long = 500, size: Long? = 10) = InstalledApp(
        packageName = "pkg.$name", label = name, sizeBytes = size,
        lastUsedMs = usedDaysAgo?.let { now - it * DAY_MS } ?: 0L, installedMs = now - installedDaysAgo * DAY_MS,
    )

    @Test fun `days unused counts from last use`() {
        assertEquals(40L, UnusedApps.daysUnused(app("a", 40), now))
    }

    @Test fun `no usage record falls back to install date`() {
        val a = app("a", null, installedDaysAgo = 200)
        assertTrue(UnusedApps.neverOpened(a))
        assertEquals(200L, UnusedApps.daysUnused(a, now))
    }

    @Test fun `recently installed app with no record is not flagged`() {
        val list = listOf(app("new", null, installedDaysAgo = 3))
        assertTrue(UnusedApps.apply(list, UnusedAge.DAYS_30, AppSort.NAME, now).isEmpty())
    }

    @Test fun `age filter keeps only apps unused for at least the threshold`() {
        val list = listOf(app("a", 10), app("b", 45), app("c", 100), app("d", 400))
        assertEquals(listOf("b", "c", "d"), UnusedApps.apply(list, UnusedAge.DAYS_30, AppSort.NAME, now).map { it.label })
        assertEquals(listOf("c", "d"), UnusedApps.apply(list, UnusedAge.DAYS_90, AppSort.NAME, now).map { it.label })
        assertEquals(listOf("d"), UnusedApps.apply(list, UnusedAge.DAYS_365, AppSort.NAME, now).map { it.label })
    }

    @Test fun `sorts by size with unknown sizes last, and by longest unused`() {
        val list = listOf(app("small", 100, size = 5), app("big", 50, size = 50), app("unknown", 200, size = null))
        assertEquals(listOf("big", "small", "unknown"), UnusedApps.apply(list, UnusedAge.DAYS_30, AppSort.SIZE, now).map { it.label })
        assertEquals(listOf("unknown", "small", "big"), UnusedApps.apply(list, UnusedAge.DAYS_30, AppSort.LAST_USED, now).map { it.label })
    }

    @Test fun `reclaimable ignores unknown sizes`() {
        assertEquals(15L, UnusedApps.reclaimableBytes(listOf(app("a", 40, size = 10), app("b", 40, size = 5), app("c", 40, size = null))))
    }
}
