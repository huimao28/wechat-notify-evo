package com.huimao.wechatnotifyevo

/** Minimal representation of an active notification owned by this app. */
data class ActiveOwnNotification(val id: Int, val isBubble: Boolean)

/** Snapshot used to seed in-memory bubble state after listener reconnection. */
data class ActiveOwnBubbleSnapshot(val id: Int, val isBubble: Boolean, val isOpened: Boolean)

/** Tracked presentation state for an active own bubble notification. */
enum class OwnBubbleState { COLLAPSED, OPENED }

/** Pure Android-free policy for selecting other active bubbles to demote. */
object BubbleExclusivityPolicy {
    const val SELF_UPDATE_GRACE_MS = 1_500L

    fun otherActiveBubbleIds(
        active: Iterable<ActiveOwnNotification>,
        keepNid: Int,
        ignoredIds: Set<Int>,
    ): List<Int> = active
        .asSequence()
        .filter { it.isBubble && it.id != keepNid && it.id !in ignoredIds }
        .map { it.id }
        .distinct()
        .toList()
}

/**
 * Tracks active bubble states so opening a new bubble triggers demotion of all other
 * active bubbles, while ignoring SystemUI re-suppression caused by our own updates to
 * the currently open bubble.
 */
class BubbleExclusivityTracker(
    private val selfUpdateGraceMs: Long = BubbleExclusivityPolicy.SELF_UPDATE_GRACE_MS,
) {
    private val states = LinkedHashMap<Int, OwnBubbleState>()
    private var lastOpenedNid: Int? = null
    private val recentSelfPostMillis = HashMap<Int, Long>()

    @Synchronized
    fun noteConversationPosted(nid: Int, nowMillis: Long) {
        recentSelfPostMillis[nid] = nowMillis
    }

    @Synchronized
    fun seedFromActive(snapshots: Iterable<ActiveOwnBubbleSnapshot>) {
        states.clear()
        lastOpenedNid = null
        recentSelfPostMillis.clear()
        for (snapshot in snapshots) {
            if (!snapshot.isBubble) continue
            states[snapshot.id] = if (snapshot.isOpened) OwnBubbleState.OPENED else OwnBubbleState.COLLAPSED
            if (snapshot.isOpened) {
                lastOpenedNid = snapshot.id
            }
        }
    }

    /**
     * Records an update posted for one of our own conversation notifications.
     * Returns true when this transition represents opening a bubble and callers
     * should demote all other active bubbles.
     */
    @Synchronized
    fun onOwnNotificationPosted(
        nid: Int,
        isBubble: Boolean,
        isOpened: Boolean,
        nowMillis: Long,
    ): Boolean {
        if (!isBubble) {
            states.remove(nid)
            if (lastOpenedNid == nid) lastOpenedNid = null
            recentSelfPostMillis.remove(nid)
            return false
        }
        if (!isOpened) {
            states[nid] = OwnBubbleState.COLLAPSED
            return false
        }
        val previous = states.put(nid, OwnBubbleState.OPENED)
        val recentPost = recentSelfPostMillis[nid]
        val isExpectedResuppress = lastOpenedNid == nid &&
            recentPost != null &&
            nowMillis - recentPost in 0..selfUpdateGraceMs
        if (isExpectedResuppress) {
            return false
        }
        if (previous == OwnBubbleState.OPENED && lastOpenedNid == nid) {
            return false
        }
        lastOpenedNid = nid
        recentSelfPostMillis.remove(nid)
        return true
    }

    @Synchronized
    fun onBubbleLaunched(nid: Int) {
        states[nid] = OwnBubbleState.OPENED
        lastOpenedNid = nid
        recentSelfPostMillis.remove(nid)
    }

    @Synchronized
    fun onBubbleDemoted(nid: Int) {
        states.remove(nid)
        if (lastOpenedNid == nid) lastOpenedNid = null
        recentSelfPostMillis.remove(nid)
    }

    @Synchronized
    fun onNotificationRemoved(nid: Int) {
        states.remove(nid)
        if (lastOpenedNid == nid) lastOpenedNid = null
        recentSelfPostMillis.remove(nid)
    }

    @Synchronized
    fun clear() {
        states.clear()
        recentSelfPostMillis.clear()
        lastOpenedNid = null
    }
}
