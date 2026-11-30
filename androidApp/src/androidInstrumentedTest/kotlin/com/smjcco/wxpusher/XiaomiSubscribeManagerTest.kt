package com.smjcco.wxpusher

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.smjcco.wxpusher.push.VendorSubscribeState
import com.smjcco.wxpusher.push.xiaomi.XiaomiSubscribeManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class XiaomiSubscribeManagerTest {
    @Test
    fun unsupportedDevicesTargetLegacyNotificationSettingsAcrossCutoff() {
        assertEquals("135072", XiaomiSubscribeManager.activeNotificationCategoryId(VendorSubscribeState.UNSUPPORTED, false))
        assertEquals("135072", XiaomiSubscribeManager.activeNotificationCategoryId(VendorSubscribeState.UNSUPPORTED, true))
    }

    @Test
    fun deniedDevicesTargetTheCategoryUsedAtTheCurrentTime() {
        assertEquals("135072", XiaomiSubscribeManager.activeNotificationCategoryId(VendorSubscribeState.DENIED, false))
        assertEquals("158071", XiaomiSubscribeManager.activeNotificationCategoryId(VendorSubscribeState.DENIED, true))
    }

    @Test
    fun grantedAndDisabledDevicesTargetSubscriptionNotificationSettings() {
        for (cutoffReached in listOf(false, true)) {
            assertEquals("158071", XiaomiSubscribeManager.activeNotificationCategoryId(VendorSubscribeState.GRANTED, cutoffReached))
            assertEquals("158071", XiaomiSubscribeManager.activeNotificationCategoryId(VendorSubscribeState.DISABLED, cutoffReached))
        }
    }
}
