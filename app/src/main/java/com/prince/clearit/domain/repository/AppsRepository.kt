package com.prince.clearit.domain.repository

import com.prince.clearit.domain.model.InstalledApp

interface AppsRepository {
    /** Usage access is a special permission the user switches on in system settings. Without it nothing can be measured. */
    fun hasUsageAccess(): Boolean

    /** User-installed, launchable apps with their last-used time and size. Empty if usage access is missing. */
    suspend fun loadApps(): List<InstalledApp>
}
