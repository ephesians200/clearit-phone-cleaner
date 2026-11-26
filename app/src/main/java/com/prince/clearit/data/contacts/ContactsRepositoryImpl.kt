package com.prince.clearit.data.contacts

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import androidx.core.content.ContextCompat
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.ContactSummary
import com.prince.clearit.domain.repository.ContactDeleteResult
import com.prince.clearit.domain.repository.ContactsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

@Singleton
class ContactsRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) : ContactsRepository {
    private val resolver: ContentResolver get() = context.contentResolver

    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    override fun hasReadAccess() = granted(Manifest.permission.READ_CONTACTS)
    override fun hasWriteAccess() = granted(Manifest.permission.WRITE_CONTACTS)

    override suspend fun loadAll(): List<ContactSummary> = withContext(io) {
        val phones = HashMap<Long, MutableList<String>>()
        resolver.query(CommonDataKinds.Phone.CONTENT_URI, arrayOf(CommonDataKinds.Phone.CONTACT_ID, CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(1)?.trim().orEmpty()
                if (n.isNotEmpty()) phones.getOrPut(c.getLong(0)) { ArrayList() } += n
            }
        }
        val emails = HashMap<Long, MutableList<String>>()
        resolver.query(CommonDataKinds.Email.CONTENT_URI, arrayOf(CommonDataKinds.Email.CONTACT_ID, CommonDataKinds.Email.ADDRESS), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val e = c.getString(1)?.trim().orEmpty()
                if (e.isNotEmpty()) emails.getOrPut(c.getLong(0)) { ArrayList() } += e
            }
        }
        // Contacts that really have a name or company. Android shows a number/e-mail as the display name when there
        // is none, and that must not count as a name.
        val named = HashSet<Long>()
        resolver.query(
            ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data.CONTACT_ID),
            "${ContactsContract.Data.MIMETYPE} IN (?, ?) AND ${ContactsContract.Data.DATA1} IS NOT NULL AND ${ContactsContract.Data.DATA1} != ''",
            arrayOf(CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE, CommonDataKinds.Organization.CONTENT_ITEM_TYPE), null,
        )?.use { c -> while (c.moveToNext()) named += c.getLong(0) }

        val out = ArrayList<ContactSummary>()
        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID, ContactsContract.Contacts.LOOKUP_KEY, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
                ContactsContract.Contacts.PHOTO_THUMBNAIL_URI, ContactsContract.Contacts.STARRED,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out += ContactSummary(
                    id = id,
                    lookupKey = c.getString(1),
                    name = if (id in named) c.getString(2).orEmpty().trim() else "",
                    phones = phones[id].orEmpty().distinct(),
                    emails = emails[id].orEmpty().distinct(),
                    photoUri = c.getString(3),
                    starred = c.getInt(4) == 1,
                )
            }
        }
        out.sortedWith(compareBy({ it.title.lowercase() }, { it.id }))
    }

    private fun contactUri(id: Long): Uri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id)

    override suspend fun delete(ids: Collection<Long>): ContactDeleteResult = withContext(io) {
        var deleted = 0
        var failed = 0
        for (chunk in ids.distinct().chunked(50)) {
            val ops = ArrayList<ContentProviderOperation>()
            for (id in chunk) ops += ContentProviderOperation.newDelete(contactUri(id)).build()
            try {
                for (r in resolver.applyBatch(ContactsContract.AUTHORITY, ops)) if ((r.count ?: 0) > 0) deleted++ else failed++
            } catch (_: Exception) {
                // One problem contact (read-only account...) must not block the others: retry one by one.
                for (id in chunk) {
                    val ok = try { resolver.delete(contactUri(id), null, null) > 0 } catch (_: Exception) { false }
                    if (ok) deleted++ else failed++
                }
            }
        }
        ContactDeleteResult(deleted, failed)
    }

    override suspend fun merge(ids: Collection<Long>): Boolean = withContext(io) {
        try {
            val wanted = ids.distinct()
            if (wanted.size < 2) return@withContext false
            val rawByContact = HashMap<Long, MutableList<Long>>()
            for (chunk in wanted.chunked(100)) {
                resolver.query(
                    ContactsContract.RawContacts.CONTENT_URI,
                    arrayOf(ContactsContract.RawContacts._ID, ContactsContract.RawContacts.CONTACT_ID),
                    "${ContactsContract.RawContacts.CONTACT_ID} IN (${chunk.joinToString(",") { "?" }}) AND ${ContactsContract.RawContacts.DELETED} = 0",
                    chunk.map { it.toString() }.toTypedArray(), null,
                )?.use { c -> while (c.moveToNext()) rawByContact.getOrPut(c.getLong(1)) { ArrayList() } += c.getLong(0) }
            }
            val raws = wanted.flatMap { rawByContact[it].orEmpty() }
            if (raws.size < 2) return@withContext false
            val anchor = raws.first()
            for (chunk in raws.drop(1).chunked(100)) {
                val ops = chunk.map { other ->
                    ContentProviderOperation.newUpdate(ContactsContract.AggregationExceptions.CONTENT_URI)
                        .withValue(ContactsContract.AggregationExceptions.TYPE, ContactsContract.AggregationExceptions.TYPE_KEEP_TOGETHER)
                        .withValue(ContactsContract.AggregationExceptions.RAW_CONTACT_ID1, anchor)
                        .withValue(ContactsContract.AggregationExceptions.RAW_CONTACT_ID2, other)
                        .build()
                }
                resolver.applyBatch(ContactsContract.AUTHORITY, ArrayList(ops))
            }
            true
        } catch (_: Exception) { false }
    }

    override suspend fun exportVcard(lookupKeys: Collection<String>, destination: String): Boolean = withContext(io) {
        try {
            val out = resolver.openOutputStream(Uri.parse(destination), "wt") ?: return@withContext false
            out.use { o ->
                for (chunk in lookupKeys.distinct().chunked(60)) {
                    val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_MULTI_VCARD_URI, Uri.encode(chunk.joinToString(":")))
                    val input = resolver.openInputStream(uri) ?: return@withContext false
                    input.use { it.copyTo(o) }
                }
            }
            true
        } catch (_: Exception) { false }
    }
}
