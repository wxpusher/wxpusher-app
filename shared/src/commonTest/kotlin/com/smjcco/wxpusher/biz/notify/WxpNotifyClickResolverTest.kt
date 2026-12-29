package com.smjcco.wxpusher.biz.notify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WxpNotifyClickResolverTest {
    private val detail = "https://wxpusher.zjiecode.com/message/detail"

    @Test
    fun externalSourceKeepsMessageDetailAsFallback() {
        val source = "qrelay://chat?u=12345"
        val target = WxpNotifyClickResolver.resolve(detail, source, openSourceUrl = true)
        assertEquals(WxpNotifyClickTarget(source, detail), target)
    }

    @Test
    fun disabledOrInvalidSourceOpensMessageDetailDirectly() {
        val expected = WxpNotifyClickTarget(detail, null)
        assertEquals(expected, WxpNotifyClickResolver.resolve(detail, "qrelay://chat", openSourceUrl = false))
        assertEquals(expected, WxpNotifyClickResolver.resolve(detail, "javascript:alert(1)", openSourceUrl = true))
        assertNull(WxpNotifyClickResolver.resolve(" ", "qrelay://chat", openSourceUrl = true))
    }
}
