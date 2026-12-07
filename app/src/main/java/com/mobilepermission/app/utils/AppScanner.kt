package com.mobilepermission.app.utils

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.mobilepermission.app.data.InstalledApp

/**
 * Сканирование установленных приложений и их запрошенных разрешений.
 *
 * Приложение само объявляет QUERY_ALL_PACKAGES — без этого Android 11+
 * показывает только те пакеты, которые попали в <queries>.
 */
object AppScanner {

    const val QUERY_ALL_PACKAGES = "android.permission.QUERY_ALL_PACKAGES"

    fun scanInstalledApps(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val apps = mutableListOf<InstalledApp>()

        val packages = try {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
        } catch (e: Exception) {
            emptyList()
        }

        for (info in packages) {
            val pkg = info.packageName
            try {
                val pkgInfo = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
                val permissions = pkgInfo.requestedPermissions?.toList() ?: emptyList()
                val hasQuery = permissions.contains(QUERY_ALL_PACKAGES)
                val appName = try {
                    pm.getApplicationLabel(info).toString()
                } catch (e: Exception) {
                    pkg
                }
                val icon = try { pm.getApplicationIcon(info) } catch (e: Exception) { null }
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isEnabled = isPackageEnabled(pm, pkg)

                apps.add(
                    InstalledApp(
                        packageName = pkg,
                        appName = appName,
                        icon = icon,
                        versionName = pkgInfo.versionName,
                        permissions = permissions,
                        hasQueryAllPackages = hasQuery,
                        isSystemApp = isSystem,
                        isEnabled = isEnabled
                    )
                )
            } catch (e: Exception) {
                // повреждённые / недоступные пакеты пропускаем
            }
        }

        // Сначала приложения с QUERY_ALL_PACKAGES, затем по имени
        return apps.sortedWith(
            compareByDescending<InstalledApp> { it.hasQueryAllPackages }
                .thenBy { it.appName.lowercase() }
        )
    }

    private fun isPackageEnabled(pm: PackageManager, pkg: String): Boolean {
        return try {
            when (pm.getApplicationEnabledSetting(pkg)) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
                else -> true
            }
        } catch (e: Exception) {
            true
        }
    }

    fun findQueryAllPackagesApps(apps: List<InstalledApp>): List<InstalledApp> =
        apps.filter { it.hasQueryAllPackages }

    /** Приложения, запрашивающие потенциально опасные разрешения. */
    fun findSensitiveApps(apps: List<InstalledApp>): List<InstalledApp> {
        val sensitive = setOf(
            "android.permission.QUERY_ALL_PACKAGES",
            "android.permission.READ_SMS",
            "android.permission.RECEIVE_SMS",
            "android.permission.READ_CALL_LOG",
            "android.permission.BIND_ACCESSIBILITY_SERVICE",
            "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
            "android.permission.SYSTEM_ALERT_WINDOW",
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.PACKAGE_USAGE_STATS",
            "android.permission.READ_MEDIA_IMAGES"
        )
        return apps.filter { app -> app.permissions.any { it in sensitive } }
    }
}
