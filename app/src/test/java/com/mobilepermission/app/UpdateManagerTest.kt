package com.mobilepermission.app

import com.mobilepermission.app.updater.UpdateManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManagerTest {
    @Test
    fun testIsNewer() {
        assertTrue(UpdateManager.isNewer("1.0.1", "1.0.0"))
        assertTrue(UpdateManager.isNewer("2.0.0", "1.9.9"))
        assertFalse(UpdateManager.isNewer("1.0.0", "1.0.0"))
        assertFalse(UpdateManager.isNewer("1.0.0", "1.0.1"))
    }

    @Test
    fun testVersionParsing() {
        assertTrue(UpdateManager.isNewer("v1.2.3", "1.2.2"))
    }

    @Test
    fun testPatchComparison() {
        assertTrue(UpdateManager.isNewer("1.0.10", "1.0.9"))
        assertFalse(UpdateManager.isNewer("1.0.9", "1.0.10"))
    }

    @Test
    fun testEqualVersionsAreNotNewer() {
        assertFalse(UpdateManager.isNewer("1.0.0", "1.0.0"))
    }
}
