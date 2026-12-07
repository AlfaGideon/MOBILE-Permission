package com.mobilepermission.app

import com.mobilepermission.app.data.InstalledApp
import com.mobilepermission.app.data.RiskLevel
import com.mobilepermission.app.data.describePermission
import com.mobilepermission.app.data.riskForApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionLogicTest {

    private fun app(
        permissions: List<String>,
        query: Boolean = permissions.contains("android.permission.QUERY_ALL_PACKAGES")
    ) = InstalledApp(
        packageName = "com.example.app",
        appName = "Example",
        icon = null,
        versionName = "1.0",
        permissions = permissions,
        hasQueryAllPackages = query,
        isSystemApp = false,
        isEnabled = true
    )

    @Test
    fun queryAllPackagesIsDetectedAsDangerous() {
        val detail = describePermission("android.permission.QUERY_ALL_PACKAGES")
        assertTrue(detail.isDangerous)
        assertTrue(detail.isQueryAllPackages)
        assertEquals("QUERY_ALL_PACKAGES", detail.shortName)
    }

    @Test
    fun unknownPermissionIsNotDangerous() {
        val detail = describePermission("android.permission.CUSTOM_THING")
        assertFalse(detail.isDangerous)
        assertFalse(detail.isQueryAllPackages)
    }

    @Test
    fun appWithQueryAllPackagesHasDangerRisk() {
        val result = riskForApp(app(listOf("android.permission.QUERY_ALL_PACKAGES")))
        assertEquals(RiskLevel.DANGER, result)
    }

    @Test
    fun appWithSmsIsWarning() {
        val result = riskForApp(app(listOf("android.permission.READ_SMS")))
        assertEquals(RiskLevel.WARNING, result)
    }

    @Test
    fun plainAppIsSafe() {
        val result = riskForApp(app(listOf("android.permission.INTERNET")))
        assertEquals(RiskLevel.SAFE, result)
    }

    @Test
    fun permissionShortNameIsLastSegment() {
        assertEquals("CAMERA", describePermission("android.permission.CAMERA").shortName)
    }
}
