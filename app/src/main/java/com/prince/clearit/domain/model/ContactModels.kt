package com.prince.clearit.domain.model

/** One contact as the phone's contacts app shows it (already merged across accounts by Android). */
data class ContactSummary(
    val id: Long,
    val lookupKey: String?,
    /** The contact's own name; blank if it has none (Android then shows the number instead, which we do not treat as a name). */
    val name: String,
    val phones: List<String>,
    val emails: List<String>,
    val photoUri: String? = null,
    val starred: Boolean = false,
) {
    val hasName: Boolean get() = name.isNotBlank()
    /** Nothing to identify it by: no name, number or email. */
    val isEmpty: Boolean get() = !hasName && phones.isEmpty() && emails.isEmpty()
    /** Best text to show as the row title; blank only for empty contacts (the UI then shows "No details"). */
    val title: String get() = name.ifBlank { phones.firstOrNull() ?: emails.firstOrNull() ?: "" }
}

enum class MatchReason { SAME_NUMBER, SAME_EMAIL, SAME_NAME }

/** Contacts that look like the same person. [suggestedKeepId] is the most complete one. */
data class ContactGroup(
    val id: String,
    val contacts: List<ContactSummary>,
    val reasons: Set<MatchReason>,
    val suggestedKeepId: Long,
) {
    /** A shared number or email is strong evidence; a shared name alone is only "possible". */
    val isConfident: Boolean get() = reasons.any { it != MatchReason.SAME_NAME }
    val extras: List<ContactSummary> get() = contacts.filter { it.id != suggestedKeepId }
}
