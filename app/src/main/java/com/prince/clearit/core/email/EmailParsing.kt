package com.prince.clearit.core.email

import com.prince.clearit.domain.model.EmailSender
import com.prince.clearit.domain.model.MailtoTarget
import com.prince.clearit.domain.model.UnsubscribeInfo
import com.prince.clearit.domain.model.UnsubscribeMethod
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.Charset
import java.util.Base64

/**
 * Pure parsing for email headers. No Android and no network, so it is unit tested directly.
 *
 * Everything here reads text that a stranger (the sender) controls. Two rules follow from that:
 *  - an address is only accepted if it is strictly plain, because it is later placed into a Gmail search that
 *    selects emails to delete ("from:<address>"). Spaces, quotes, parentheses or ':' could smuggle in search
 *    operators and widen what gets deleted;
 *  - only http(s) links and mailto addresses are ever acted on. No other scheme, no embedded passwords.
 */
object EmailParsing {

    /** What we need from one message's headers. */
    data class MessageMeta(
        val from: String?,
        val subject: String?,
        val listUnsubscribe: String?,
        val listUnsubscribePost: String?,
        val dateMs: Long,
    )

    data class From(val name: String, val address: String)

    private val ADDRESS = Regex(
        "^[A-Za-z0-9][A-Za-z0-9._%+-]{0,63}@" +
            "[A-Za-z0-9](?:[A-Za-z0-9-]{0,62}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,62}[A-Za-z0-9])?)+$",
    )

    /** True only for plain ASCII addresses that are safe to use inside a Gmail search. */
    fun isValidAddress(s: String): Boolean = s.length <= 254 && ADDRESS.matches(s)

    // ---- From ----

    fun parseFrom(header: String?): From? {
        if (header.isNullOrBlank()) return null
        val h = header.trim()
        val lt = h.lastIndexOf('<')
        val gt = h.lastIndexOf('>')
        val addr: String
        val rawName: String
        if (lt >= 0 && gt > lt) { addr = h.substring(lt + 1, gt).trim(); rawName = h.substring(0, lt) }
        else { addr = h; rawName = "" }
        val address = addr.lowercase()
        if (!isValidAddress(address)) return null
        return From(cleanText(decodeWords(rawName.trim().removeSurrounding("\"").trim()), 100), address)
    }

    /** Collapses whitespace and drops control and bidi-override characters (a name must not be able to reorder the UI). */
    private fun cleanText(s: String, max: Int): String =
        s.filter { !it.isISOControl() && it !in '\u202A'..'\u202E' && it !in '\u2066'..'\u2069' }
            .replace(Regex("\\s+"), " ").trim().take(max)

    // ---- RFC 2047 encoded words (=?UTF-8?B?...?=) ----

    private val ENCODED = Regex("=\\?([^?\\s]+)\\?([bBqQ])\\?([^?\\s]*)\\?=")
    private val ENCODED_GAP = Regex("(\\?=)\\s+(?==\\?)")

