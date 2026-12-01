package com.huimao.wechatnotifyevo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeChatCallSessionMachineTest {
    @Test fun incomingStartsRingingOnce() {
        val first = update(WeChatCallSessionState(), ringing = true, ongoing = false, signature = "r")
        assertEquals(WeChatCallSessionPhase.RINGING, first.state.phase)
        assertTrue(first.shouldPublish)
        val duplicate = update(first.state, ringing = true, ongoing = false, signature = "r")
        assertFalse(duplicate.shouldPublish)
    }

    @Test fun ongoingWinsAfterAnswerAndKeepsStartTime() {
        val ringing = update(WeChatCallSessionState(), true, false, "r").state
        val ongoing = update(ringing, false, true, "o", postTime = 200L, now = 300L)
        assertEquals(WeChatCallSessionPhase.ONGOING, ongoing.state.phase)
        assertEquals(200L, ongoing.state.ongoingSinceMillis)
        val refresh = update(ongoing.state, true, true, "r|o", postTime = 900L, now = 1000L)
        assertEquals(WeChatCallSessionPhase.ONGOING, refresh.state.phase)
        assertEquals(200L, refresh.state.ongoingSinceMillis)
    }

    @Test fun missingNotificationsEnterEndingBeforeCancellation() {
        val active = WeChatCallSessionState(WeChatCallSessionPhase.ONGOING, "Alice", 100L, "o")
        val missing = update(active, false, false, "")
        assertEquals(WeChatCallSessionPhase.ENDING, missing.state.phase)
        assertFalse(missing.shouldCancel)
        val finished = WeChatCallSessionMachine.finishEnding(missing.state)
        assertEquals(WeChatCallSessionPhase.IDLE, finished.state.phase)
        assertTrue(finished.shouldCancel)
    }

    private fun update(
        state: WeChatCallSessionState,
        ringing: Boolean,
        ongoing: Boolean,
        signature: String,
        postTime: Long? = null,
        now: Long = 100L,
    ) = WeChatCallSessionMachine.update(
        current = state,
        hasRinging = ringing,
        hasOngoing = ongoing,
        callerName = "Alice",
        sourceSignature = signature,
        ongoingPostTimeMillis = postTime,
        nowMillis = now,
    )
}
