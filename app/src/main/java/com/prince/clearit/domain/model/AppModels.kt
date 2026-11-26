package com.prince.clearit.domain.model

/**
 * An app the user installed and can open from the launcher.
 * [lastUsedMs] is 0 when Android has no usage record for it; [sizeBytes] is null when Android won't tell us.
 */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val sizeBytes: Long?,
    val lastUsedMs: Long,
    val installedMs: Long,
)
