package com.mobilepermission.app

import com.mobilepermission.app.data.PermissionKind
import com.mobilepermission.app.data.describePermission
import com.mobilepermission.app.data.supportsShellCommand
import com.mobilepermission.app.utils.PermissionHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверка классификации разрешений и команд, которые приложение может выполнить.
 *
 * Основа — выводы аудита AOSP:
 *  - QUERY_ALL_PACKAGES действует по факту объявления в манифесте, отозвать нельзя;
 *  - имена AppOps-операций взяты из актуального AppOpsManager;
 *  - батарея управляется через cmd deviceidle whitelist.
 */
class PermissionKindTest {

    @Test
    fun cameraIsRuntimePermission() {
        val detail = describePermission("android.permission.CAMERA")
        assertEquals(PermissionKind.RUNTIME, detail.kind)
        assertTrue(detail.kind.supportsShellCommand)
    }

    @Test
    fun runtimePermissionIsRevokedWithPmRevoke() {
        assertEquals(
            "pm revoke com.example.app android.permission.CAMERA",
            PermissionHelper.revokeCommand("com.example.app", "android.permission.CAMERA")
        )
        assertEquals(
            "pm grant com.example.app android.permission.CAMERA",
            PermissionHelper.grantCommand("com.example.app", "android.permission.CAMERA")
        )
    }

    @Test
    fun queryAllPackagesIsManifestKindAndCannotBeRevoked() {
        val detail = describePermission("android.permission.QUERY_ALL_PACKAGES")
        assertEquals(PermissionKind.MANIFEST, detail.kind)
        assertTrue(detail.isQueryAllPackages)
        assertNull(
            PermissionHelper.revokeCommand("com.example.app", "android.permission.QUERY_ALL_PACKAGES")
        )
        assertNull(
            PermissionHelper.grantCommand("com.example.app", "android.permission.QUERY_ALL_PACKAGES")
        )
    }

    @Test
    fun queryAllPackagesInspectionIsReadOnly() {
        val command = PermissionHelper.inspectCommand(
            "com.example.app", "android.permission.QUERY_ALL_PACKAGES"
        )
        assertTrue(command.startsWith("appops get "))
        assertFalse(command.contains(" set "))
    }

    @Test
    fun appOpsPermissionsUseAospOperationNames() {
        assertEquals("FINE_LOCATION", describePermission("android.permission.ACCESS_FINE_LOCATION").appOp)
        assertEquals("COARSE_LOCATION", describePermission("android.permission.ACCESS_COARSE_LOCATION").appOp)
        assertEquals("POST_NOTIFICATION", describePermission("android.permission.POST_NOTIFICATIONS").appOp)
        assertEquals("GET_USAGE_STATS", describePermission("android.permission.PACKAGE_USAGE_STATS").appOp)
        assertEquals("WRITE_SETTINGS", describePermission("android.permission.WRITE_SETTINGS").appOp)
    }

    @Test
    fun appOpRevokeUsesIgnoreAndGrantUsesAllow() {
        assertEquals(
            "appops set com.example.app WRITE_SETTINGS ignore",
            PermissionHelper.revokeCommand("com.example.app", "android.permission.WRITE_SETTINGS")
        )
        assertEquals(
            "appops set com.example.app WRITE_SETTINGS allow",
            PermissionHelper.grantCommand("com.example.app", "android.permission.WRITE_SETTINGS")
        )
    }

    @Test
    fun batteryPermissionUsesDeviceIdleWhitelist() {
        val detail = describePermission("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS")
        assertEquals(PermissionKind.BATTERY, detail.kind)
        assertEquals(
            "cmd deviceidle whitelist -pkg com.example.app",
            PermissionHelper.revokeCommand(
                "com.example.app", "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"
            )
        )
        assertEquals(
            "cmd deviceidle whitelist +pkg com.example.app",
            PermissionHelper.grantCommand(
                "com.example.app", "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"
            )
        )
    }

    @Test
    fun specialAccessHasNoShellCommand() {
        val detail = describePermission("android.permission.BIND_ACCESSIBILITY_SERVICE")
        assertEquals(PermissionKind.SPECIAL_ACCESS, detail.kind)
        assertNull(
            PermissionHelper.revokeCommand("com.example.app", "android.permission.BIND_ACCESSIBILITY_SERVICE")
        )
        assertNull(
            PermissionHelper.grantCommand("com.example.app", "android.permission.BIND_ACCESSIBILITY_SERVICE")
        )
    }

