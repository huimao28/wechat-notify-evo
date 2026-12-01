package com.huimao.wechatnotifyevo

enum class WeChatCallSessionPhase { IDLE, RINGING, ONGOING, ENDING }

data class WeChatCallSessionState(
    val phase: WeChatCallSessionPhase = WeChatCallSessionPhase.IDLE,
    val callerName: String = "",
    val ongoingSinceMillis: Long? = null,
    val sourceSignature: String = "",
)

data class WeChatCallSessionTransition(
    val state: WeChatCallSessionState,
    val shouldPublish: Boolean,
    val shouldCancel: Boolean,
)

/** Android-free reducer for WeChat's id=41 ringing + id=40 lifecycle notifications. */
object WeChatCallSessionMachine {
    fun update(
        current: WeChatCallSessionState,
        hasRinging: Boolean,
        hasOngoing: Boolean,
        callerName: String,
        sourceSignature: String,
        ongoingPostTimeMillis: Long?,
        nowMillis: Long,
    ): WeChatCallSessionTransition {
        val nextPhase = when {
            // Once an ongoing card has been observed, a stale ringing card must not
            // downgrade the same call and restart its ringtone.
            current.phase == WeChatCallSessionPhase.ONGOING && hasOngoing ->
                WeChatCallSessionPhase.ONGOING
            hasRinging -> WeChatCallSessionPhase.RINGING
            hasOngoing -> WeChatCallSessionPhase.ONGOING
            current.phase == WeChatCallSessionPhase.IDLE -> WeChatCallSessionPhase.IDLE
            else -> WeChatCallSessionPhase.ENDING
        }
        val ongoingSince = when (nextPhase) {
            WeChatCallSessionPhase.ONGOING -> current.ongoingSinceMillis
                ?: ongoingPostTimeMillis?.takeIf { it > 0L }
                ?: nowMillis
            WeChatCallSessionPhase.RINGING,
            WeChatCallSessionPhase.IDLE -> null
            WeChatCallSessionPhase.ENDING -> current.ongoingSinceMillis
        }
        val effectiveName = callerName.ifBlank { current.callerName }
        val next = WeChatCallSessionState(nextPhase, effectiveName, ongoingSince, sourceSignature)
        val publish = nextPhase == WeChatCallSessionPhase.RINGING ||
            nextPhase == WeChatCallSessionPhase.ONGOING
        val changed = current.phase != next.phase ||
            current.callerName != next.callerName ||
            current.sourceSignature != next.sourceSignature ||
            current.ongoingSinceMillis != next.ongoingSinceMillis
        return WeChatCallSessionTransition(
            state = next,
            shouldPublish = publish && changed,
            shouldCancel = nextPhase == WeChatCallSessionPhase.IDLE,
        )
    }

    fun finishEnding(current: WeChatCallSessionState): WeChatCallSessionTransition =
        if (current.phase == WeChatCallSessionPhase.ENDING) {
            WeChatCallSessionTransition(WeChatCallSessionState(), false, true)
        } else {
            WeChatCallSessionTransition(current, false, false)
        }
}
