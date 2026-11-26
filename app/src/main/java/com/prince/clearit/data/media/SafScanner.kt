package com.prince.clearit.data.media

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.prince.clearit.core.media.FileKinds
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.FileSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Walks a user-granted SAF tree breadth-first with direct ContentResolver queries (much faster than DocumentFile).
 * The item id uses the canonical document URI so overlapping granted trees do not double count a file;
 * the item uri keeps the tree-based form because that is the one our persisted permission covers.
 */
@Singleton
class SafScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend fun scan(treeUri: Uri): List<FileItem> = withContext(io) {
        val out = ArrayList<FileItem>()
        val authority = treeUri.authority ?: return@withContext out
        val queue = ArrayDeque<String>()
        try { queue.add(DocumentsContract.getTreeDocumentId(treeUri)) } catch (_: IllegalArgumentException) { return@withContext out }

        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        while (queue.isNotEmpty()) {
            ensureActive()
            val parent = queue.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parent)
            try {
                context.contentResolver.query(children, columns, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val docId = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2)
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) { queue.add(docId); continue }
                        val size = if (c.isNull(3)) 0L else c.getLong(3)
                        val modified = if (c.isNull(4)) 0L else c.getLong(4) / 1000
                        val canonical = DocumentsContract.buildDocumentUri(authority, docId)
                        out += FileItem(
                            id = "saf:$canonical",
                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString(),
                            name = name, size = size, dateModifiedSec = modified, mime = mime,
                            kind = FileKinds.classify(name, mime), source = FileSource.SAF,
                            relativePath = parent.substringAfter(':', "").let { if (it.isEmpty()) "" else "$it/" },
                        )
                    }
                }
            } catch (_: SecurityException) { /* permission revoked: skip this folder */ }
            catch (_: IllegalArgumentException) { /* provider rejected the URI */ }
        }
        out
    }
}
