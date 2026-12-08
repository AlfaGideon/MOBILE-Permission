package com.mobilepermission.app.utils

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.mobilepermission.app.data.PermissionKind
import com.mobilepermission.app.data.describePermission
import com.mobilepermission.app.data.supportsShellCommand

object PermissionHelper {

    const val QUERY_ALL_PACKAGES = "android.permission.QUERY_ALL_PACKAGES"

    /** AppOp «запрос информации обо всех пакетах» — используется только для диагностики. */
    private const val OPSTR_QUERY_ALL_PACKAGES = "android:query_all_packages"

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
     * Открывает экран, где реально есть переключатель для конкретного разрешения.
     * Для большинства «излишних» разрешений это отдельный раздел настроек,
     * а не общий список «Все разрешения», где переключателей нет.
     */
    fun openPermissionSettings(context: Context, packageName: String, permission: String) {
        val detail = describePermission(permission)
        val action = detail.settingsAction
        if (action != null) {
            val candidates = listOf(
                Intent(action).apply { data = Uri.parse("package:$packageName") },
                Intent(action),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
            for (intent in candidates) {
                try {
                    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return
                } catch (e: Exception) {
                    continue
                }
            }
        }
        openAppDetails(context, packageName)
    }

    /**
     * Экран «Специальный доступ → Видеть все приложения».
     * В AOSP такого экрана нет (там только сведения о приложении), зато
     * он есть у many OEM — поэтому перебираем варианты и не падаем.
     */
    fun openSpecialAccessAllApps(context: Context) {
        val candidates = listOf(
            Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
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
     * Команда, которая отзывает конкретное разрешение.
     *
     * Тип разрешения определяет способ отзыва:
     *  - RUNTIME  → `pm revoke` (штатный механизм платформы);
     *  - APP_OP   → `appops set <pkg> <OP> ignore`;
     *  - BATTERY  → `cmd deviceidle whitelist -pkg`;
     *  - MANIFEST / SPECIAL_ACCESS / NORMAL → отозвать нельзя (null).
     *
     * Для QUERY_ALL_PACKAGES возвращается null намеренно: это не runtime-разрешение,
     * платформа отклоняет `pm revoke` с ошибкой «is not a changeable permission type»,
     * а режим AppOps на видимость пакетов не влияет.
     *
     * @param userId активный пользователь. Без него `pm` и `appops` работают
     *   с user 0 — на устройстве с рабочим профилем это означает отзыв
     *   разрешения не у того пользователя. Поэтому активный пользователь
     *   передаётся явно.
     */
    fun revokeCommand(
        packageName: String,
        permission: String,
        isRuntime: Boolean = false,
        userId: Int? = null
    ): String? {
        val detail = describePermission(permission, isRuntime)
        return when (detail.kind) {
            PermissionKind.RUNTIME -> "pm revoke${userOption(userId)} $packageName $permission"
            PermissionKind.APP_OP -> detail.appOp?.let {
                appOpCommand(packageName, it, grant = false, userId = userId)
            }
            PermissionKind.BATTERY -> batteryCommand(packageName, grant = false)
            PermissionKind.SPECIAL_ACCESS, PermissionKind.MANIFEST, PermissionKind.NORMAL -> null
        }
    }

    /**
     * Команда, которая возвращает разрешение.
     *
     * @param userId активный пользователь — см. [revokeCommand].
     */
    fun grantCommand(
        packageName: String,
        permission: String,
        isRuntime: Boolean = false,
        userId: Int? = null
    ): String? {
        val detail = describePermission(permission, isRuntime)
        return when (detail.kind) {
            PermissionKind.RUNTIME -> "pm grant${userOption(userId)} $packageName $permission"
            PermissionKind.APP_OP -> detail.appOp?.let {
                appOpCommand(packageName, it, grant = true, userId = userId)
            }
            PermissionKind.BATTERY -> batteryCommand(packageName, grant = true)
            PermissionKind.SPECIAL_ACCESS, PermissionKind.MANIFEST, PermissionKind.NORMAL -> null
        }
    }

    /**
     * Команда выдачи runtime-разрешения.
     *
     * В отличие от [grantCommand] всегда возвращает команду: тип разрешения
     * здесь уже известен — runtime.
     */
    fun runtimeGrantCommand(
        packageName: String,
        permission: String,
        userId: Int? = null
    ): String = "pm grant${userOption(userId)} $packageName $permission"

    /**
     * Команда отзыва runtime-разрешения.
     *
     * В отличие от [revokeCommand] всегда возвращает команду.
     */
    fun runtimeRevokeCommand(
        packageName: String,
        permission: String,
        userId: Int? = null
    ): String = "pm revoke${userOption(userId)} $packageName $permission"

    /**
     * Команда AppOps: `appops set [--user N] <pkg> <OP> allow|ignore`.
     *
     * @param userId активный пользователь — без него appops работает с user 0.
     */
    fun appOpCommand(
        packageName: String,
        op: String,
        grant: Boolean,
        userId: Int? = null
    ): String {
        val mode = if (grant) "allow" else "ignore"
        return "appops set${userOption(userId)} $packageName $op $mode"
    }

    /** Чтение режима AppOps: `appops get [--user N] <pkg> <OP>`. */
    fun appOpGetCommand(packageName: String, op: String, userId: Int? = null): String =
        "appops get${userOption(userId)} $packageName $op"

    /** Включение или исключение приложения из оптимизации батареи. */
    fun batteryCommand(packageName: String, grant: Boolean): String {
        val sign = if (grant) "+" else "-"
        return "cmd deviceidle whitelist ${sign}pkg $packageName"
    }

    /** Текущий список исключений из оптимизации батареи. */
    fun batteryListCommand(): String = "cmd deviceidle whitelist"

    /** Необязательный параметр `--user N` для команд pm и appops. */
    private fun userOption(userId: Int?): String =
        if (userId == null) "" else " --user $userId"

    /**
     * Диагностическая команда — ничего не меняет, только показывает состояние.
     * Используется для QUERY_ALL_PACKAGES и специальных доступов.
     */
    fun inspectCommand(
        packageName: String,
        permission: String,
        isRuntime: Boolean = false,
        userId: Int? = null
    ): String {
        val detail = describePermission(permission, isRuntime)
        return when (detail.kind) {
            PermissionKind.MANIFEST ->
                "appops get${userOption(userId)} $packageName $OPSTR_QUERY_ALL_PACKAGES"
            PermissionKind.APP_OP -> detail.appOp?.let {
                appOpGetCommand(packageName, it, userId)
            } ?: "dumpsys package $packageName"
            PermissionKind.BATTERY -> batteryListCommand()
            PermissionKind.RUNTIME, PermissionKind.SPECIAL_ACCESS, PermissionKind.NORMAL ->
                "dumpsys package $packageName"
        }
    }

    /**
     * Полный список операций AppOps приложения — то есть что ему реально
     * разрешено делать сейчас. Команда ничего не меняет, только показывает.
     */
    fun appOpsListCommand(packageName: String, userId: Int? = null): String =
        "appops get${userOption(userId)} $packageName"

    /**
     * Отключение приложения для текущего пользователя.
     *
     * Единственный способ прекратить доступ, выданный при установке: разрешение
     * остаётся в манифесте, но приложение не запускается и ничего не видит.
     * Действие обратимо — `pm enable` возвращает приложение как было.
     */
    fun disableAppCommand(packageName: String, userId: Int = 0): String =
        "pm disable-user --user $userId $packageName"

    /** Обратное действие: включить отключённое приложение. */
    fun enableAppCommand(packageName: String, userId: Int = 0): String =
        "pm enable --user $userId $packageName"

    /** Команда в формате для ручного выполнения через ADB. */
    fun adbCommand(command: String): String = "adb shell $command"

    /**
     * Готовая ADB-команда для копирования: действие — если оно доступно,
     * иначе диагностика (ничего не меняет).
     */
    fun adbCommandFor(
        packageName: String,
        permission: String,
        currentlyGranted: Boolean,
        isRuntime: Boolean = false,
        userId: Int? = null
    ): String {
        val detail = describePermission(permission, isRuntime)
        val command = if (detail.kind.supportsShellCommand) {
            if (currentlyGranted) revokeCommand(packageName, permission, isRuntime, userId)
            else grantCommand(packageName, permission, isRuntime, userId)
        } else {
            null
        }
        return adbCommand(command ?: inspectCommand(packageName, permission, isRuntime, userId))
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
            Toast.makeText(context, "Скопировано в буфер обмена", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(context, "Не удалось скопировать: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
