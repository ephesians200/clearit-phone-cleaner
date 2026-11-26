package com.prince.clearit.data.reader

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import com.prince.clearit.core.zip.ExtractSink
import java.io.IOException
import java.io.OutputStream

/**
 * Writes extracted entries into a user-picked SAF folder, inside a new sub-folder named after the archive.
 * Existing files are never overwritten: the provider renames on collision. Only receives sanitised segments.
 */
class SafExtractSink(
    private val resolver: ContentResolver,
    private val tree: Uri,
    rootFolderName: String,
) : ExtractSink {
    private val dirs = HashMap<String, Uri>()
    private val root: Uri

    init {
        val treeDoc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        root = childDir(treeDoc, rootFolderName)
    }

    override fun mkdirs(path: List<String>) { ensureDir(path) }

    override fun create(path: List<String>): OutputStream {
        val parent = ensureDir(path.dropLast(1))
        val name = path.last()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        val doc = DocumentsContract.createDocument(resolver, parent, mime, name) ?: throw IOException("Could not create $name")
        return resolver.openOutputStream(doc) ?: throw IOException("Could not open $name")
    }

    private fun ensureDir(path: List<String>): Uri {
        var cur = root
        var key = ""
        for (seg in path) {
            key += "/$seg"
            cur = dirs.getOrPut(key) { childDir(cur, seg) }
        }
        return cur
    }

    private fun childDir(parent: Uri, name: String): Uri {
        val parentId = DocumentsContract.getDocumentId(parent)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == name && c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                }
            }
        }
        return DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: throw IOException("Could not create folder $name")
    }
}
