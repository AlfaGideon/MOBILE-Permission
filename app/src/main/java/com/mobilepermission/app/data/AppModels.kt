package com.mobilepermission.app.data

import android.graphics.drawable.Drawable

data class InstalledApp(
    val packageName: String,
    val appName: String,
    val icon: Drawable?,
    val versionName: String?,
    val permissions: List<String>,
    val hasQueryAllPackages: Boolean,
    val isSystemApp: Boolean,
    val isEnabled: Boolean,
    /** Разрешения, которые реально выданы этому приложению. */
    val grantedPermissions: Set<String> = emptySet(),
    /** Разрешения, запрошенные, но не выданные. */
    val deniedPermissions: Set<String> = emptySet(),
    /**
     * Разрешения уровня DANGEROUS — именно они выдаются по согласию пользователя
     * и отзываются командой `pm revoke`. Определяются динамически по protectionLevel,
     * а не по захардкоженному списку.
     */
    val runtimePermissions: Set<String> = emptySet()
) {
    fun isGranted(permission: String): Boolean = permission in grantedPermissions

    /** Разрешение выдано по согласию (runtime) — его можно отозвать. */
    fun isRuntime(permission: String): Boolean = permission in runtimePermissions

    /**
     * Заменяет состояние разрешений на подтверждённое платформой.
     *
     * Нужно сразу после операции: клиентский кэш PackageManager
     * инвалидируется не мгновенно, поэтому повторное сканирование могло бы
     * вернуть старое состояние и показать «выдано» у только что отозванного
     * разрешения. Подтверждённые значения приходят из `dumpsys package`.
     */
    fun withVerifiedGrants(verified: Map<String, Boolean>): InstalledApp {
        if (verified.isEmpty()) return this
        val granted = grantedPermissions.toMutableSet()
        val denied = deniedPermissions.toMutableSet()
        for ((permission, isGranted) in verified) {
            if (isGranted) {
                granted.add(permission)
                denied.remove(permission)
            } else {
                denied.add(permission)
                granted.remove(permission)
            }
        }
        return copy(grantedPermissions = granted, deniedPermissions = denied)
    }
}

/** Одна строка глобального списка разрешений: приложение + конкретный параметр. */
data class AppPermission(
    val packageName: String,
    val appName: String,
    val permission: String,
    val granted: Boolean,
    val isSystemApp: Boolean,
    /** Разрешение уровня DANGEROUS — отзывается через pm revoke. */
    val isRuntime: Boolean = false
)

/**
 * Тип разрешения — от него зависит, как именно его можно отозвать или выдать.
 *
 * RUNTIME        — «опасное» разрешение, отзывается обычным `pm revoke` / `pm grant`.
 * APP_OP         — управляется AppOps: `appops set <pkg> <OP> ignore|allow`.
 * BATTERY        — исключение из оптимизации батареи: `cmd deviceidle whitelist -pkg <pkg>`.
 * SPECIAL_ACCESS — переключатель живёт в отдельном экране настроек.
 * MANIFEST       — действует, пока объявлено в манифесте приложения; отозвать нельзя.
 * NORMAL         — обычное разрешение, платформа не даёт его отозвать ничем.
 */
enum class PermissionKind {
    RUNTIME,
    APP_OP,
    BATTERY,
    SPECIAL_ACCESS,
    MANIFEST,
    NORMAL
}

/** Человеческое название типа — используется в интерфейсе. */
val PermissionKind.title: String
    get() = when (this) {
        PermissionKind.RUNTIME -> "Опасное разрешение — отзывается командой pm revoke"
        PermissionKind.APP_OP -> "Отключается через AppOps — блокирует саму возможность"
        PermissionKind.BATTERY -> "Отключается через оптимизацию батареи"
        PermissionKind.SPECIAL_ACCESS -> "Только через экран специального доступа"
        PermissionKind.MANIFEST -> "Действует, пока объявлено в манифесте — отозвать нельзя"
        PermissionKind.NORMAL -> "Обычное системное разрешение — отзыв недоступен"
    }

/** Можно ли это разрешение отозвать командой (а не через настройки). */
val PermissionKind.supportsShellCommand: Boolean
    get() = this == PermissionKind.RUNTIME ||
        this == PermissionKind.APP_OP ||
        this == PermissionKind.BATTERY

