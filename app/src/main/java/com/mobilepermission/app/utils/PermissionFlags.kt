package com.mobilepermission.app.utils

/**
 * Флаги состояния разрешения из `PackageInfo.requestedPermissionsFlags`.
 *
 * Значения взяты из AOSP (core/java/android/content/pm/PackageInfo.java):
 *
 *  - `REQUESTED_PERMISSION_REQUIRED = 1 shl 0` — «разрешение обязательное».
 *    Платформа выставляет этот бит для КАЖДОГО запрошенного разрешения
 *    (services/core/java/com/android/server/pm/parsing/PackageInfoUtils.java),
 *    поэтому по нему нельзя судить о выдаче;
 *  - `REQUESTED_PERMISSION_GRANTED = 1 shl 1` — «разрешение выдано».
 *    Именно этот бит отражает фактическую выдачу runtime-разрешения
 *    для конкретного пользователя.
 *
 * Ошибка «`flag and 1 == 1`» была в самом распространённом месте: из-за неё
 * приложение считало выданными все разрешения без исключения.
 */
const val REQUESTED_PERMISSION_REQUIRED_FLAG = 0x00000001

/** Бит «разрешение выдано». */
const val REQUESTED_PERMISSION_GRANTED_FLAG = 0x00000002

/**
 * Выдано ли разрешение по флагам `requestedPermissionsFlags`.
 *
 * @param flags значение из массива `requestedPermissionsFlags`
 */
fun isGrantedByFlags(flags: Int): Boolean =
    flags and REQUESTED_PERMISSION_GRANTED_FLAG != 0
