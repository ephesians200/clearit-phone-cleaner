package com.prince.clearit.data.email

import android.content.Intent
import com.prince.clearit.core.email.EmailParsing
import com.prince.clearit.core.email.EmailParsing.MessageMeta
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.EmailMessageSet
import com.prince.clearit.domain.model.EmailScanResult
import com.prince.clearit.domain.model.EmailTrashResult
import com.prince.clearit.domain.repository.EmailConnect
import com.prince.clearit.domain.repository.EmailRepository
import com.prince.clearit.domain.repository.NotAuthorizedException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

@Singleton
class EmailRepositoryImpl @Inject constructor(
    private val auth: GmailAuth,
    private val api: GmailApi,
    @IoDispatcher private val io: CoroutineDispatcher,
) : EmailRepository {

    @Volatile private var account: String? = null

    override suspend fun connect(): EmailConnect = resolve(auth.authorize())
    override suspend fun completeConsent(data: Intent?): EmailConnect = resolve(auth.fromIntent(data))

    private suspend fun resolve(r: GmailAuth.Result): EmailConnect = when (r) {
        is GmailAuth.Result.Consent -> EmailConnect.NeedsConsent(r.intentSender)
        GmailAuth.Result.Failed -> EmailConnect.Failed
        is GmailAuth.Result.Token -> try {
            // Doubles as a check that the Gmail API is reachable and the grant really works.
            val email = api.profileEmail(r.value)
            account = email?.lowercase()
            EmailConnect.Connected(email)
        } catch (e: CancellationException) { throw e } catch (_: IOException) { EmailConnect.Failed }
    }

    /** A fresh token for every operation: Play services returns a cached one or silently renews it. */
    private suspend fun token(): String = when (val r = auth.authorize()) {
        is GmailAuth.Result.Token -> r.value
        else -> throw NotAuthorizedException()
    }

    // ---- scan ----

    override suspend fun scan(onProgress: (done: Int, total: Int) -> Unit): EmailScanResult {
        val session = TokenSession(token())
        val ids = api.listIds(session.value, SCAN_QUERY, MAX_SCAN)
        val metas = ArrayList<MessageMeta>(ids.size)

        // Pass 1: everything, at a pace Gmail accepts. A message that still fails after the API's own retries is
        // set aside instead of aborting the scan (previously one failure cancelled all the others).
        val done = AtomicInteger()
        var failed = fetchAll(ids, CONCURRENCY, session, metas) {
            val n = done.incrementAndGet()
            if (n % 10 == 0 || n == ids.size) onProgress(n, ids.size)
        }
        // Pass 2: give the stragglers one more go, gently.
        if (failed.isNotEmpty()) {
            delay(RETRY_PAUSE_MS)
            failed = fetchAll(failed, 2, session, metas) {}
        }
        onProgress(ids.size, ids.size)

        // Every request failing would look like "no newsletters"; say it was an error instead.
        if (ids.isNotEmpty() && metas.isEmpty() && failed.isNotEmpty()) throw IOException("No message could be read")
        return EmailScanResult(
            EmailParsing.groupSenders(metas, ignoreAddress = account),
            scanned = ids.size - failed.size,
            skipped = failed.size,
        )
    }

    /** Reads headers for [ids] into [out]; returns the ids that could not be read. 404 (deleted meanwhile) is not a failure. */
    private suspend fun fetchAll(
        ids: List<String>,
        concurrency: Int,
        session: TokenSession,
        out: MutableList<MessageMeta>,
        onEach: () -> Unit,
    ): List<String> {
        val gate = Semaphore(concurrency)
        val results = coroutineScope {
            ids.map { id ->
                async {
                    val r: Fetched = gate.withPermit {
                        try {
                            Fetched.Ok(readOne(id, session))
                        } catch (e: CancellationException) { throw e }
                        catch (e: NotAuthorizedException) { throw e }
                        catch (_: Exception) { Fetched.Failed } // IOException, bad JSON, ...: skip this one message only
                    }
                    onEach()
                    id to r
                }
            }.awaitAll()
        }
        val failed = ArrayList<String>()
        for ((id, r) in results) when (r) {
            is Fetched.Ok -> r.meta?.let { out += it }
            Fetched.Failed -> failed += id
        }
        return failed
    }

    /** One message, renewing the access token once if Google says it expired mid-scan. */
    private suspend fun readOne(id: String, session: TokenSession): MessageMeta? {
        val used = session.value
        return try {
            api.metadata(used, id)
        } catch (_: NotAuthorizedException) {
            api.metadata(session.renew(used), id) // still unauthorised => NotAuthorizedException reaches the caller
        }
    }

    private sealed interface Fetched {
        data class Ok(val meta: MessageMeta?) : Fetched
        data object Failed : Fetched
    }

    /** Shared access token for one scan. Only the first worker to see it expire asks Play services for a new one. */
    private inner class TokenSession(initial: String) {
        @Volatile var value: String = initial
            private set
        private val lock = Mutex()
        suspend fun renew(stale: String): String = lock.withLock {
            if (value == stale) value = token()
            value
        }
    }

    // ---- delete ----

    override suspend fun findMessages(addresses: Collection<String>, cap: Int): EmailMessageSet {
        val token = token()
        val found = LinkedHashSet<String>()
        for (address in addresses) {
            // Addresses were validated when parsed; check again right where they enter a search that selects mail to delete.
            require(EmailParsing.isValidAddress(address)) { "unsafe sender address" }
            if (found.size >= cap) break
            // Starred mail is kept. Sent mail and drafts are never touched, whatever the sender looks like.
            found += api.listIds(token, "from:$address -in:trash -in:sent -in:drafts -is:starred", cap - found.size)
        }
        return EmailMessageSet(found.toList(), capped = found.size >= cap)
    }

    override suspend fun moveToTrash(ids: List<String>): EmailTrashResult {
        val token = token()
        var trashed = 0
        for (chunk in ids.chunked(1000)) {
            try {
                api.batchTrash(token, chunk)
                trashed += chunk.size
            } catch (e: CancellationException) { throw e }
            catch (e: NotAuthorizedException) { throw e }
            catch (_: IOException) { break } // report what did move; the rest stays in the inbox, untouched
        }
        return EmailTrashResult(trashed, failed = ids.size - trashed)
    }

    // ---- unsubscribe ----

    override suspend fun oneClickUnsubscribe(url: String): Boolean = withContext(io) {
        // Text-level checks again (https only, no credentials in the link, no IP literals).
        val safe = EmailParsing.safeWebUrl(url, httpsOnly = true) ?: return@withContext false
        val host = URI(safe).host ?: return@withContext false
        // The link came from a stranger: never let it point this phone at its own network or a local service.
        val resolved = try { InetAddress.getAllByName(host) } catch (_: Exception) { return@withContext false }
        if (resolved.isEmpty() || resolved.any { it.isPrivateOrLocal() }) return@withContext false
        // Known gap: the connection below resolves the name again, so a hostile DNS server could answer differently.
        val conn = URL(safe).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.instanceFollowRedirects = false // a redirect could bounce us to a private address
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            // Deliberately NO Authorization header and no cookies: this goes to the sender, not to Google.
            conn.outputStream.use { it.write("List-Unsubscribe=One-Click".toByteArray(Charsets.UTF_8)) }
            conn.responseCode in 200..299
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false } finally { conn.disconnect() }
    }

    private fun InetAddress.isPrivateOrLocal(): Boolean =
        isAnyLocalAddress || isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress || isMulticastAddress ||
            (this is Inet6Address && (address[0].toInt() and 0xFE) == 0xFC) || // fc00::/7 unique-local
            (address.size == 4 && (address[0].toInt() and 0xFF) == 100 && (address[1].toInt() and 0xC0) == 64) // 100.64/10 carrier NAT

    private companion object {
        /** Bulk mail: anything mentioning "unsubscribe", plus Gmail's own promo/forum/social tabs. Never trash, spam, sent or drafts. */
        const val SCAN_QUERY = "(unsubscribe OR category:promotions OR category:forums OR category:social) -in:trash -in:spam -in:sent -in:drafts"
        const val MAX_SCAN = 1000
        /** Gmail throttles per user; 4 in flight stays well under the limit and a 1000-email scan still takes about a minute. */
        const val CONCURRENCY = 4
        const val RETRY_PAUSE_MS = 2_000L
    }
}