data class PermissionDetail(
    val name: String,
    val shortName: String,
    val description: String,
    val isDangerous: Boolean,
    val isQueryAllPackages: Boolean,
    val kind: PermissionKind = PermissionKind.NORMAL,
    /** Имя операции AppOps для команды `appops set`. */
    val appOp: String? = null,
    /** Экран настроек, где есть переключатель этого разрешения. */
    val settingsAction: String? = null
)

data class OtaRelease(
    val tagName: String,
    val name: String,
    val body: String,
    val apkUrl: String?,
    val publishedAt: String
)

enum class RiskLevel {
    SAFE, WARNING, DANGER
}

/** Опасные (runtime) разрешения — их можно отзывать через `pm revoke`. */
private val RUNTIME_PERMISSIONS = setOf(
    "READ_CALENDAR", "WRITE_CALENDAR", "CAMERA", "READ_CONTACTS", "WRITE_CONTACTS",
    "GET_ACCOUNTS", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION",
    "ACCESS_BACKGROUND_LOCATION", "RECORD_AUDIO", "READ_PHONE_STATE", "READ_PHONE_NUMBERS",
    "CALL_PHONE", "ANSWER_PHONE_CALLS", "READ_CALL_LOG", "WRITE_CALL_LOG", "ADD_VOICEMAIL",
    "USE_SIP", "PROCESS_OUTGOING_CALLS", "BODY_SENSORS", "SEND_SMS", "RECEIVE_SMS",
    "READ_SMS", "RECEIVE_WAP_PUSH", "RECEIVE_MMS", "READ_EXTERNAL_STORAGE",
    "WRITE_EXTERNAL_STORAGE", "ACCESS_MEDIA_LOCATION", "POST_NOTIFICATIONS",
    "BLUETOOTH_SCAN", "BLUETOOTH_ADVERTISE", "BLUETOOTH_CONNECT", "NEARBY_WIFI_DEVICES",
    "UWB_RANGING", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO",
    "READ_MEDIA_VISUAL_USER_SELECTED", "ACCEPT_HANDOVER", "ACTIVITY_RECOGNITION",
    "MANAGE_MEDIA"
)

/**
 * Разрешения, управляемые через AppOps.
 * Значение — имя операции для команды `appops set <pkg> <OP> ignore|allow`.
 *
 * Первые привязки (permission → AppOp) сверены с актуальным AOSP
 * (core/java/android/app/AppOpsManager.java). Специальные операции в конце
 * существуют как отдельные AppOp и работают через `appops set` без привязки
 * к manifest-разрешению.
 */
private val APP_OP_PERMISSIONS = mapOf(
    "ACCESS_COARSE_LOCATION" to "COARSE_LOCATION",
    "ACCESS_FINE_LOCATION" to "FINE_LOCATION",
    "CAMERA" to "CAMERA",
    "RECORD_AUDIO" to "RECORD_AUDIO",
    "READ_CONTACTS" to "READ_CONTACTS",
    "WRITE_CONTACTS" to "WRITE_CONTACTS",
    "READ_CALENDAR" to "READ_CALENDAR",
    "WRITE_CALENDAR" to "WRITE_CALENDAR",
    "READ_CALL_LOG" to "READ_CALL_LOG",
    "WRITE_CALL_LOG" to "WRITE_CALL_LOG",
    "CALL_PHONE" to "CALL_PHONE",
    "READ_SMS" to "READ_SMS",
    "RECEIVE_SMS" to "RECEIVE_SMS",
    "RECEIVE_MMS" to "RECEIVE_MMS",
    "RECEIVE_WAP_PUSH" to "RECEIVE_WAP_PUSH",
    "SEND_SMS" to "SEND_SMS",
    "PACKAGE_USAGE_STATS" to "GET_USAGE_STATS",
    "LOADER_USAGE_STATS" to "LOADER_USAGE_STATS",
    "POST_NOTIFICATIONS" to "POST_NOTIFICATION",
    "WRITE_SETTINGS" to "WRITE_SETTINGS",
    "ACCESS_WIFI_STATE" to "WIFI_SCAN",
    "VIBRATE" to "VIBRATE",
    "WAKE_LOCK" to "WAKE_LOCK",
    // Специальные операции AppOps (без привязки к manifest-разрешению).
    // Именно они позволяют ограничить возможности, выданные при установке:
    // разрешение остаётся выданным, но сама операция блокируется.
    "SYSTEM_ALERT_WINDOW" to "SYSTEM_ALERT_WINDOW",
    "REQUEST_INSTALL_PACKAGES" to "REQUEST_INSTALL_PACKAGES",
    "SCHEDULE_EXACT_ALARM" to "SCHEDULE_EXACT_ALARM",
    "MANAGE_EXTERNAL_STORAGE" to "MANAGE_EXTERNAL_STORAGE",
    "INTERACT_ACROSS_PROFILES" to "INTERACT_ACROSS_PROFILES",
    "FOREGROUND_SERVICE" to "START_FOREGROUND"
)

