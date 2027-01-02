package com.huimao.wechatnotifyevo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuReplyPolicyTest {

    private fun node(
        index: Int,
        className: String = "android.widget.TextView",
        text: String? = null,
        desc: String? = null,
        editable: Boolean = false,
        clickable: Boolean = false,
        visible: Boolean = true,
        left: Int = 0,
        top: Int = 0,
        right: Int = 100,
        bottom: Int = 60,
    ) = ShizukuReplyPolicy.NodeSnapshot(
        index = index,
        className = className,
        text = text,
        contentDescription = desc,
        editable = editable,
        clickable = clickable,
        visibleToUser = visible,
        left = left,
        top = top,
        right = right,
        bottom = bottom,
    )

    @Test fun `titlesMatch handles group member counts and rejects loose substrings`() {
        assertTrue(ShizukuReplyPolicy.titlesMatch("张三", "张三"))
        assertTrue(ShizukuReplyPolicy.titlesMatch("家庭群(6)", "家庭群"))
        assertTrue(ShizukuReplyPolicy.titlesMatch("家庭群 (12)", "家庭群"))
        assertTrue(ShizukuReplyPolicy.titlesMatch("家庭群（25）", "家庭群"))
        assertFalse(ShizukuReplyPolicy.titlesMatch("张三丰", "张三"))
        assertFalse(ShizukuReplyPolicy.titlesMatch("张", "张三"))
        assertFalse(ShizukuReplyPolicy.titlesMatch("", "张三"))
    }

    @Test fun `hasMatchingChatTitle ignores chat bubbles outside top bar`() {
        val bubbleOnly = listOf(
            node(0, text = "李四", left = 40, top = 500, right = 200, bottom = 560),
        )
        assertFalse(ShizukuReplyPolicy.hasMatchingChatTitle(bubbleOnly, "李四"))

        val withTopBar = bubbleOnly + node(1, text = "李四", left = 120, top = 80, right = 320, bottom = 140)
        assertTrue(ShizukuReplyPolicy.hasMatchingChatTitle(withTopBar, "李四"))
    }

    @Test fun `findMessageInputIndex and findKeyboardSwitchIndex locate bottom controls`() {
        val voiceModeNodes = listOf(
            node(0, text = "群聊(8)", top = 70, bottom = 130),
            node(1, className = "android.widget.ImageButton", desc = "切换到键盘", clickable = true, top = 1140, bottom = 1240),
        )
        assertNull(ShizukuReplyPolicy.findMessageInputIndex(voiceModeNodes))
        assertEquals(1, ShizukuReplyPolicy.findKeyboardSwitchIndex(voiceModeNodes))

        val textModeNodes = listOf(
            node(0, className = "android.widget.EditText", editable = true, top = 100, bottom = 160), // search bar at top
            node(1, className = "android.widget.EditText", editable = true, top = 1140, bottom = 1240), // bottom chat input
        )
        assertEquals(1, ShizukuReplyPolicy.findMessageInputIndex(textModeNodes))
    }

    @Test fun `findSendButtonIndex requires bottom right region aligned with input box`() {
        val input = node(0, className = "android.widget.EditText", editable = true, left = 100, top = 1140, right = 540, bottom = 1240)
        val nodes = listOf(
            input,
            // Sent bubble saying "发送" on right side above input -> must be ignored when aligned with input
            node(1, text = "发送", left = 560, top = 800, right = 680, bottom = 860, clickable = true),
            // Real green Send button on bottom right next to input
            node(2, className = "android.widget.Button", text = "发送", left = 560, top = 1145, right = 700, bottom = 1235, clickable = true),
        )
        assertEquals(2, ShizukuReplyPolicy.findSendButtonIndex(nodes, inputNode = input))
        assertNull(ShizukuReplyPolicy.findSendButtonIndex(listOf(input, nodes[1]), inputNode = input))
    }

    @Test fun `isReplyCommitted requires cleared input and absence of Send button`() {
        val filledInput = node(0, className = "android.widget.EditText", text = "你好", editable = true, left = 100, top = 1140, right = 540, bottom = 1240)
        val sendBtn = node(1, className = "android.widget.Button", text = "发送", left = 560, top = 1145, right = 700, bottom = 1235, clickable = true)
        assertFalse(ShizukuReplyPolicy.isReplyCommitted(listOf(filledInput, sendBtn), "你好"))
        assertFalse(ShizukuReplyPolicy.isReplyCommitted(listOf(filledInput), "你好"))

        val clearedInput = filledInput.copy(text = "")
        assertFalse(ShizukuReplyPolicy.isReplyCommitted(listOf(clearedInput, sendBtn), "你好"))
        assertTrue(ShizukuReplyPolicy.isReplyCommitted(listOf(clearedInput), "你好"))
    }

    @Test fun `wire result encoding and parsing round-trips cleanly`() {
        val ok = ShizukuReplyPolicy.parseResult(ShizukuReplyPolicy.encodeOk("sent_on_display=7"))
        assertTrue(ok.ok)
        assertEquals("OK", ok.code)
        assertEquals("sent_on_display=7", ok.detail)

        val err = ShizukuReplyPolicy.parseResult(ShizukuReplyPolicy.encodeError("TITLE_MISMATCH", "标题不匹配"))
        assertFalse(err.ok)
        assertEquals("TITLE_MISMATCH", err.code)
        assertEquals("标题不匹配", err.detail)

        val empty = ShizukuReplyPolicy.parseResult(null)
        assertFalse(empty.ok)
        assertEquals("EMPTY_RESPONSE", empty.code)
    }

    @Test fun `virtualDisplayFlagCandidates prioritizes full trusted flags then falls back`() {
        val api34 = ShizukuReplyPolicy.virtualDisplayFlagCandidates(34)
        assertTrue(api34.size >= 2)
        assertTrue((api34.first() and ShizukuReplyPolicy.VIRTUAL_DISPLAY_FLAG_TRUSTED) != 0)
        assertTrue((api34.first() and ShizukuReplyPolicy.VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL) != 0)
        assertTrue((api34.first() and ShizukuReplyPolicy.VIRTUAL_DISPLAY_FLAG_OWN_FOCUS) != 0)
    }

    @Test fun `shouldAttachShizukuReply respects priority and prerequisites`() {
        assertTrue(
            ShizukuReplyPolicy.shouldAttachShizukuReply(
                replyEnabled = true,
                shizukuReplyEnabled = true,
                hasRealReply = false,
                learnedMainUser = "wxid_abc",
                shizukuReady = true,
            )
        )
        // Real WeChat reply always takes precedence
        assertFalse(
            ShizukuReplyPolicy.shouldAttachShizukuReply(
                replyEnabled = true,
                shizukuReplyEnabled = true,
                hasRealReply = true,
                learnedMainUser = "wxid_abc",
                shizukuReady = true,
            )
        )
        // Unlearned conversation must not expose Shizuku reply
        assertFalse(
            ShizukuReplyPolicy.shouldAttachShizukuReply(
                replyEnabled = true,
                shizukuReplyEnabled = true,
                hasRealReply = false,
                learnedMainUser = null,
                shizukuReady = true,
            )
        )
        // Disabled or Shizuku not ready -> off
        assertFalse(
            ShizukuReplyPolicy.shouldAttachShizukuReply(
                replyEnabled = true,
                shizukuReplyEnabled = false,
                hasRealReply = false,
                learnedMainUser = "wxid_abc",
                shizukuReady = true,
            )
        )
        assertFalse(
            ShizukuReplyPolicy.shouldAttachShizukuReply(
                replyEnabled = true,
                shizukuReplyEnabled = true,
                hasRealReply = false,
                learnedMainUser = "wxid_abc",
                shizukuReady = false,
            )
        )
    }

    @Test fun `titlesMatch strips bidi marks and supports long ellipsized titles`() {
        assertTrue(ShizukuReplyPolicy.titlesMatch("\u200Ehuimao\u200F", "huimao"))
        assertTrue(ShizukuReplyPolicy.titlesMatch("研发测试讨论核心群…", "研发测试讨论核心群聊总群"))
        assertFalse(ShizukuReplyPolicy.titlesMatch("研发群…", "研发群聊总群"))
    }

    @Test fun `hasMatchingChatTitle falls back to bounds only when entire frame reports visible false`() {
        val allInvisible = listOf(
            node(0, text = "huimao", visible = false, left = 300, top = 120, right = 600, bottom = 190),
        )
        assertTrue(ShizukuReplyPolicy.hasMatchingChatTitle(allInvisible, "huimao", displayHeight = 2780, displayWidth = 1264))

        val mixedVisibility = listOf(
            node(0, text = "huimao", visible = false, left = 300, top = 120, right = 600, bottom = 190),
            node(1, text = "微信", visible = true, left = 50, top = 120, right = 200, bottom = 190),
        )
        assertFalse(ShizukuReplyPolicy.hasMatchingChatTitle(mixedVisibility, "huimao", displayHeight = 2780, displayWidth = 1264))
    }

    @Test fun `high-res IME open keeps input and send button detectable`() {
        val w = 1264
        val h = 2780
        // IME pushes EditText up to ~43% height (top = 1200)
        val input = node(0, className = "android.widget.EditText", editable = true, left = 160, top = 1200, right = 940, bottom = 1320)
        val send = node(1, className = "android.widget.Button", text = "发送", clickable = true, left = 980, top = 1210, right = 1220, bottom = 1310)
        assertEquals(0, ShizukuReplyPolicy.findMessageInputIndex(listOf(input, send), displayHeight = h, displayWidth = w))
        assertEquals(1, ShizukuReplyPolicy.findSendButtonIndex(listOf(input, send), displayWidth = w, displayHeight = h, inputNode = input))
    }

    @Test fun `titlesMatch unwraps WeChat TalkBack header and multiline subtitles`() {
        assertTrue(ShizukuReplyPolicy.titlesMatch("当前所在页面,与huimao的聊天", "huimao"))
        assertTrue(ShizukuReplyPolicy.titlesMatch("与家庭群(8)的聊天", "家庭群"))
        assertTrue(ShizukuReplyPolicy.titlesMatch("huimao\n对方正在输入...", "huimao"))
        assertFalse(ShizukuReplyPolicy.titlesMatch("当前所在页面,与huimao2的聊天", "huimao"))

        val nodes = listOf(node(0, desc = "与huimao2的聊天", top = 100, bottom = 160))
        assertFalse(ShizukuReplyPolicy.hasMatchingTitleAnywhere(nodes, "huimao"))
        assertTrue(ShizukuReplyPolicy.hasSubstringMatchAnywhere(nodes, "huimao"))
    }
}

