package com.mobilepermission.app.utils

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast

object PermissionHelper {

    const val QUERY_ALL_PACKAGES = "android.permission.QUERY_ALL_PACKAGES"

    /**
     * Экран «Разрешения» конкретного приложения.
     * Константа Settings.ACTION_APP_PERMISSIONS_SETTINGS скрыта (@SystemApi),
     * поэтому используем её строковое значение.
     */
    private const val ACTION_APP_PERMISSIONS_SETTINGS = "android.settings.APP_PERMISSIONS_SETTINGS"

    /** Экран «Разрешения» конкретного приложения (Android 10+). */
    fun openAppPermissions(context: Context, packageName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                context.startActivity(
                    Intent(ACTION_APP_PERMISSIONS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
                return
            } catch (e: Exception) {
                /* переходим к общему экрану сведений */
            }
        }
        openAppDetails(context, packageName)
    }

    /** Экран «Сведения о приложении» — там же находится переключатель QUERY_ALL_PACKAGES. */
    fun openAppDetails(context: Context, packageName: String) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        } catch (e: Exception) {
            Toast.makeText(context, "Не удалось открыть настройки: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Экран «Специальный доступ → Видеть все приложения».
     *
     * Публичного Intent-константы для этого экрана нет: в Android 11+ переключатель
     * QUERY_ALL_PACKAGES живёт в карточке приложения (Сведения о приложении → Разрешения),
     * поэтому открываем именно её, а как запасной вариант — список всех приложений.
     */
    fun openSpecialAccessAllApps(context: Context) {
        val candidates = listOf(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        )
        for (intent in candidates) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                continue
            }
        }
        Toast.makeText(
            context,
            "Откройте вручную: Настройки → Приложения → Специальный доступ → Видеть все приложения",
            Toast.LENGTH_LONG
        ).show()
    }

    /** Экран разрешения установки приложений из неизвестных источников (нужен для OTA). */
    fun openInstallUnknownApps(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
                return
            } catch (e: Exception) {
                /* fallback */
            }
        }
        Toast.makeText(
            context,
            "Разрешите установку из неизвестных источников в настройках",
            Toast.LENGTH_LONG
        ).show()
    }

    /**
     * Попытка отозвать QUERY_ALL_PACKAGES напрямую через root.
     * Без root Android не позволяет стороннему приложению отзывать разрешения
     * других приложений, поэтому метод возвращает false, и вызывающий код
     * открывает системные настройки.
     */
    fun tryRevokeViaRoot(packageName: String, permission: String = QUERY_ALL_PACKAGES): Boolean {
        return runPmCommand("revoke", packageName, permission)
    }

    /**
     * Попытка выдать (включить) разрешение через root.
     * Без root Android также запрещает сторонним приложениям выдавать
     * разрешения другим приложениям — метод вернёт false.
     */
    fun tryGrantViaRoot(packageName: String, permission: String = QUERY_ALL_PACKAGES): Boolean {
        return runPmCommand("grant", packageName, permission)
    }

    private fun runPmCommand(action: String, packageName: String, permission: String): Boolean {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "pm $action $packageName $permission"))
            process.waitFor()
            process.exitValue() == 0
        } catch (e: Exception) {
            false
        }
    }

    /** ADB-команда для отзыва разрешения — копируется в буфер обмена. */
    fun adbRevokeCommand(packageName: String, permission: String = QUERY_ALL_PACKAGES): String =
        "adb shell pm revoke $packageName $permission"

    /** ADB-команда для выдачи разрешения — копируется в буфер обмена. */
    fun adbGrantCommand(packageName: String, permission: String = QUERY_ALL_PACKAGES): String =
        "adb shell pm grant $packageName $permission"

    fun copyToClipboard(context: Context, label: String, text: String) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        } catch (e: Exception) {
            Toast.makeText(context, "Не удалось скопировать: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun isRootAvailable(): Boolean {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
            process.waitFor()
            process.exitValue() == 0
        } catch (e: Exception) {
            false
        }
    }
}
