package com.prince.clearit.domain.model

enum class UnsubscribeMethod {
    /** RFC 8058: Clearit can opt out silently with one request, no page to open. */
    ONE_CLICK,
    /** The sender wants an email. Clearit opens the user's mail app pre-filled; the user presses send. */
    MAILTO,
    /** A web page. Opened in the browser so the user can see what they are confirming. */
    WEB,
}

data class MailtoTarget(val address: String, val subject: String?, val body: String?)

/** How a sender lets people opt out, read from the List-Unsubscribe headers of its newest email. */
data class UnsubscribeInfo(
    val method: UnsubscribeMethod,
    /** Set only when [method] is [UnsubscribeMethod.ONE_CLICK]; always https. */
    val oneClickUrl: String?,
    /** A link to open in the browser (https preferred), if the sender gave one. */
    val webUrl: String?,
    val mailto: MailtoTarget?,
)

/** One sender found in the scanned emails. [address] is lower-case and already validated as safe to search on. */
data class EmailSender(
    val address: String,
    val name: String,
    /** Emails from this sender inside the scan (the real total in Gmail can be higher). */
    val count: Int,
    val latestMs: Long,
    val sampleSubject: String,
    /** Null when none of its emails carried a usable unsubscribe header. */
    val unsubscribe: UnsubscribeInfo?,
) {
    val title: String get() = name.ifBlank { address }
}

/** [scanned] emails were read; [skipped] could not be read even after retrying (Gmail busy / network), so a rescan may find more. */
data class EmailScanResult(val senders: List<EmailSender>, val scanned: Int, val skipped: Int = 0)

/** Emails found for a delete request. [capped] means there may be more than [ids] holds. */
data class EmailMessageSet(val ids: List<String>, val capped: Boolean)

data class EmailTrashResult(val trashed: Int, val failed: Int)
