package com.prince.clearit.domain

import com.prince.clearit.core.permissions.MediaAccess
import com.prince.clearit.core.permissions.MediaAccessProvider
import com.prince.clearit.domain.model.CategoryUsage
import com.prince.clearit.domain.model.DeviceStorage
import com.prince.clearit.domain.model.FileCategory
import com.prince.clearit.domain.repository.StorageRepository
import com.prince.clearit.domain.usecase.GetStorageOverviewUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceStorageTest {
    @Test fun `used and fraction derive from total and free`() {
        val d = DeviceStorage(totalBytes = 100, freeBytes = 25)
        assertEquals(75L, d.usedBytes)
        assertEquals(0.75f, d.usedFraction, 0.0001f)
    }

    @Test fun `zero total does not divide by zero and free above total clamps`() {
        assertEquals(0f, DeviceStorage(0, 0).usedFraction, 0f)
        assertEquals(0L, DeviceStorage(10, 20).usedBytes)
    }
}

class GetStorageOverviewUseCaseTest {
    private val repo = mockk<StorageRepository>()
    private val access = mockk<MediaAccessProvider>()
    private val useCase = GetStorageOverviewUseCase(repo, access)

    @Test fun `denied access skips MediaStore scan`() = runTest {
        every { access.current() } returns MediaAccess.DENIED
        coEvery { repo.deviceStorage() } returns DeviceStorage(100, 50)

        val result = useCase()

        assertTrue(result.categories.isEmpty())
        assertEquals(MediaAccess.DENIED, result.access)
        coVerify(exactly = 0) { repo.categoryUsage() }
    }

    @Test fun `granted access includes categories and reports unmeasured ones`() = runTest {
        every { access.current() } returns MediaAccess.FULL
        coEvery { repo.deviceStorage() } returns DeviceStorage(100, 50)
        coEvery { repo.categoryUsage() } returns listOf(
            CategoryUsage(FileCategory.PHOTOS, 10, 2),
            CategoryUsage(FileCategory.VIDEOS, 20, 1),
            CategoryUsage(FileCategory.AUDIO, 5, 3),
        )

        val result = useCase()

        assertEquals(3, result.categories.size)
        assertEquals(listOf(FileCategory.DOCUMENTS, FileCategory.APKS), result.unmeasured)
    }
}
