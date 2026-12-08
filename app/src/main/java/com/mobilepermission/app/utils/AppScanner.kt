package com.mobilepermission.app.utils

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import com.mobilepermission.app.data.AppPermission
import com.mobilepermission.app.data.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Сканирование установленных приложений и их запрошенных разрешений.
 *
 * Приложение само объявляет QUERY_ALL_PACKAGES — без этого Android 11+
 * показывает только те пакеты, которые попали в <queries>.
 */
object AppScanner {

    const val QUERY_ALL_PACKAGES = "android.permission.QUERY_ALL_PACKAGES"

    /**
     * Сканирование выполняется в фоновом потоке.
     *
     * Раньше оно шло по главному потоку: сотни вызовов PackageManager плюс
     * декодирование иконок всех приложений занимали десятки секунд — Android
     * показывал диалог «Приложение не отвечает» (ANR).
     */
    suspend fun scanInstalledApps(context: Context): List<InstalledApp> =
        withContext(Dispatchers.IO) {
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
                val flags = pkgInfo.requestedPermissionsFlags ?: IntArray(0)
                val hasQuery = permissions.contains(QUERY_ALL_PACKAGES)
                val runtimePermissions = permissions.filter { isRuntimePermission(pm, it) }.toSet()
                val granted = mutableSetOf<String>()
                val denied = mutableSetOf<String>()
                permissions.forEachIndexed { index, perm ->
                    val flag = flags.getOrElse(index) { 0 }
                    val isGranted = if (perm in runtimePermissions) {
                        // Runtime-разрешения: платформа ставит бит
                        // REQUESTED_PERMISSION_GRANTED. Бит REQUIRED (1)
                        // выставляется для КАЖДОГО запрошенного разрешения,
                        // поэтому по нему судить о выдаче нельзя.
                        isGrantedByFlags(flag)
                    } else {
                        // Install-time разрешения выдаются при установке, и
                        // requestedPermissionsFlags их состояние не отражает —
                        // платформа сообщает о нём только через checkPermission.
                        isInstallTimeGranted(pm, pkg, perm)
                    }
                    if (isGranted) granted.add(perm) else denied.add(perm)
                }
                val appName = try {
                    pm.getApplicationLabel(info).toString()
                } catch (e: Exception) {
                    pkg
                }
                // Иконки не грузим здесь: они тянутся лениво при отрисовке
                // списка (см. AppIcon) — так главный поток не встаёт.
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isEnabled = isPackageEnabled(pm, pkg)

                apps.add(
                    InstalledApp(
                        packageName = pkg,
                        appName = appName,
                        icon = null,
                        versionName = pkgInfo.versionName,
                        permissions = permissions,
                        hasQueryAllPackages = hasQuery,
                        isSystemApp = isSystem,
                        isEnabled = isEnabled,
                        grantedPermissions = granted,
                        deniedPermissions = denied,
                        runtimePermissions = runtimePermissions
                    )
                )
            } catch (e: Exception) {
                // повреждённые / недоступные пакеты пропускаем
            }
        }

        // Сначала приложения с QUERY_ALL_PACKAGES, затем по имени
        apps.sortedWith(
            compareByDescending<InstalledApp> { it.hasQueryAllPackages }
                .thenBy { it.appName.lowercase() }
        )
    }

    /**
     * Разрешение уровня DANGEROUS — это и есть «опасные» разрешения, которые
     * выдаются по согласию пользователя и отзываются через `pm revoke`.
     *
     * Определяем динамически по protectionLevel: жёсткий список в коде быстро
     * устаревает (новые версии Android добавляют разрешения), а protectionLevel —
     * единственный источник правды. Базовый уровень занимает младшие 4 бита.
     */
    private fun isRuntimePermission(pm: PackageManager, permission: String): Boolean =
        baseProtectionLevel(pm, permission) == PermissionInfo.PROTECTION_DANGEROUS

    /**
     * Состояние install-time разрешения (выдано при установке).
     *
     * Для уровня NORMAL ответ всегда «выдано»: такие разрешения платформа
     * выдаёт автоматически, и пользователь их не отзывает. Для остальных
     * (signature, internal) состояние спрашивается у платформы через
     * PackageManager.checkPermission — только она знает, выдано ли разрешение
     * в текущем пользователе (AOSP ApplicationPackageManager.checkPermission
     * подставляет user вызывающего процесса).
     */
    private fun isInstallTimeGranted(
        pm: PackageManager,
        packageName: String,
        permission: String
    ): Boolean {
        if (baseProtectionLevel(pm, permission) == PermissionInfo.PROTECTION_NORMAL) {
            return true
        }
        return try {
            pm.checkPermission(permission, packageName) == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            true
        }
    }

    /**
     * Базовый уровень защиты разрешения (младшие 4 бита protectionLevel).
     *
     * PROTECTION_UNKNOWN — разрешения нет в системе (например, вендорское
     * разрешение другого приложения).
     */
    private fun baseProtectionLevel(pm: PackageManager, permission: String): Int {
        PROTECTION_CACHE[permission]?.let { return it }
        val level = try {
            pm.getPermissionInfo(permission, 0).protectionLevel and PROTECTION_BASE_MASK
        } catch (e: Exception) {
            PROTECTION_UNKNOWN
        }
        PROTECTION_CACHE[permission] = level
        return level
    }

    /** Кэш: уникальных разрешений у всех приложений всего несколько десятков. */
    private val PROTECTION_CACHE = mutableMapOf<String, Int>()

    /** Младшие 4 бита protectionLevel — это базовый уровень защиты. */
    private const val PROTECTION_BASE_MASK = 0xF

    /** Разрешение неизвестно платформе. */
    private const val PROTECTION_UNKNOWN = -1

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

    /**
     * Плоский список всех пар «приложение — разрешение».
     * Позволяет управлять каждым разрешением по отдельности.
     */
    fun collectAllPermissions(apps: List<InstalledApp>): List<AppPermission> {
        val result = mutableListOf<AppPermission>()
        for (app in apps) {
            for (perm in app.permissions) {
                result.add(
                    AppPermission(
                        packageName = app.packageName,
                        appName = app.appName,
                        permission = perm,
                        granted = app.isGranted(perm),
                        isSystemApp = app.isSystemApp,
                        isRuntime = app.isRuntime(perm)
                    )
                )
            }
        }
        return result
    }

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
