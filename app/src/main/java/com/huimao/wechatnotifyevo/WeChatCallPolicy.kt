package com.huimao.wechatnotifyevo

enum class WeChatCallPhase { INCOMING, ONGOING }

data class CallActionCandidate(
    val index: Int,
    val label: String,
    val hasIntent: Boolean,
    val semanticAction: Int = 0,
)

data class WeChatCallDecision(
    val phase: WeChatCallPhase,
    val answerIndex: Int? = null,
    val declineIndex: Int? = null,
    val hangUpIndex: Int? = null,
)

/** Android-free policy so call recognition can be regression-tested locally. */
object WeChatCallPolicy {
    private val answerWords = listOf("接听", "接受", "同意", "接聽", "answer", "accept")
    private val declineWords = listOf("拒绝", "拒接", "拒絕", "decline", "reject")
    private val hangUpWords = listOf("挂断", "结束", "掛斷", "結束", "hang up", "hangup", "end call")
    private val ringingWords = listOf(
        "邀请你语音通话", "邀请你视频通话", "邀请您语音通话", "邀请您视频通话",
        "语音来电", "视频来电", "来电", "[语音通话]", "[视频通话]",
        "邀請你語音通話", "邀請你視訊通話", "邀請您語音通話", "邀請您視訊通話",
        "語音來電", "視訊來電", "來電", "[語音通話]", "[視訊通話]",
        "invites you to a voice call", "invites you to a video call",
        "invited you to a voice call", "invited you to a video call",
        "incoming voice call", "incoming video call", "[voice call]", "[video call]",
    )
    private val activeWords = listOf(
        "通话中", "正在通话", "语音通话中", "视频通话中",
        "通話中", "正在通話", "語音通話中", "視訊通話中",
        "in a call", "voice call in progress", "video call in progress",
        "ongoing voice call", "ongoing video call",
    )
    private val callerSuffixes = listOf(
        "邀请你语音通话", "邀请你视频通话", "邀请您语音通话", "邀请您视频通话",
        "邀請你語音通話", "邀請你視訊通話", "邀請您語音通話", "邀請您視訊通話",
        "invites you to a voice call", "invites you to a video call",
        "invited you to a voice call", "invited you to a video call",
        "语音来电", "视频来电", "正在呼叫", "通话中",
        "語音來電", "視訊來電", "通話中",
    )

    fun looksLikeCallText(value: String): Boolean =
        ringingWords.any { value.contains(it, ignoreCase = true) } ||
            looksLikeOngoingCallText(value)

    fun looksLikeOngoingCallText(value: String): Boolean =
        activeWords.any { value.contains(it, ignoreCase = true) }

    fun isCallNotification(
        titleAndText: String,
        categoryCall: Boolean,
        notificationId: Int,
    ): Boolean = looksLikeCallText(titleAndText) || categoryCall || notificationId == 40 || notificationId == 41

    /**
     * Decides how the listener should route a WeChat notification with respect to CallStyle.
     * Non-call messages must continue through normal evolution even when CallStyle is disabled.
     */
    fun shouldSkipMessageEvolution(
        isCallNotification: Boolean,
        @Suppress("UNUSED_PARAMETER") callStyleEnabled: Boolean,
    ): Boolean = isCallNotification

    fun shouldMirrorCall(
        isCallNotification: Boolean,
        callStyleEnabled: Boolean,
    ): Boolean = isCallNotification && callStyleEnabled

    fun extractCallerName(title: String, text: String): String {
        val body = text.trim()
        callerSuffixes.firstOrNull { body.endsWith(it, ignoreCase = true) }?.let { suffix ->
            body.dropLast(suffix.length).trim().trimEnd('：', ':', '-', '—').trim()
                .takeIf { it.isNotBlank() }?.let { return it }
        }
        return title.trim()
            .takeUnless { it.isBlank() || it.equals("WeChat", true) || it == "微信" }
            ?: body.substringBefore("邀请你").substringBefore("邀请您")
                .substringBefore("邀請你").substringBefore("邀請您")
                .trim()
                .takeIf { it.isNotBlank() && it != body }
            ?: "微信联系人"
    }

    fun decide(
        categoryCall: Boolean,
        callStyleTemplate: Boolean,
        hasAnswerExtra: Boolean,
        hasDeclineExtra: Boolean,
        hasHangUpExtra: Boolean,
        hasCallPerson: Boolean,
        channelId: String,
        titleAndText: String,
        actions: List<CallActionCandidate>,
    ): WeChatCallDecision? {
        fun action(words: List<String>, semantic: Int) = actions.firstOrNull { candidate ->
            candidate.hasIntent && (
                candidate.semanticAction == semantic ||
                    words.any { candidate.label.contains(it, ignoreCase = true) }
                )
        }
        // Notification.Action semantic values are stable public API values:
        // ANSWER_CALL=10, DECLINE_CALL=11, HANGUP_CALL=12.
        val answer = action(answerWords, 10)
        val decline = action(declineWords, 11)
        val hangUp = action(hangUpWords, 12)
        val lowerChannel = channelId.lowercase()
        val active = hasHangUpExtra || hangUp != null || activeWords.any { titleAndText.contains(it, true) }
        val incoming = hasAnswerExtra || hasDeclineExtra || answer != null || decline != null ||
            ringingWords.any { titleAndText.contains(it, true) }
        val structural = categoryCall || callStyleTemplate || hasCallPerson ||
            lowerChannel.contains("voip") || lowerChannel.contains("call") || lowerChannel.contains("ring")
        if (!structural && !incoming && !active) return null
        return if (active && !incoming) {
            WeChatCallDecision(WeChatCallPhase.ONGOING, hangUpIndex = hangUp?.index)
        } else {
            WeChatCallDecision(
                WeChatCallPhase.INCOMING,
                answerIndex = answer?.index,
                declineIndex = decline?.index,
                hangUpIndex = hangUp?.index,
            )
        }
    }
}
