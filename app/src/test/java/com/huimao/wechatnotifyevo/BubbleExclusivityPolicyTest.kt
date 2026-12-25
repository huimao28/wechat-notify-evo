package com.huimao.wechatnotifyevo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleExclusivityPolicyTest {

    @Test
    fun otherActiveBubbleIdsFiltersKeepNonBubbleIgnoredAndDuplicates() {
        val active = listOf(
            ActiveOwnNotification(id = 1, isBubble = true),
            ActiveOwnNotification(id = 2, isBubble = true),
            ActiveOwnNotification(id = 2, isBubble = true),
            ActiveOwnNotification(id = 3, isBubble = false),
            ActiveOwnNotification(id = 900010, isBubble = true),
            ActiveOwnNotification(id = 4, isBubble = true),
        )
        val ignored = setOf(900010, 999)
        assertEquals(
            listOf(2, 4),
            BubbleExclusivityPolicy.otherActiveBubbleIds(active, keepNid = 1, ignoredIds = ignored),
        )
    }

    @Test
    fun unopenedBubblePostDoesNotTriggerDemotion() {
        val tracker = BubbleExclusivityTracker()
        assertFalse(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = false, nowMillis = 100L))
    }

    @Test
    fun firstOpenTriggersDemotionAndSecondOpenDemotesPrevious() {
        val tracker = BubbleExclusivityTracker()
        assertFalse(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = false, nowMillis = 100L))
        assertTrue(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 200L))
        // Repeated opened post for the same already-opened bubble does not re-trigger.
        assertFalse(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 300L))
        // Opening another bubble triggers demotion.
        assertTrue(tracker.onOwnNotificationPosted(nid = 2, isBubble = true, isOpened = true, nowMillis = 400L))
    }

    @Test
    fun selfUpdateResuppressWithinGraceWindowDoesNotTriggerDemotion() {
        val tracker = BubbleExclusivityTracker(selfUpdateGraceMs = 1_500L)
        assertTrue(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 1_000L))

        // Incoming message repost for the already-opened bubble.
        tracker.noteConversationPosted(nid = 1, nowMillis = 5_000L)
        assertFalse(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = false, nowMillis = 5_050L))
        assertFalse(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 5_200L))
    }

    @Test
    fun reopenBeyondGraceWindowTriggersDemotion() {
        val tracker = BubbleExclusivityTracker(selfUpdateGraceMs = 1_500L)
        assertTrue(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 1_000L))

        tracker.noteConversationPosted(nid = 1, nowMillis = 5_000L)
        assertFalse(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = false, nowMillis = 5_050L))
        assertTrue(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 6_600L))
    }

    @Test
    fun demotionDoesNotLoopAndClearsLastOpened() {
        val tracker = BubbleExclusivityTracker()
        assertTrue(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 100L))
        assertFalse(tracker.onOwnNotificationPosted(nid = 1, isBubble = false, isOpened = false, nowMillis = 200L))
        // After demotion, opening nid 1 again is treated as a fresh open.
        assertTrue(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 300L))

        tracker.onBubbleDemoted(nid = 1)
        assertTrue(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 400L))
    }

    @Test
    fun removalClearsStateAndLastOpened() {
        val tracker = BubbleExclusivityTracker()
        assertTrue(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 100L))
        tracker.noteConversationPosted(nid = 1, nowMillis = 150L)
        tracker.onNotificationRemoved(nid = 1)
        assertTrue(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 200L))
    }

    @Test
    fun onBubbleLaunchedAndSeedFromActiveRestoreState() {
        val tracker = BubbleExclusivityTracker()
        tracker.onBubbleLaunched(nid = 10)
        // Same bubble's subsequent opened event from SystemUI does not re-trigger.
        assertFalse(tracker.onOwnNotificationPosted(nid = 10, isBubble = true, isOpened = true, nowMillis = 500L))

        tracker.seedFromActive(
            listOf(
                ActiveOwnBubbleSnapshot(id = 1, isBubble = true, isOpened = false),
                ActiveOwnBubbleSnapshot(id = 2, isBubble = true, isOpened = true),
                ActiveOwnBubbleSnapshot(id = 3, isBubble = false, isOpened = true),
            ),
        )
        // Already-opened seeded bubble does not trigger on duplicate post.
        assertFalse(tracker.onOwnNotificationPosted(nid = 2, isBubble = true, isOpened = true, nowMillis = 1_000L))
        // Seeded bubble receives self-update within grace window: does not trigger.
        tracker.noteConversationPosted(nid = 2, nowMillis = 1_200L)
        assertFalse(tracker.onOwnNotificationPosted(nid = 2, isBubble = true, isOpened = false, nowMillis = 1_250L))
        assertFalse(tracker.onOwnNotificationPosted(nid = 2, isBubble = true, isOpened = true, nowMillis = 1_300L))
        // Opening collapsed seeded bubble triggers demotion.
        assertTrue(tracker.onOwnNotificationPosted(nid = 1, isBubble = true, isOpened = true, nowMillis = 1_400L))
    }
}
