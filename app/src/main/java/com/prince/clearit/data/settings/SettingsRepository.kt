package com.prince.clearit.data.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** How category file lists are shown: plain rows or medium thumbnails. */
enum class ViewMode { LIST, GRID }

data class AppSettings(val themeMode: ThemeMode, val onboardingDone: Boolean)

private val Context.dataStore by preferencesDataStore(name = "settings")

@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private object Keys {
        val theme = stringPreferencesKey("theme_mode")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val folders = stringSetPreferencesKey("scan_folders")
        val viewMode = stringPreferencesKey("category_view_mode")
        val emailUnsubscribed = stringSetPreferencesKey("email_unsubscribed")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    /** SAF tree URIs the user granted (persisted URI permissions are taken by the caller). */
    val scanFolders: Flow<Set<String>> = context.dataStore.data.map { it[Keys.folders] ?: emptySet() }

    suspend fun addScanFolder(uri: String) {
        context.dataStore.edit { it[Keys.folders] = (it[Keys.folders] ?: emptySet()) + uri }
    }

    suspend fun removeScanFolder(uri: String) {
        context.dataStore.edit { it[Keys.folders] = (it[Keys.folders] ?: emptySet()) - uri }
    }

    /** Gmail-cleaner senders the user has already asked to stop emailing them (addresses only, never any mail content). */
    val emailUnsubscribed: Flow<Set<String>> = context.dataStore.data.map { it[Keys.emailUnsubscribed] ?: emptySet() }

    suspend fun addEmailUnsubscribed(addresses: Collection<String>) {
        if (addresses.isEmpty()) return
        context.dataStore.edit { it[Keys.emailUnsubscribed] = (it[Keys.emailUnsubscribed] ?: emptySet()) + addresses }
    }

    val categoryViewMode: Flow<ViewMode> = context.dataStore.data.map {
        it[Keys.viewMode]?.let { v -> runCatching { ViewMode.valueOf(v) }.getOrNull() } ?: ViewMode.LIST
    }

    suspend fun setCategoryViewMode(mode: ViewMode) {
        context.dataStore.edit { it[Keys.viewMode] = mode.name }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.theme] = mode.name }
    }

    suspend fun setOnboardingDone() {
        context.dataStore.edit { it[Keys.onboarding] = true }
    }

    private fun Preferences.toSettings() = AppSettings(
        themeMode = this[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
        onboardingDone = this[Keys.onboarding] ?: false,
    )
}