/** Экраны настроек, где есть переключатель специального доступа. */
private val SPECIAL_ACCESS_ACTIONS = mapOf(
    "REQUEST_INSTALL_PACKAGES" to "android.settings.MANAGE_UNKNOWN_APP_SOURCES",
    "SCHEDULE_EXACT_ALARM" to "android.settings.REQUEST_SCHEDULE_EXACT_ALARM",
    "PACKAGE_USAGE_STATS" to "android.settings.USAGE_ACCESS_SETTINGS",
    "BIND_NOTIFICATION_LISTENER_SERVICE" to "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS",
    "SYSTEM_ALERT_WINDOW" to "android.settings.action.MANAGE_OVERLAY_PERMISSION",
    "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" to "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS",
    "BIND_ACCESSIBILITY_SERVICE" to "android.settings.ACCESSIBILITY_SETTINGS",
    "WRITE_SETTINGS" to "android.settings.WRITE_SETTINGS",
    "QUERY_ALL_PACKAGES" to "android.settings.MANAGE_ALL_APPLICATIONS_SETTINGS"
)

private val DESCRIPTIONS: Map<String, Pair<String, Boolean>> = mapOf(
    "QUERY_ALL_PACKAGES" to (
        "Запрос информации обо всех пакетах: приложение получает полный список установленных программ. " +
            "Банковские приложения могут по нему определять root, VPN, эмуляторы и конкурентов и ограничивать свою работу. " +
            "Разрешение действует, пока оно объявлено в манифесте приложения — отозвать его нельзя, " +
            "нужно обновление приложения или его удаление." to true
        ),
    "CALL_PHONE" to ("Совершение звонков без подтверждения" to true),
    "RECORD_AUDIO" to ("Запись аудио / доступ к микрофону" to true),
    "CAMERA" to ("Доступ к камере" to true),
    "ACCESS_FINE_LOCATION" to ("Точное местоположение (GPS)" to true),
    "ACCESS_COARSE_LOCATION" to ("Приблизительное местоположение" to true),
    "ACCESS_BACKGROUND_LOCATION" to ("Местоположение в фоне" to true),
    "READ_CONTACTS" to ("Чтение контактов" to true),
    "READ_SMS" to ("Чтение SMS" to true),
    "RECEIVE_SMS" to ("Приём SMS" to true),
    "READ_CALL_LOG" to ("Чтение журнала звонков" to true),
    "BODY_SENSORS" to ("Доступ к датчикам тела (пульс и т.д.)" to true),
    "ACTIVITY_RECOGNITION" to ("Распознавание физической активности" to true),
    "READ_EXTERNAL_STORAGE" to ("Чтение файлов во внешнем хранилище" to true),
    "WRITE_EXTERNAL_STORAGE" to ("Запись файлов во внешнее хранилище" to true),
    "READ_MEDIA_IMAGES" to ("Чтение фото и изображений" to true),
    "READ_MEDIA_VIDEO" to ("Чтение видео" to true),
    "READ_MEDIA_AUDIO" to ("Чтение аудио" to true),
    "BLUETOOTH_CONNECT" to ("Подключение к Bluetooth-устройствам" to true),
    "BLUETOOTH_SCAN" to ("Поиск Bluetooth-устройств рядом" to true),
    "NEARBY_WIFI_DEVICES" to ("Поиск Wi-Fi устройств рядом" to true),
    "POST_NOTIFICATIONS" to ("Показ уведомлений" to true),
    "SCHEDULE_EXACT_ALARM" to ("Точные будильники и таймеры — приложение может будить вас в любой момент" to false),
    "USE_FULL_SCREEN_INTENT" to ("Полноэкранные уведомления" to true),
    "REQUEST_INSTALL_PACKAGES" to ("Установка других приложений прямо из этого приложения" to false),
    "SYSTEM_ALERT_WINDOW" to ("Окна поверх других приложений" to false),
    "BIND_ACCESSIBILITY_SERVICE" to ("Сервис доступности — может читать весь экран и нажимать кнопки" to false),
    "BIND_NOTIFICATION_LISTENER_SERVICE" to ("Доступ к уведомлениям всех приложений" to false),
    "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" to ("Отключение оптимизации батареи — работает в фоне без ограничений" to false),
    "PACKAGE_USAGE_STATS" to ("Статистика использования приложений — видно, какие программы вы запускаете" to false),
    "GET_TASKS" to ("Список запущенных задач" to true),
    "WRITE_SETTINGS" to ("Изменение системных настроек" to false),
    "MANAGE_EXTERNAL_STORAGE" to ("Доступ ко всем файлам на устройстве" to false),
    "WAKE_LOCK" to ("Запрет устройству засыпать — держит процессы в фоне" to false),
    "CHANGE_WIFI_STATE" to ("Включение и выключение Wi-Fi" to false),
    "ACCESS_NETWORK_STATE" to ("Просмотр сетевых подключений" to false),
    "ACCESS_WIFI_STATE" to ("Просмотр подключений Wi-Fi" to false),
    "INTERNET" to ("Неограниченный доступ к интернету" to false),
    "RECEIVE_BOOT_COMPLETED" to ("Запуск при включении устройства" to false)
)

