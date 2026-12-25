package com.huimao.wechatnotifyevo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceholderTitleResolutionTest {

    @Test
    fun detectsKnownWeChatPlaceholderTitles() {
        assertTrue(isPlaceholderUserTitle("WeChat用户"))
        assertTrue(isPlaceholderUserTitle("WeChat 用户"))
        assertTrue(isPlaceholderUserTitle("微信用户"))
        assertTrue(isPlaceholderUserTitle("WeChat User"))
        assertFalse(isPlaceholderUserTitle("克里鸣"))
        assertFalse(isPlaceholderUserTitle("AstroRail·星途"))
    }

    @Test
    fun recoversNicknameFromCarExtenderWhenSingleRealSender() {
        val resolved = resolveEffectiveWeChatTitle(
            rawTitle = "WeChat用户",
            rawText = "[7条]克里鸣: 到时候给你分",
            ticker = "克里鸣: 到时候给你分",
            carExtMessages = listOf("克里鸣: 那去一趟", "克里鸣: 到时候给你分"),
        )
        assertEquals("克里鸣", resolved)
    }

    @Test
    fun preservesTitleWhenCarExtenderHasMultipleDistinctSenders() {
        val resolved = resolveEffectiveWeChatTitle(
            rawTitle = "WeChat用户",
            rawText = "[2条]小红: 你好",
            ticker = "小红: 你好",
            carExtMessages = listOf("小明: 嗨", "小红: 你好"),
        )
        assertEquals("WeChat用户", resolved)
    }

    @Test
    fun fallsBackToBodyOrTickerWhenCarExtenderAbsent() {
        assertEquals(
            "克里鸣",
            resolveEffectiveWeChatTitle(
                rawTitle = "WeChat用户",
                rawText = "[9条]克里鸣: okok",
                ticker = "克里鸣: okok",
            ),
        )
        assertEquals(
            "克里鸣",
            resolveEffectiveWeChatTitle(
                rawTitle = "WeChat用户",
                rawText = "okok",
                ticker = "克里鸣: okok",
            ),
        )
    }

    @Test
    fun neverOverridesNonPlaceholderGroupOrFriendTitles() {
        assertEquals(
            "ORFC拉力赛竞赛群",
            resolveEffectiveWeChatTitle(
                rawTitle = "ORFC拉力赛竞赛群",
                rawText = "meowl: 该我了吗",
                ticker = "meowl: 该我了吗",
                carExtMessages = listOf("meowl: 该我了吗"),
            ),
        )
    }
}
