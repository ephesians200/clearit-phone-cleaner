package com.prince.clearit.domain

import com.prince.clearit.domain.model.FileCategory
import com.prince.clearit.domain.model.FileKind
import com.prince.clearit.domain.model.FileSource
import com.prince.clearit.domain.usecase.CategoryFiles
import com.prince.clearit.testItem
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryFilesTest {
    private val all = listOf(
        testItem("p1", 10, kind = FileKind.PHOTO),
        testItem("p2", 300, kind = FileKind.PHOTO),
        testItem("p3", 300, name = "a.jpg", kind = FileKind.PHOTO),
        testItem("psaf", 999, kind = FileKind.PHOTO).copy(source = FileSource.SAF),
        testItem("d1", 50, kind = FileKind.DOCUMENT),
        testItem("dsaf", 70, kind = FileKind.DOCUMENT).copy(source = FileSource.SAF),
        testItem("v1", 5, kind = FileKind.VIDEO),
    )

    @Test fun `sorted largest first with stable ties and media comes from MediaStore only`() {
        val photos = CategoryFiles.forCategory(all, FileCategory.PHOTOS)
        assertEquals(listOf("p3", "p2", "p1"), photos.map { it.id }) // 300 ties broken by name: a.jpg before p2.jpg
    }

    @Test fun `documents include granted-folder files`() {
        assertEquals(listOf("dsaf", "d1"), CategoryFiles.forCategory(all, FileCategory.DOCUMENTS).map { it.id })
        assertEquals(emptyList<String>(), CategoryFiles.forCategory(all, FileCategory.APKS).map { it.id })
    }
}
