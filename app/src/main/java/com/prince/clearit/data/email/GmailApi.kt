package com.prince.clearit.data.email

import com.prince.clearit.core.email.EmailParsing.MessageMeta
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.repository.NotAuthorizedException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.random.Random
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.putJsonArray

/**
 * Minimal Gmail REST client (https://gmail.googleapis.com). Plain HttpURLConnection: three endpoints do not justify
 * a Google API client library. The access token travels only in the Authorization header to Google, never in a URL
 * and never to any other host.
 */
@Singleton
class GmailApi @Inject constructor(@IoDispatcher private val io: CoroutineDispatcher) {

    private class Response(val code: Int, val body: String, val retryAfterSec: Long?)

    /** The signed-in mailbox address, or null if the response had none. */
    suspend fun profileEmail(token: String): String? {
        val r = call(token, "GET", "$BASE/profile?fields=emailAddress")
        ensureOk(r)
        return Json.parseToJsonElement(r.body).jsonObject["emailAddress"]?.jsonPrimitive?.contentOrNull
    }

    /** Message ids matching [query], newest first, at most [max]. */
    suspend fun listIds(token: String, query: String, max: Int): List<String> {
        val ids = ArrayList<String>()
        var pageToken: String? = null
        while (ids.size < max) {
            val page = (max - ids.size).coerceAtMost(500)
            val continuation = pageToken?.let { "&pageToken=" + enc(it) }.orEmpty()
            val url = "$BASE/messages?maxResults=$page&fields=messages/id,nextPageToken&q=" + enc(query) + continuation
            val r = call(token, "GET", url)
            ensureOk(r)
            val root = Json.parseToJsonElement(r.body).jsonObject
            (root["messages"] as? JsonArray)?.forEach { m ->
                m.jsonObject["id"]?.jsonPrimitive?.contentOrNull?.let { ids += it }
            }
            pageToken = root["nextPageToken"]?.jsonPrimitive?.contentOrNull
            if (pageToken == null) break
        }
        return ids.take(max)
    }

    /** Headers only (format=metadata): sender, subject and the unsubscribe headers. Null if the message is gone. */
    suspend fun metadata(token: String, id: String): MessageMeta? {
        val url = "$BASE/messages/${enc(id)}?format=metadata" +
            "&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=List-Unsubscribe&metadataHeaders=List-Unsubscribe-Post" +
            "&fields=internalDate,payload/headers"
        val r = call(token, "GET", url)
        if (r.code == 404) return null
        ensureOk(r)
        val root = Json.parseToJsonElement(r.body).jsonObject
        val headers = root["payload"]?.jsonObject?.get("headers") as? JsonArray ?: return null
        fun header(name: String): String? = headers.firstNotNullOfOrNull { h ->
            val o = h as? JsonObject ?: return@firstNotNullOfOrNull null
            if (o["name"]?.jsonPrimitive?.contentOrNull.equals(name, ignoreCase = true)) o["value"]?.jsonPrimitive?.contentOrNull else null
        }
        return MessageMeta(
            from = header("From"),
            subject = header("Subject"),
            listUnsubscribe = header("List-Unsubscribe"),
            listUnsubscribePost = header("List-Unsubscribe-Post"),
            dateMs = root["internalDate"]?.jsonPrimitive?.longOrNull ?: 0L,
        )
    }

    /** Adds the TRASH label to up to 1000 messages in one call. Recoverable from Gmail's Trash for 30 days. */
    suspend fun batchTrash(token: String, ids: List<String>) {
        require(ids.size <= 1000) { "batchModify takes at most 1000 ids" }
        val body = buildJsonObject {
            putJsonArray("ids") { ids.forEach { add(it) } }
            putJsonArray("addLabelIds") { add("TRASH") }
        }.toString()
        ensureOk(call(token, "POST", "$BASE/messages/batchModify", body))
    }

    private fun ensureOk(r: Response) {
        when (r.code) {
            in 200..299 -> return
            401 -> throw NotAuthorizedException()
            else -> throw IOException("Gmail HTTP ${r.code}")
        }
    }

    /** When Gmail throttles one request, every worker waits: hammering on only prolongs the limit. */
    @Volatile private var cooldownUntilMs = 0L

    private suspend fun call(token: String, method: String, url: String, json: String? = null): Response {
        var attempt = 0
        while (true) {
            val wait = cooldownUntilMs - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            val r = try {
                withContext(io) { once(token, method, url, json) }
            } catch (e: IOException) {
                // Timeout, dropped connection, DNS blip: temporary as well.
                if (attempt >= GmailRetryPolicy.MAX_RETRIES) throw e
                delay(GmailRetryPolicy.backoffMs(attempt++, null, Random.nextDouble()))
                continue
            }
            if (!GmailRetryPolicy.isRetryable(r.code, r.body) || attempt >= GmailRetryPolicy.MAX_RETRIES) return r
            val backoff = GmailRetryPolicy.backoffMs(attempt++, r.retryAfterSec, Random.nextDouble())
            if (GmailRetryPolicy.isThrottle(r.code, r.body)) {
                cooldownUntilMs = maxOf(cooldownUntilMs, System.currentTimeMillis() + backoff) // the loop top waits it out
            } else {
                delay(backoff)
            }
        }
    }

    private fun once(token: String, method: String, url: String, json: String?): Response {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/json")
            if (json != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return Response(code, text, conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull())
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val BASE = "https://gmail.googleapis.com/gmail/v1/users/me"
    }
}
