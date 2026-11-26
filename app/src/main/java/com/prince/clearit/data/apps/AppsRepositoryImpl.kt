package com.prince.clearit.data.apps

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.storage.StorageManager
import com.prince.clearit.di.IoDispatcher
import com.prince.clearit.domain.model.InstalledApp
import com.prince.clearit.domain.repository.AppsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Reads installed apps, when each was last opened (UsageStatsManager) and how much space it uses (StorageStatsManager).
 * Everything stays on the device. Both managers need the user to switch on "usage access" for Clearit in system settings.
 *
 * Which apps are visible comes from the <queries> launcher intent in the manifest, so no QUERY_ALL_PACKAGES is needed.
 */
@Singleton
class AppsRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) : AppsRepository {

    override fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    override suspend fun loadApps(): List<InstalledApp> = withContext(io) {
        if (!hasUsageAccess()) return@withContext emptyList()
        val pm = context.packageManager
        val now = System.currentTimeMillis()
        val lastUsed = lastUsedByPackage(now)
        val storage = context.getSystemService(StorageStatsManager::class.java)

        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchable = pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.toSet()

        launchable.mapNotNull { pkg ->
            currentCoroutineContext().ensureActive()
            if (pkg == context.packageName) return@mapNotNull null
            val info = try { pm.getApplicationInfo(pkg, 0) } catch (_: PackageManager.NameNotFoundException) { return@mapNotNull null }
            // Never offer system apps (including updated ones such as Chrome): they can't be fully uninstalled.
            if (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) return@mapNotNull null
            val pkgInfo = try { pm.getPackageInfo(pkg, 0) } catch (_: PackageManager.NameNotFoundException) { return@mapNotNull null }
            InstalledApp(
                packageName = pkg,
                label = pm.getApplicationLabel(info).toString(),
                sizeBytes = sizeOf(storage, pkg, info),
                lastUsedMs = lastUsed[pkg] ?: 0L,
                installedMs = pkgInfo.firstInstallTime,
            )
        }
    }

    /** Latest "was in the foreground" time per package over the last ~14 months (Android keeps yearly buckets). */
    private fun lastUsedByPackage(now: Long): Map<String, Long> {
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return emptyMap()
        val stats = try {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_YEARLY, now - 14L * 30 * 24 * 60 * 60 * 1000, now)
        } catch (_: SecurityException) { null } ?: return emptyMap()
        val out = HashMap<String, Long>()
        for (s in stats) {
            var t = s.lastTimeUsed
            if (Build.VERSION.SDK_INT >= 29) t = maxOf(t, s.lastTimeVisible)
            // Foreground-service time is deliberately ignored: a background service is not the user opening the app.
            if (t > 0 && t > (out[s.packageName] ?: 0L)) out[s.packageName] = t
        }
        return out
    }

    private fun sizeOf(storage: StorageStatsManager?, pkg: String, info: ApplicationInfo): Long? = try {
        val s = storage?.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, UserHandle.getUserHandleForUid(info.uid))
        s?.let { it.appBytes + it.dataBytes + it.cacheBytes }
    } catch (_: Exception) { null }
}
