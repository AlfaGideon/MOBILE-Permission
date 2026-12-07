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
    val deniedPermissions: Set<String> = emptySet()
) {
    fun isGranted(permission: String): Boolean = permission in grantedPermissions
}

/** Одна строка глобального списка разрешений: приложение + конкретный параметр. */
data class AppPermission(
    val packageName: String,
    val appName: String,
    val permission: String,
    val granted: Boolean,
    val isSystemApp: Boolean
)

data class PermissionDetail(
    val name: String,
    val shortName: String,
    val description: String,
    val isDangerous: Boolean,
    val isQueryAllPackages: Boolean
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

fun describePermission(permission: String): PermissionDetail {
    val short = permission.substringAfterLast(".")
    val (desc, dangerous, isQuery) = when (permission) {
        "android.permission.QUERY_ALL_PACKAGES" -> Triple(
            "Запрос информации обо всех пакетах. Позволяет приложению видеть ВСЕ установленные приложения на устройстве. Банковские и другие приложения могут по списку установленных приложений делать выводы (например, наличие root, VPN, конкурентов) и ограничивать функциональность.",
            true, true
        )
        "android.permission.CALL_PHONE" -> Triple("Совершение звонков без подтверждения", true, false)
        "android.permission.RECORD_AUDIO" -> Triple("Запись аудио / доступ к микрофону", true, false)
        "android.permission.CAMERA" -> Triple("Доступ к камере", true, false)
        "android.permission.ACCESS_FINE_LOCATION" -> Triple("Точное местоположение (GPS)", true, false)
        "android.permission.ACCESS_COARSE_LOCATION" -> Triple("Приблизительное местоположение", true, false)
        "android.permission.READ_CONTACTS" -> Triple("Чтение контактов", true, false)
        "android.permission.READ_SMS" -> Triple("Чтение SMS", true, false)
        "android.permission.READ_CALL_LOG" -> Triple("Чтение журнала звонков", true, false)
        "android.permission.BODY_SENSORS" -> Triple("Доступ к датчикам тела (пульс и т.д.)", true, false)
        "android.permission.ACTIVITY_RECOGNITION" -> Triple("Распознавание физической активности", true, false)
        "android.permission.READ_EXTERNAL_STORAGE" -> Triple("Чтение файлов во внешнем хранилище", true, false)
        "android.permission.WRITE_EXTERNAL_STORAGE" -> Triple("Запись файлов во внешнее хранилище", true, false)
        "android.permission.READ_MEDIA_IMAGES" -> Triple("Чтение фото и изображений", true, false)
        "android.permission.READ_MEDIA_VIDEO" -> Triple("Чтение видео", true, false)
        "android.permission.READ_MEDIA_AUDIO" -> Triple("Чтение аудио", true, false)
        "android.permission.BLUETOOTH_CONNECT" -> Triple("Подключение к Bluetooth-устройствам", true, false)
        "android.permission.NEARBY_WIFI_DEVICES" -> Triple("Поиск Wi-Fi устройств рядом", true, false)
        "android.permission.POST_NOTIFICATIONS" -> Triple("Показ уведомлений", true, false)
        "android.permission.SCHEDULE_EXACT_ALARM" -> Triple("Точные будильники", true, false)
        "android.permission.USE_FULL_SCREEN_INTENT" -> Triple("Полноэкранные уведомления", true, false)
        "android.permission.REQUEST_INSTALL_PACKAGES" -> Triple("Запрос установки пакетов (OTA-обновления)", true, false)
        "android.permission.SYSTEM_ALERT_WINDOW" -> Triple("Поверх других окон", true, false)
        "android.permission.BIND_ACCESSIBILITY_SERVICE" -> Triple("Сервис доступности (может читать экран)", true, false)
        "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE" -> Triple("Доступ к уведомлениям", true, false)
        "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" -> Triple("Отключение оптимизации батареи", true, false)
        "android.permission.PACKAGE_USAGE_STATS" -> Triple("Статистика использования приложений", true, false)
        "android.permission.GET_TASKS" -> Triple("Список запущенных задач", true, false)
        else -> Triple("Системное разрешение", false, false)
    }
    return PermissionDetail(permission, short, desc, dangerous, isQuery)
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
