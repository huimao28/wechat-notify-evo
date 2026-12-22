package com.huimao.wechatnotifyevo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeChatCallPolicyTest {
    @Test fun ordinaryOngoingNotificationIsNotCall() {
        assertNull(decide(text = "微信正在运行"))
    }

    @Test fun incomingActionsProduceIncomingCall() {
        val result = decide(
            actions = listOf(
                CallActionCandidate(0, "拒绝", true),
                CallActionCandidate(1, "接听", true),
            )
        )
        assertEquals(WeChatCallPhase.INCOMING, result?.phase)
        assertEquals(1, result?.answerIndex)
        assertEquals(0, result?.declineIndex)
    }

    @Test fun hangUpActionProducesOngoingCall() {
        val result = decide(actions = listOf(CallActionCandidate(2, "挂断", true)))
        assertEquals(WeChatCallPhase.ONGOING, result?.phase)
        assertEquals(2, result?.hangUpIndex)
    }

    @Test fun iconOnlySemanticActionsProduceIncomingCall() {
        val result = decide(
            actions = listOf(
                CallActionCandidate(0, "", true, semanticAction = 11),
                CallActionCandidate(1, "", true, semanticAction = 10),
            )
        )
        assertEquals(WeChatCallPhase.INCOMING, result?.phase)
        assertEquals(1, result?.answerIndex)
        assertEquals(0, result?.declineIndex)
    }

    @Test fun ringingTextIsRecognizedAsIncoming() {
        assertEquals(
            WeChatCallPhase.INCOMING,
            decide(text = "小明邀请你语音通话")?.phase,
        )
        assertEquals(WeChatCallPhase.INCOMING, decide(text = "[语音通话]")?.phase)
        assertEquals(WeChatCallPhase.INCOMING, decide(text = "[视频通话]")?.phase)
    }

    @Test fun callTextGateCoversWeChatFallbackMessages() {
        assertEquals(true, WeChatCallPolicy.looksLikeCallText("[语音通话]"))
        assertEquals(true, WeChatCallPolicy.looksLikeCallText("邀请你视频通话"))
        assertEquals(false, WeChatCallPolicy.looksLikeCallText("普通聊天消息"))
    }

    @Test fun fallbackCallTextProducesIncomingDecisionWithoutPublicControls() {
        val result = decide(text = "huimao [语音通话]")
        assertEquals(WeChatCallPhase.INCOMING, result?.phase)
        assertEquals(null, result?.answerIndex)
        assertEquals(null, result?.declineIndex)
    }

    @Test fun callChannelWithoutControlsIsDetectedForSafeFallback() {
        assertEquals(
            WeChatCallPhase.INCOMING,
            decide(channel = "wechat_voip_call")?.phase,
        )
    }

    @Test fun disablingCallStyleNeverSkipsRegularMessages() {
        val regularCall = WeChatCallPolicy.isCallNotification("Alice 你好", categoryCall = false, notificationId = 100)
        assertEquals(false, regularCall)
        assertEquals(false, WeChatCallPolicy.shouldSkipMessageEvolution(regularCall, callStyleEnabled = false))
        assertEquals(false, WeChatCallPolicy.shouldMirrorCall(regularCall, callStyleEnabled = false))

        val incomingCall = WeChatCallPolicy.isCallNotification("Alice 邀请你语音通话", categoryCall = true, notificationId = 41)
        assertEquals(true, incomingCall)
        assertEquals(true, WeChatCallPolicy.shouldSkipMessageEvolution(incomingCall, callStyleEnabled = false))
        assertEquals(false, WeChatCallPolicy.shouldMirrorCall(incomingCall, callStyleEnabled = false))
        assertEquals(true, WeChatCallPolicy.shouldMirrorCall(incomingCall, callStyleEnabled = true))
    }

    @Test fun englishAndTraditionalChineseCallsAreRecognized() {
        assertEquals(WeChatCallPhase.INCOMING, decide(text = "Alice invites you to a voice call")?.phase)
        assertEquals(WeChatCallPhase.INCOMING, decide(text = "Bob invited you to a video call")?.phase)
        assertEquals(WeChatCallPhase.INCOMING, decide(text = "小明邀請你視訊通話")?.phase)
        assertEquals(WeChatCallPhase.ONGOING, decide(text = "Voice call in progress")?.phase)
        assertEquals(WeChatCallPhase.ONGOING, decide(text = "正在通話")?.phase)
        assertEquals(true, WeChatCallPolicy.looksLikeOngoingCallText("In a call"))
        assertEquals(true, WeChatCallPolicy.looksLikeOngoingCallText("通話中"))
        assertEquals(false, WeChatCallPolicy.looksLikeOngoingCallText("See you tomorrow"))
    }

    @Test fun callerNameExtractionHandlesMultilingualCallStrings() {
        assertEquals("huimao", WeChatCallPolicy.extractCallerName("WeChat", "huimao邀请你语音通话"))
        assertEquals("小明", WeChatCallPolicy.extractCallerName("微信", "小明邀請你視訊通話"))
        assertEquals("Alice", WeChatCallPolicy.extractCallerName("WeChat", "Alice invites you to a voice call"))
        assertEquals("Bob", WeChatCallPolicy.extractCallerName("Bob", "In a call"))
        assertEquals("微信联系人", WeChatCallPolicy.extractCallerName("WeChat", "Voice call in progress"))
    }

    private fun decide(
        text: String = "",
        channel: String = "message",
        actions: List<CallActionCandidate> = emptyList(),
    ) = WeChatCallPolicy.decide(
        categoryCall = false,
        callStyleTemplate = false,
        hasAnswerExtra = false,
        hasDeclineExtra = false,
        hasHangUpExtra = false,
        hasCallPerson = false,
        channelId = channel,
        titleAndText = text,
        actions = actions,
    )
}