    @Test
    fun normalPermissionHasNoShellCommand() {
        val detail = describePermission("android.permission.INTERNET")
        assertEquals(PermissionKind.NORMAL, detail.kind)
        assertNull(PermissionHelper.revokeCommand("com.example.app", "android.permission.INTERNET"))
    }

    @Test
    fun adbCommandFallsBackToInspectionForManifestPermission() {
        val text = PermissionHelper.adbCommandFor(
            "com.example.app", "android.permission.QUERY_ALL_PACKAGES", true
        )
        assertTrue(text.startsWith("adb shell appops get "))
        assertFalse(text.contains("revoke"))
    }

    @Test
    fun adbCommandUsesActionWhenItIsAvailable() {
        val text = PermissionHelper.adbCommandFor(
            "com.example.app", "android.permission.CAMERA", true
        )
        assertEquals("adb shell pm revoke com.example.app android.permission.CAMERA", text)
    }

    @Test
    fun dynamicallyDetectedRuntimePermissionIsRevocable() {
        val permission = "com.vendor.permission.CUSTOM_RISKY"
        val detail = describePermission(permission, isRuntime = true)
        assertEquals(PermissionKind.RUNTIME, detail.kind)
        assertTrue(detail.isDangerous)
        assertEquals(
            "pm revoke com.example.app com.vendor.permission.CUSTOM_RISKY",
            PermissionHelper.revokeCommand("com.example.app", permission, isRuntime = true)
        )
        assertEquals(
            "pm grant com.example.app com.vendor.permission.CUSTOM_RISKY",
            PermissionHelper.grantCommand("com.example.app", permission, isRuntime = true)
        )
    }

    @Test
    fun dynamicRuntimeDetectionBeatsTheStaticList() {
        // Разрешения нет в захардкоженном списке: без динамической проверки оно
        // попадало в NORMAL, команда была null — и кнопка вела в настройки.
        val permission = "com.vendor.permission.CUSTOM_RISKY"
        assertEquals(PermissionKind.NORMAL, describePermission(permission).kind)
        assertEquals(PermissionKind.RUNTIME, describePermission(permission, isRuntime = true).kind)
    }

    @Test
    fun adbCommandUsesPmRevokeForDynamicRuntimePermission() {
        val permission = "com.vendor.permission.CUSTOM_RISKY"
        val text = PermissionHelper.adbCommandFor(
            "com.example.app", permission, true, isRuntime = true
        )
        assertEquals("adb shell pm revoke com.example.app com.vendor.permission.CUSTOM_RISKY", text)
    }

    @Test
    fun installTimeCapabilitiesAreManagedThroughAppOps() {
        // Разрешения уровня normal нельзя отозвать через pm revoke, но саму
        // операцию можно заблокировать через AppOps.
        val detail = describePermission("android.permission.MANAGE_EXTERNAL_STORAGE")
        assertEquals(PermissionKind.APP_OP, detail.kind)
        assertEquals("MANAGE_EXTERNAL_STORAGE", detail.appOp)
        assertEquals(
            "appops set com.example.app MANAGE_EXTERNAL_STORAGE ignore",
            PermissionHelper.revokeCommand("com.example.app", "android.permission.MANAGE_EXTERNAL_STORAGE")
        )
        assertEquals(
            "appops set com.example.app MANAGE_EXTERNAL_STORAGE allow",
            PermissionHelper.grantCommand("com.example.app", "android.permission.MANAGE_EXTERNAL_STORAGE")
        )
    }

    @Test
    fun appCanBeDisabledAndEnabledBack() {
        assertEquals(
            "pm disable-user --user 0 com.example.app",
            PermissionHelper.disableAppCommand("com.example.app")
        )
        assertEquals(
            "pm enable --user 0 com.example.app",
            PermissionHelper.enableAppCommand("com.example.app")
        )
        assertEquals("appops get com.example.app", PermissionHelper.appOpsListCommand("com.example.app"))
    }
}
