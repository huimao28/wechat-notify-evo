package com.huimao.wechatnotifyevo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleExclusivityPolicyTest {

    @Test
    fun otherBubbleIdsToCloseSupportsAllBubblesAndOnlyOpenedModes() {
        val active = listOf(
            ActiveOwnNotification(id = 1, isBubble = true, isOpened = true),
            ActiveOwnNotification(id = 2, isBubble = true, isOpened = true),
            ActiveOwnNotification(id = 2, isBubble = true, isOpened = true),
            ActiveOwnNotification(id = 3, isBubble = false, isOpened = false),
            ActiveOwnNotification(id = 4, isBubble = true, isOpened = false),
            ActiveOwnNotification(id = 5, isBubble = true, isOpened = false),
            ActiveOwnNotification(id = 900010, isBubble = true, isOpened = true),
        )
        val ignored = setOf(900010, 999)

        // Opening from shade: close all other active bubbles (never non-bubble shade notifications).
        assertEquals(
            listOf(2, 4, 5),
            BubbleExclusivityPolicy.otherBubbleIdsToClose(
                active = active,
                keepNid = 1,
                ignoredIds = ignored,
                onlyOpened = false,
            ),
        )

        // Opening from stack: close only already-opened bubbles (including previously opened id=4),
        // preserving unread unopened bubble id=5.
        assertEquals(
            listOf(2, 4),
            BubbleExclusivityPolicy.otherBubbleIdsToClose(
                active = active,
                keepNid = 1,
                ignoredIds = ignored,
                onlyOpened = true,
                previouslyOpenedIds = setOf(4),
            ),
        )
    }

    @Test
    fun unopenedBubblePostDoesNotTriggerClose() {
        val tracker = BubbleExclusivityTracker()
        assertEquals(
            BubbleOpenTrigger.NONE,
            tracker.onOwnNotificationPosted(
                nid = 1,
                isBubble = true,
                isSuppressed = false,
                isAutoExpand = false,
                nowMillis = 100L,
            ),
        )
        assertTrue(tracker.openedIdsSnapshot().isEmpty())
    }

    @Test
    fun shadeOpenReturnsFromShadeAndStackOpenReturnsFromStack() {
        val tracker = BubbleExclusivityTracker()
        assertEquals(
            BubbleOpenTrigger.FROM_SHADE,
            tracker.onOwnNotificationPosted(
                nid = 1,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = true,
                nowMillis = 100L,
            ),
        )
        // Follow-up suppressed update for the same open bubble does not re-trigger.
        assertEquals(
            BubbleOpenTrigger.NONE,
            tracker.onOwnNotificationPosted(
                nid = 1,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = false,
                nowMillis = 150L,
            ),
        )
        // Opening another bubble from the notification shade triggers FROM_SHADE.
        assertEquals(
            BubbleOpenTrigger.FROM_SHADE,
            tracker.onOwnNotificationPosted(
                nid = 2,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = true,
                nowMillis = 200L,
            ),
        )
        // Switching to a collapsed bubble from the stack triggers FROM_STACK.
        assertEquals(
            BubbleOpenTrigger.FROM_STACK,
            tracker.onOwnNotificationPosted(
                nid = 3,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = false,
                nowMillis = 300L,
            ),
        )
    }

    @Test
    fun previouslyOpenedBubbleRemainsTrackedAfterIncomingMessage() {
        val tracker = BubbleExclusivityTracker()
        assertEquals(
            BubbleOpenTrigger.FROM_SHADE,
            tracker.onOwnNotificationPosted(
                nid = 1,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = true,
                nowMillis = 100L,
            ),
        )
        // A new message arrives while nid=1 is collapsed, clearing suppression temporarily.
        assertEquals(
            BubbleOpenTrigger.NONE,
            tracker.onOwnNotificationPosted(
                nid = 1,
                isBubble = true,
                isSuppressed = false,
                isAutoExpand = false,
                nowMillis = 200L,
            ),
        )
        // nid=1 is still remembered as an already-opened bubble until removed.
        assertTrue(1 in tracker.openedIdsSnapshot())
    }

    @Test
    fun selfUpdateResuppressWithinGraceWindowDoesNotTriggerClose() {
        val tracker = BubbleExclusivityTracker(selfUpdateGraceMs = 1_500L)
        assertEquals(
            BubbleOpenTrigger.FROM_STACK,
            tracker.onOwnNotificationPosted(
                nid = 1,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = false,
                nowMillis = 1_000L,
            ),
        )
        tracker.noteConversationPosted(nid = 1, nowMillis = 5_000L)
        assertEquals(
            BubbleOpenTrigger.NONE,
            tracker.onOwnNotificationPosted(
                nid = 1,
                isBubble = true,
                isSuppressed = false,
                isAutoExpand = false,
                nowMillis = 5_050L,
            ),
        )
        assertEquals(
            BubbleOpenTrigger.NONE,
            tracker.onOwnNotificationPosted(
                nid = 1,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = false,
                nowMillis = 5_200L,
            ),
        )
    }

    @Test
    fun removalAndUnbubbleClearTrackedState() {
        val tracker = BubbleExclusivityTracker()
        assertEquals(
            BubbleOpenTrigger.FROM_SHADE,
            tracker.onOwnNotificationPosted(
                nid = 1,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = true,
                nowMillis = 100L,
            ),
        )
        tracker.onNotificationRemoved(nid = 1)
        assertTrue(tracker.openedIdsSnapshot().isEmpty())

        assertEquals(
            BubbleOpenTrigger.FROM_STACK,
            tracker.onOwnNotificationPosted(
                nid = 2,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = false,
                nowMillis = 200L,
            ),
        )
        assertEquals(
            BubbleOpenTrigger.NONE,
            tracker.onOwnNotificationPosted(
                nid = 2,
                isBubble = false,
                isSuppressed = false,
                isAutoExpand = false,
                nowMillis = 300L,
            ),
        )
        assertTrue(tracker.openedIdsSnapshot().isEmpty())
    }

    @Test
    fun onBubbleLaunchedAndSeedFromActiveRestoreOpenedIds() {
        val tracker = BubbleExclusivityTracker()
        tracker.onBubbleLaunched(nid = 10)
        assertTrue(10 in tracker.openedIdsSnapshot())
        assertEquals(
            BubbleOpenTrigger.NONE,
            tracker.onOwnNotificationPosted(
                nid = 10,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = false,
                nowMillis = 500L,
            ),
        )

        tracker.seedFromActive(
            listOf(
                ActiveOwnBubbleSnapshot(id = 1, isBubble = true, isOpened = false),
                ActiveOwnBubbleSnapshot(id = 2, isBubble = true, isOpened = true),
                ActiveOwnBubbleSnapshot(id = 3, isBubble = false, isOpened = true),
            ),
        )
        assertEquals(setOf(2), tracker.openedIdsSnapshot())
        assertEquals(
            BubbleOpenTrigger.NONE,
            tracker.onOwnNotificationPosted(
                nid = 2,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = false,
                nowMillis = 1_000L,
            ),
        )
        assertEquals(
            BubbleOpenTrigger.FROM_SHADE,
            tracker.onOwnNotificationPosted(
                nid = 1,
                isBubble = true,
                isSuppressed = true,
                isAutoExpand = true,
                nowMillis = 1_200L,
            ),
        )
    }
}
