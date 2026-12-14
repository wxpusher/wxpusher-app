package com.smjcco.wxpusher

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.smjcco.wxpusher.config.ConfigManager
import com.smjcco.wxpusher.push.xiaomi.XiaomiSubscribeManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class XiaomiSubscribeManagerTest {
    @Test
    fun unsupportedDeviceUsesLegacySettingsBeforeCutoff() {
        assertLegacySettings("2099-01-01T00:00:00+08:00")
    }

    @Test
    fun unsupportedDeviceUsesLegacySettingsAfterCutoff() {
        assertLegacySettings("2000-01-01T00:00:00+08:00")
    }

    private fun assertLegacySettings(cutoff: String) {
        val supportCache = XiaomiSubscribeManager::class.java.getDeclaredField("supportCache")
            .apply { isAccessible = true }
        val currentConfig = ConfigManager::class.java.getDeclaredField("currentConfig")
            .apply { isAccessible = true }
        val originalSupport = supportCache.get(XiaomiSubscribeManager)
        val originalConfig = ConfigManager.getCurrentConfig()
        try {
            supportCache.set(XiaomiSubscribeManager, false)
            currentConfig.set(ConfigManager, originalConfig.copy(xiaomiLegacyCutoff = cutoff))

            val packageName = InstrumentationRegistry.getInstrumentation().targetContext.packageName
            assertEquals("mipush|$packageName|135072", XiaomiSubscribeManager.getActiveNotificationChannelId())
            assertEquals("订阅消息", XiaomiSubscribeManager.getActiveNotificationChannelName())
        } finally {
            currentConfig.set(ConfigManager, originalConfig)
            supportCache.set(XiaomiSubscribeManager, originalSupport)
        }
    }
}
