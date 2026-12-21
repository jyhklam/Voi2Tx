package com.jyhklam.voi2tx.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackgroundSettingsTest {
    @Test
    fun honorAndHuaweiPhonesGetTheirAppLaunchPage() {
        assertTrue(BackgroundSettings.hasAppLaunch("HONOR"))
        assertTrue(BackgroundSettings.hasAppLaunch("huawei"))
        assertFalse(BackgroundSettings.hasAppLaunch("samsung"))
        assertEquals("com.hihonor.systemmanager", BackgroundSettings.appLaunchPages("HONOR").first().packageName)
    }
}