/**
 * Описание разрешения.
 *
 * @param isRuntime признак того, что разрешение уровня DANGEROUS (выдано по
 *   согласию пользователя и отзывается через `pm revoke`). Приходит динамически
 *   из PackageManager — жёсткий список в коде быстро устаревает.
 */
fun describePermission(permission: String, isRuntime: Boolean = false): PermissionDetail {
    val short = permission.substringAfterLast(".")
    val simple = short.substringAfterLast(".")

    val (desc, staticDangerous) = DESCRIPTIONS[simple] ?: ("Системное разрешение" to false)
    // Разрешение уровня DANGEROUS по определению «опасное», даже если для
    // конкретного названия нет описания в списке.
    val dangerous = staticDangerous || isRuntime
    val isQuery = simple == "QUERY_ALL_PACKAGES"

    val kind: PermissionKind
    val appOp: String?
    val settingsAction: String?
    when {
        // QUERY_ALL_PACKAGES — единственное разрешение, которое даёт доступ
        // к списку всех пакетов именно по факту объявления в манифесте.
        // Ни pm revoke, ни AppOps-режим на это не влияют (проверено по AOSP:
        // AppsFilterUtils.requestsQueryAllPackages() смотрит только манифест).
        simple == "QUERY_ALL_PACKAGES" -> {
            kind = PermissionKind.MANIFEST
            appOp = null
            settingsAction = SPECIAL_ACCESS_ACTIONS[simple]
        }
        // isRuntime приходит динамически (protectionLevel == DANGEROUS) —
        // так отзыв работает и для разрешений, которых нет в списке.
        simple in RUNTIME_PERMISSIONS || isRuntime -> {
            kind = PermissionKind.RUNTIME
            appOp = APP_OP_PERMISSIONS[simple]
            settingsAction = SPECIAL_ACCESS_ACTIONS[simple]
        }
        simple == "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" -> {
            kind = PermissionKind.BATTERY
            appOp = null
            settingsAction = SPECIAL_ACCESS_ACTIONS[simple]
        }
        APP_OP_PERMISSIONS.containsKey(simple) -> {
            kind = PermissionKind.APP_OP
            appOp = APP_OP_PERMISSIONS[simple]
            settingsAction = SPECIAL_ACCESS_ACTIONS[simple]
        }
        SPECIAL_ACCESS_ACTIONS.containsKey(simple) -> {
            kind = PermissionKind.SPECIAL_ACCESS
            appOp = null
            settingsAction = SPECIAL_ACCESS_ACTIONS[simple]
        }
        else -> {
            kind = PermissionKind.NORMAL
            appOp = null
            settingsAction = null
        }
    }

    return PermissionDetail(
        permission, short, desc, dangerous, isQuery, kind, appOp, settingsAction
    )
}

fun riskForApp(app: InstalledApp): RiskLevel {
    return when {
        app.hasQueryAllPackages -> RiskLevel.DANGER
        app.permissions.any { it in listOf(
            "android.permission.READ_SMS",
            "android.permission.READ_CALL_LOG",
            "android.permission.BIND_ACCESSIBILITY_SERVICE",
            "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
            "android.permission.SYSTEM_ALERT_WINDOW"
        )} -> RiskLevel.WARNING
        else -> RiskLevel.SAFE
    }
}
