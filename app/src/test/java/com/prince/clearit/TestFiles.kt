package com.prince.clearit

import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.FileKind
import com.prince.clearit.domain.model.FileSource

fun testItem(
    id: String, size: Long = 100, modified: Long = 0, name: String = "$id.jpg",
    kind: FileKind = FileKind.PHOTO, path: String? = null,
) = FileItem(id, "content://x/$id", name, size, modified, null, kind, FileSource.MEDIASTORE, path)
