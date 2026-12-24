package com.naqistudio.app

import com.naqistudio.app.core.update.AppUpdater
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun detectsNewerBuildAndSemanticVersionsAccurately() {
        assertTrue(AppUpdater.isNewerRelease("v2.0.0-b12", "2.0.0", 11))
        assertFalse(AppUpdater.isNewerRelease("v2.0.0-b12", "2.0.0", 12))
        assertFalse(AppUpdater.isNewerRelease("v2.0.0-b10", "2.0.0", 12))

        assertTrue(AppUpdater.isNewerRelease("v2.1.0", "2.0.0", 99))
        assertTrue(AppUpdater.isNewerRelease("v2.0.1", "2.0.0", 0))
        assertFalse(AppUpdater.isNewerRelease("invalid-tag", "2.0.0", 0))
    }
}
