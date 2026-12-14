package com.cloak.agent.phone

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

/** Finds, lists and opens launchable apps. Read-only discovery. */
class AppManager(private val context: Context) {

    data class AppEntry(
        val packageName: String,
        val label: String,
        val versionName: String?,
        val isSystem: Boolean,
    )

    data class AppPage(
        val apps: List<AppEntry>,
        val page: Int,
        val pageSize: Int,
        val total: Int,
    ) {
        val hasMore: Boolean get() = (page + 1) * pageSize < total
    }

    private val packageManager: PackageManager get() = context.packageManager

    fun listLaunchable(page: Int, pageSize: Int, includeSystem: Boolean): AppPage {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.queryIntentActivities(
                    launcherIntent,
                    PackageManager.ResolveInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())

        val seen = LinkedHashMap<String, AppEntry>()
        for (info in resolved) {
            val activity = info.activityInfo ?: continue
            val packageName = activity.packageName ?: continue
            val appInfo = activity.applicationInfo ?: continue
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (!includeSystem && isSystem) continue
            if (seen.containsKey(packageName)) continue
            seen[packageName] = AppEntry(
                packageName = packageName,
                label = runCatching { packageManager.getApplicationLabel(appInfo).toString() }
                    .getOrDefault(packageName),
                versionName = versionNameOf(packageName),
                isSystem = isSystem,
            )
        }

        val all = seen.values.sortedBy { it.label.lowercase() }
        val safePage = page.coerceAtLeast(0)
        val safeSize = pageSize.coerceIn(1, 100)
        val from = safePage * safeSize
        val slice = if (from >= all.size) emptyList() else {
            all.subList(from, minOf(from + safeSize, all.size)).toList()
        }
        return AppPage(apps = slice, page = safePage, pageSize = safeSize, total = all.size)
    }

    fun labelOf(packageName: String): String? = runCatching {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString()
    }.getOrNull()

    fun isInstalled(packageName: String): Boolean = runCatching {
        packageManager.getApplicationInfo(packageName, 0)
        true
    }.getOrDefault(false)

    fun launch(packageName: String): Boolean {
        val intent = runCatching { packageManager.getLaunchIntentForPackage(packageName) }
            .getOrNull() ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    fun openUrl(url: String): Boolean {
        val normalized = UrlValidator.validate(url) ?: return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolvable = runCatching { packageManager.resolveActivity(intent, 0) != null }
            .getOrDefault(false)
        if (!resolvable) return false
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    private fun versionNameOf(packageName: String): String? = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull()
}
