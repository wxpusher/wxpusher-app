package com.smjcco.wxpusher

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.smjcco.wxpusher.push.ws.ChannelGroup
import com.smjcco.wxpusher.push.ws.WxpNotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WxpNotificationManagerTest {
    @Test
    fun createsMissingNotificationGroup() {
        val groupId = "test-${UUID.randomUUID()}"
        val manager = WxpNotificationManager.getSysNotificationManager()
        try {
            assertFalse(WxpNotificationManager.hasNotificationChannelGroup(groupId))
            WxpNotificationManager.createNotificationChannelGroup(groupId, "Test notifications")
            assertTrue(manager.notificationChannelGroups.any { it.id == groupId })
            assertTrue(WxpNotificationManager.hasNotificationChannelGroup(groupId))
        } finally {
            manager.deleteNotificationChannelGroup(groupId)
        }
    }

    @Test
    fun initializesWebSocketChannelInItsNotificationGroup() {
        WxpNotificationManager.init()

        val manager = WxpNotificationManager.getSysNotificationManager()
        val groupId = ChannelGroup.WxPusherSystem.id
        assertTrue(manager.notificationChannelGroups.any { it.id == groupId })
        val channel = manager.getNotificationChannel(WxpNotificationManager.WxPusherWsMessageChannelId)
        assertNotNull(channel)
        assertEquals(groupId, channel?.group)
    }
}
