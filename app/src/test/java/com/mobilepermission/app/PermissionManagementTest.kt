package com.mobilepermission.app

import com.mobilepermission.app.data.AppPermission
import com.mobilepermission.app.data.InstalledApp
import com.mobilepermission.app.data.describePermission
import com.mobilepermission.app.utils.AppScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionManagementTest {

    private fun app(
        packageName: String = "com.example.app",
        granted: Set<String> = setOf("android.permission.CAMERA"),
        denied: Set<String> = setOf("android.permission.RECORD_AUDIO")
    ) = InstalledApp(
        packageName = packageName,
        appName = "Example",
        icon = null,
        versionName = "1.0",
        permissions = (granted + denied).toList(),
        hasQueryAllPackages = granted.contains("android.permission.QUERY_ALL_PACKAGES"),
        isSystemApp = false,
        isEnabled = true,
        grantedPermissions = granted,
        deniedPermissions = denied
    )

    @Test
    fun grantedStateIsTrackedPerPermission() {
        val a = app()
        assertTrue(a.isGranted("android.permission.CAMERA"))
        assertFalse(a.isGranted("android.permission.RECORD_AUDIO"))
    }

    @Test
    fun collectAllPermissionsProducesRowPerPermission() {
        val apps = listOf(app(), app(packageName = "com.other.app"))
        val rows = AppScanner.collectAllPermissions(apps)
        assertEquals(4, rows.size)
        assertEquals(2, rows.count { it.granted })
        assertEquals(2, rows.count { !it.granted })
    }

    @Test
    fun eachRowKeepsItsOwnAppAndState() {
        val rows = AppScanner.collectAllPermissions(listOf(app()))
        val camera = rows.first { it.permission == "android.permission.CAMERA" }
        val audio = rows.first { it.permission == "android.permission.RECORD_AUDIO" }
        assertTrue(camera.granted)
        assertFalse(audio.granted)
        assertEquals("com.example.app", camera.packageName)
    }

    @Test
    fun queryAllPackagesRowIsMarkedDangerous() {
        val rows = AppScanner.collectAllPermissions(
            listOf(app(granted = setOf("android.permission.QUERY_ALL_PACKAGES")))
        )
        val detail = describePermission(rows.first().permission)
        assertTrue(detail.isDangerous)
        assertTrue(detail.isQueryAllPackages)
    }

    @Test
    fun rowModelCarriesGrantState() {
        val row = AppPermission(
            packageName = "com.example.app",
            appName = "Example",
            permission = "android.permission.CAMERA",
            granted = true,
            isSystemApp = false
        )
        assertTrue(row.granted)
    }
}