    fun decodeWords(s: String): String {
        if (!s.contains("=?")) return s
        val joined = ENCODED_GAP.replace(s, "$1") // whitespace between two encoded words is not part of the text
        return ENCODED.replace(joined) { m -> decodeWord(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: m.value }
    }

    private fun decodeWord(charset: String, enc: String, text: String): String? = try {
        val cs = Charset.forName(charset.substringBefore('*'))
        val bytes = if (enc.equals("b", ignoreCase = true)) Base64.getMimeDecoder().decode(text) else decodeQ(text)
        String(bytes, cs)
    } catch (_: Exception) { null }

    private fun decodeQ(t: String): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            val hex = if (c == '=' && i + 2 < t.length) t.substring(i + 1, i + 3).toIntOrNull(16) else null
            when {
                c == '_' -> { out.write(' '.code); i++ }
                hex != null -> { out.write(hex); i += 3 }
                else -> { out.write(c.toString().toByteArray(Charsets.UTF_8)); i++ }
            }
        }
        return out.toByteArray()
    }

    // ---- List-Unsubscribe ----

    private val ANGLE = Regex("<([^<>]{1,2048})>")

    /** Null when the header is missing or holds nothing safe to act on. */
    fun parseUnsubscribe(listUnsubscribe: String?, listUnsubscribePost: String?): UnsubscribeInfo? {
        if (listUnsubscribe.isNullOrBlank()) return null
        var mailto: MailtoTarget? = null
        var https: String? = null
        var http: String? = null
        for (m in ANGLE.findAll(listUnsubscribe)) {
            val v = m.groupValues[1].trim()
            when {
                v.startsWith("mailto:", ignoreCase = true) -> if (mailto == null) mailto = parseMailto(v)
                v.startsWith("https:", ignoreCase = true) -> if (https == null) https = safeWebUrl(v, httpsOnly = true)
                v.startsWith("http:", ignoreCase = true) -> if (http == null) http = safeWebUrl(v, httpsOnly = false)
            }
        }
        val web = https ?: http
        // RFC 8058 one-click needs an https URL and the sender's explicit opt-in header.
        val oneClick = https != null && listUnsubscribePost?.contains("List-Unsubscribe=One-Click", ignoreCase = true) == true
        // Preference: silent one-click, then an https page (one tap), then mailto (compose + send), then a plain-http page.
        val method = when {
            oneClick -> UnsubscribeMethod.ONE_CLICK
            https != null -> UnsubscribeMethod.WEB
            mailto != null -> UnsubscribeMethod.MAILTO
            http != null -> UnsubscribeMethod.WEB
            else -> return null
        }
        return UnsubscribeInfo(method, oneClickUrl = if (oneClick) https else null, webUrl = web, mailto = mailto)
    }

    /** `mailto:` target with only a recipient, subject and body; cc/bcc and any other fields are dropped on purpose. */
    fun parseMailto(uri: String): MailtoTarget? {
        if (!uri.startsWith("mailto:", ignoreCase = true)) return null
        val rest = uri.substring("mailto:".length)
        val q = rest.indexOf('?')
        val toRaw = if (q >= 0) rest.substring(0, q) else rest
        val to = percentDecode(toRaw).substringBefore(',').trim().lowercase()
        if (!isValidAddress(to)) return null
        var subject: String? = null
        var body: String? = null
        if (q >= 0) for (part in rest.substring(q + 1).split('&')) {
            val value = percentDecode(part.substringAfter('=', ""))
            when (part.substringBefore('=').lowercase()) {
                "subject" -> subject = value.filterNot { it.isISOControl() }.take(200)
                "body" -> body = value.filter { !it.isISOControl() || it == '\n' }.take(1000)
            }
        }
        return MailtoTarget(to, subject?.ifBlank { null }, body?.ifBlank { null })
    }

    /** Percent-decoding that keeps '+' literal (in mailto links '+' is a plus, unlike in web forms). */
    private fun percentDecode(s: String): String =
        try { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") } catch (_: IllegalArgumentException) { s }

    /**
     * Returns [raw] if it is a plain public-looking web link, else null. This is the text-level check; the network
     * layer additionally refuses hosts that resolve to private or loopback addresses before sending anything.
     */
    fun safeWebUrl(raw: String, httpsOnly: Boolean): String? {
        val s = raw.trim()
        if (s.isEmpty() || s.length > 2048 || s.any { it.isISOControl() || it.isWhitespace() }) return null
        val uri = try { URI(s) } catch (_: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && !(scheme == "http" && !httpsOnly)) return null
        if (uri.rawUserInfo != null) return null
        val host = uri.host?.lowercase() ?: return null
        if (host.startsWith("[") || host.all { it.isDigit() || it == '.' }) return null // IP literals
        if (!host.contains('.') || host.endsWith(".local") || host.endsWith(".localhost") || host.endsWith(".internal")) return null
        return s
    }

    // ---- grouping ----

    private class Acc(var name: String, val latestMs: Long, val subject: String) {
        var count = 0
        var unsubscribe: UnsubscribeInfo? = null
    }

    /**
     * Groups messages by sender. The newest message supplies the name, subject and date; the unsubscribe info comes
     * from the newest message that has a usable one. [ignoreAddress] (the user's own address) is skipped so Clearit
     * can never offer to delete the user's own mail.
     */
    fun groupSenders(messages: List<MessageMeta>, ignoreAddress: String?): List<EmailSender> {
        val ignore = ignoreAddress?.lowercase()
        val bySender = LinkedHashMap<String, Acc>()
        for (m in messages.sortedByDescending { it.dateMs }) {
            val from = parseFrom(m.from) ?: continue
            if (from.address == ignore) continue
            val acc = bySender.getOrPut(from.address) {
                Acc(from.name, m.dateMs, cleanText(decodeWords(m.subject.orEmpty()), 120))
            }
            acc.count++
            if (acc.name.isBlank() && from.name.isNotBlank()) acc.name = from.name
            if (acc.unsubscribe == null) acc.unsubscribe = parseUnsubscribe(m.listUnsubscribe, m.listUnsubscribePost)
        }
        return bySender.map { (address, a) ->
            EmailSender(address, a.name, a.count, a.latestMs, a.subject, a.unsubscribe)
        }.sortedWith(compareByDescending<EmailSender> { it.count }.thenByDescending { it.latestMs }.thenBy { it.address })
    }
}
