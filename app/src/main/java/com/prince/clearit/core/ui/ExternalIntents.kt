package com.prince.clearit.core.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.prince.clearit.app.MainActivity
import com.prince.clearit.domain.model.ReaderTarget

object ExternalIntents {
    fun share(context: Context, t: ReaderTarget): Boolean {
        val uri = Uri.parse(t.uri)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = t.mime ?: "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try { context.startActivity(Intent.createChooser(send, null)); true } catch (_: ActivityNotFoundException) { false }
    }

    /** "Open with another app", excluding Clearit itself so the chooser does not offer to open the file in a loop. */
    fun openWithOther(context: Context, t: ReaderTarget): Boolean {
        val uri = Uri.parse(t.uri)
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, t.mime ?: "*/*")
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(view, null)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)))
        return try { context.startActivity(chooser); true } catch (_: ActivityNotFoundException) { false }
    }
}
