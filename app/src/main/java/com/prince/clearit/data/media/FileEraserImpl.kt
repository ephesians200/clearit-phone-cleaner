package com.prince.clearit.data.media

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.FileSource
import com.prince.clearit.domain.repository.EraseOutcome
import com.prince.clearit.domain.repository.FileEraser
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Deletes the real files behind items the user chose to delete from the trash.
 *  - SAF files: deleted directly (the user granted that folder).
 *  - Media files Clearit owns (e.g. compressed copies): deleted directly, no prompt.
 *  - Any other media file: Android only allows this with the user's approval, so these come back as `blocked` and
 *    the UI shows the system dialog (one dialog for the whole batch on Android 11+).
 */
@Singleton
class FileEraserImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) : FileEraser {
    private val resolver: ContentResolver get() = context.contentResolver

    override fun supportsBatchApproval() = Build.VERSION.SDK_INT >= 30

    override fun approvalRequest(items: List<FileItem>): IntentSender {
        check(Build.VERSION.SDK_INT >= 30) { "Batch approval needs Android 11" }
        return MediaStore.createDeleteRequest(resolver, items.map { Uri.parse(it.uri) }).intentSender
    }

    override suspend fun exists(item: FileItem): Boolean = withContext(io) { existsBlocking(item) }

    private fun existsBlocking(item: FileItem): Boolean = try {
        val projection = if (item.source == FileSource.SAF) arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        else arrayOf(MediaStore.MediaColumns._ID)
        resolver.query(Uri.parse(item.uri), projection, null, null, null)?.use { it.count > 0 } ?: false
    } catch (_: SecurityException) {
        true // cannot tell: assume it is still there so nothing is wrongly reported as deleted
    } catch (_: Exception) {
        false // a provider that no longer knows the URI (file gone)
    }

    override suspend fun deleteDirect(items: List<FileItem>): EraseOutcome = withContext(io) {
        val deleted = mutableListOf<FileItem>()
        val failed = mutableListOf<FileItem>()
        val blocked = mutableListOf<FileItem>()
        var grant: IntentSender? = null

        for ((index, item) in items.withIndex()) {
            try {
                if (item.source == FileSource.SAF) {
                    if (DocumentsContract.deleteDocument(resolver, Uri.parse(item.uri))) deleted += item
                    else if (!existsBlocking(item)) deleted += item else failed += item
                } else {
                    val rows = resolver.delete(Uri.parse(item.uri), null, null)
                    when {
                        rows > 0 -> deleted += item
                        !existsBlocking(item) -> deleted += item // already gone
                        supportsBatchApproval() -> blocked += item
                        else -> failed += item
                    }
                }
            } catch (e: SecurityException) {
                when {
                    item.source == FileSource.SAF -> failed += item
                    supportsBatchApproval() -> blocked += item
                    Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException -> {
                        // Android 10 asks for approval file by file: hand the dialog for this one back to the UI.
                        grant = e.userAction.actionIntent.intentSender
                        blocked += items.drop(index)
                        return@withContext EraseOutcome(deleted, failed, blocked, grant)
                    }
                    else -> failed += item
                }
            } catch (_: Exception) {
                failed += item
            }
        }
        EraseOutcome(deleted, failed, blocked, grant)
    }
}
