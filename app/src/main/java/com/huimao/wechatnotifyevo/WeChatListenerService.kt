package com.huimao.wechatnotifyevo

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.car.app.connection.CarConnection
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Standalone replacement for the Nevolution chain: this service itself is the
 * notification listener, so no Nevolution main app (and no Binder decorator
 * protocol) is involved at all.
 *
 * Flow: WeChat posts -> onNotificationPosted -> parse + archive -> cancel the
 * original -> post the evolved MessagingStyle notification under our own
 * package and channels -> maintain one summary for all active conversation types.
 */
class WeChatListenerService : NotificationListenerService() {
    private val ownRemovals = linkedSetOf<Triple<Int, String, Long>>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var callSessionState = WeChatCallSessionState()
    private val delayedCallReconcile = Runnable { reconcileCurrentCalls(finalizeMissing = true) }
    private var androidAutoLiveData: LiveData<Int>? = null
    private var androidAutoLastApplied: Boolean? = null
    private val androidAutoObserver = Observer<Int> { rawType ->
        val type = AndroidAutoConnectionMonitor.mapConnectionType(rawType)
        AndroidAutoConnectionStateStore.update(type)
        if (Prefs.androidAutoCompatMode(this) != Prefs.ANDROID_AUTO_MODE_AUTO) return@Observer
        val enabled = AndroidAutoCompatAutoPolicy.simulatedActionsEnabled(type) ?: return@Observer
        if (androidAutoLastApplied == enabled &&
            Prefs.isAndroidAutoCompatActionsEnabled(this) == enabled) return@Observer
        androidAutoLastApplied = enabled
        if (Prefs.isAndroidAutoCompatActionsEnabled(this) != enabled) {
            Prefs.setAndroidAutoCompatAutoEffective(this, enabled)
            // Do not bulk-repost existing conversations here. Some Android Auto
            // hosts treat silent updates as acknowledged/empty visual cards even
            // though voice reading still sees android.messages. New source messages
            // naturally publish with the new effective compatibility mode.
            Log.i(TAG, "Android Auto auto-toggle simulated actions enabled=$enabled rawType=$rawType")
        }
    }

    private fun scheduleCallReconcile() {
        mainHandler.removeCallbacks(delayedCallReconcile)
        mainHandler.postDelayed(delayedCallReconcile, CALL_REMOVAL_GRACE_MS)
    }

    private fun replaceOriginal(sbn: StatusBarNotification) {
        val marker = Triple(sbn.userId, sbn.key, sbn.postTime)
        ownRemovals.add(marker)
        // Bound stale markers if a vendor never delivers removal callbacks.
        if (ownRemovals.size > 128) ownRemovals.remove(ownRemovals.first())
        try { cancelNotification(sbn.key) } catch (e: RuntimeException) {
            ownRemovals.remove(marker)
            throw e
        }
    }

    /** Returns the normalized source user, or null only for a known foreign user. */
    private fun sourceUserForProcessing(sbn: StatusBarNotification): Int? {
        val sourceUserId = sbn.userId
        val currentUserId = CurrentUserScope.id()
        if (UserIsolationPolicy.decide(sourceUserId, currentUserId, null) ==
            UserIsolationDecision.IGNORE_SOURCE_USER) {
            Log.i(TAG, "Ignored WeChat notification: sourceUserId=$sourceUserId currentUserId=$currentUserId")
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.FOREIGN_USER)
            return null
        }
        val normalized = UserIsolationPolicy.normalizeSourceUserId(sourceUserId, currentUserId)
        if (sourceUserId < 0) {
            Log.i(TAG, "Allowed WeChat notification: sourceUserId=$sourceUserId normalizedSourceUserId=$normalized currentUserId=$currentUserId")
        }
        return normalized
    }

    /**
     * Select only public, notification-supplied reply/read entry points. The
     * selected opaque PendingIntents are stored unchanged; no WeChat receiver
     * is discovered or synthesized.
     */
    private fun captureBridgeActions(notification: Notification, conv: Conversation) {
        val actions = notification.actions?.toList().orEmpty()
        val standard = actions.mapIndexed { index, action ->
            val inputs = action.remoteInputs?.toList().orEmpty()
            ActionCandidate(
                index = index,
                hasPendingIntent = action.actionIntent != null,
                remoteInputResultKeys = inputs.map { it.resultKey },
                allowsFreeFormInput = inputs.any { it.allowFreeFormInput },
                semanticAction = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    action.semanticAction
                } else 0,
            )
        }
        val car = Notification.CarExtender(notification).unreadConversation
        val carRemoteInput = car?.remoteInput
        val selection = AndroidAutoActionPolicy.select(
            standard = standard,
            carReply = carRemoteInput?.let {
                ActionCandidate(-1, car.replyPendingIntent != null, listOf(it.resultKey), it.allowFreeFormInput)
            },
            carRead = car?.let { ActionCandidate(-2, it.readPendingIntent != null) },
        )

        conv.replyPendingIntent = null
        conv.replyRemoteInputs = emptyList()
        conv.replySourceAction = null
        conv.readPendingIntent = null
        conv.readSourceAction = null

        selection.reply?.let { selected ->
            if (selected.source == ActionBridgeSource.STANDARD) {
                val source = actions[selected.index]
                conv.replyPendingIntent = source.actionIntent
                conv.replyRemoteInputs = source.remoteInputs?.toList().orEmpty()
                conv.replySourceAction = source
            } else {
                conv.replyPendingIntent = car?.replyPendingIntent
                conv.replyRemoteInputs = listOfNotNull(carRemoteInput)
            }
        }
        selection.markRead?.let { selected ->
            if (selected.source == ActionBridgeSource.STANDARD) {
                val source = actions[selected.index]
                conv.readPendingIntent = source.actionIntent
                conv.readSourceAction = source
            } else {
                conv.readPendingIntent = car?.readPendingIntent
            }
        }
    }

    /** PendingIntent creators are diagnostic-only: OEMs may proxy or remap them. */
    private fun logCreatorUser(sourceUserId: Int, notification: Notification?) {
        val currentUserId = CurrentUserScope.id()
        val creatorUserId = CurrentUserScope.creatorUserId(notification?.contentIntent)
        if (creatorUserId == null) {
            Log.d(TAG, "Observed WeChat notification: sourceUserId=$sourceUserId creatorUserId=unknown currentUserId=$currentUserId")
        } else if (creatorUserId != currentUserId) {
            Log.i(TAG, "Observed WeChat notification: sourceUserId=$sourceUserId creatorUserId=$creatorUserId currentUserId=$currentUserId")
        }
    }

    companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"
        private const val TAG = "WNE.UserIsolation"
        private const val CALL_REMOVAL_GRACE_MS = 1_500L
        private val listenerConnected = AtomicBoolean(false)
        @Volatile private var liveInstance: WeChatListenerService? = null
        private val bubbleExclusivity = BubbleExclusivityTracker()
        private val NON_CONVERSATION_NOTIFICATION_IDS: Set<Int> = buildSet {
            add(NotificationFactory.SUMMARY_ID_UNIFIED)
            UnifiedConversationFoldingPolicy.LEGACY_SUMMARY_IDS.forEach(::add)
            add(OptionalKeepAliveService.NOTIFICATION_ID)
            add(WeChatCallNotificationBridge.CALL_NOTIFICATION_ID)
            add(WeChatCallNotificationBridge.DIAGNOSTIC_ID)
        }

        internal fun nonConversationNotificationIds(): Set<Int> = NON_CONVERSATION_NOTIFICATION_IDS

        fun isListenerConnected(): Boolean = listenerConnected.get()

        fun reconcileActiveCalls(): Int = liveInstance?.reconcileCurrentCalls() ?: -1

        private fun notificationManager(context: Context): NotificationManager? =
            context.getSystemService(NotificationManager::class.java)

        /** Records a trampoline bubble launch and closes other already-opened bubbles. */
        fun onBubbleLaunched(context: Context, keepNid: Int): Int {
            bubbleExclusivity.onBubbleLaunched(keepNid)
            return closeOtherBubbles(context, keepNid, onlyOpened = true)
        }

        /**
         * Closes other active bubbles created by this app via NotificationManager.cancel,
         * without demoting notifications or removing conversation shortcuts/channels.
         */
        fun closeOtherBubbles(context: Context, keepNid: Int, onlyOpened: Boolean): Int {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0
            val nm = notificationManager(context) ?: return 0
            val currentUserId = CurrentUserScope.id()
            val active = runCatching { nm.activeNotifications?.toList().orEmpty() }
                .getOrDefault(emptyList())
            val previouslyOpened = if (onlyOpened) bubbleExclusivity.openedIdsSnapshot() else emptySet()
            val targets = BubbleExclusivityPolicy.otherBubbleIdsToClose(
                active = active.map { sbn ->
                    val n = sbn.notification
                    val isBubble = n != null && (n.flags and Notification.FLAG_BUBBLE) != 0
                    val meta = n?.bubbleMetadata
                    val isOpened = isBubble && meta != null &&
                        (meta.isNotificationSuppressed || meta.autoExpandBubble)
                    ActiveOwnNotification(
                        id = sbn.id,
                        isBubble = isBubble,
                        isOpened = isOpened,
                    )
                },
                keepNid = keepNid,
                ignoredIds = NON_CONVERSATION_NOTIFICATION_IDS,
                onlyOpened = onlyOpened,
                previouslyOpenedIds = previouslyOpened,
            )
            val closedIds = LinkedHashSet<Int>()
            for (targetId in targets) {
                val matching = active.firstOrNull { it.id == targetId }
                if (matching != null) {
                    nm.cancel(matching.tag, targetId)
                } else {
                    nm.cancel(targetId)
                }
                ConversationStore.remove(targetId, currentUserId)
                bubbleExclusivity.onNotificationRemoved(targetId)
                closedIds.add(targetId)
            }
            if (closedIds.isNotEmpty()) {
                refreshSummaries(context, excludeIds = closedIds)
            }
            return closedIds.size
        }

        /** (Re)post one conversation's evolved notification and refresh summaries. */
        fun repostConversation(context: Context, conv: Conversation, silent: Boolean) {
            if (!CurrentUserScope.accepts(conv)) return
            val nm = notificationManager(context) ?: return
            ConversationShortcuts.publish(context, conv)
            bubbleExclusivity.noteConversationPosted(conv.nid, SystemClock.elapsedRealtime())
            nm.notify(
                conv.nid,
                NotificationFactory.buildConversationNotification(context, conv, silent)
            )
            refreshSummaries(context, freshlyPostedIds = setOf(conv.nid))
        }

        /** Cancel one evolved conversation notification and refresh summaries. */
        fun cancelEvolved(context: Context, nid: Int, sourceUserId: Int) {
            if (sourceUserId != CurrentUserScope.id()) return
            val nm = notificationManager(context) ?: return
            nm.cancel(nid)
            bubbleExclusivity.onNotificationRemoved(nid)
            ConversationShortcuts.remove(context, nid, sourceUserId)
            refreshSummaries(context, excludeIds = setOf(nid))
        }

        /** Post or remove the one cross-type summary from active shade + store state. */
        fun refreshSummaries(
            context: Context,
            excludeIds: Set<Int> = emptySet(),
            freshlyPostedIds: Set<Int> = emptySet(),
            onlyIfChanged: Boolean = false,
        ) {
            val nm = notificationManager(context) ?: return
            when (
                val plan = NotificationFactory.planSummarySync(
                    context = context,
                    excludeIds = excludeIds,
                    freshlyPostedIds = freshlyPostedIds,
                    onlyIfChanged = onlyIfChanged,
                )
            ) {
                is NotificationFactory.SummarySyncPlan.Post ->
                    nm.notify(NotificationFactory.SUMMARY_ID_UNIFIED, plan.notification)
                NotificationFactory.SummarySyncPlan.Cancel ->
                    nm.cancel(NotificationFactory.SUMMARY_ID_UNIFIED)
                NotificationFactory.SummarySyncPlan.NoChange -> Unit
            }
        }

        /** Migrates old summaries/group keys and restores current children on connection. */
        fun reconcileNotifications(context: Context) {
            val nm = notificationManager(context) ?: return
            UnifiedConversationFoldingPolicy.LEGACY_SUMMARY_IDS.forEach(nm::cancel)
            ConversationStore.allForUser(CurrentUserScope.id()).forEach { conv ->
                nm.notify(conv.nid, NotificationFactory.buildConversationNotification(context, conv, true))
            }
            refreshSummaries(context)
        }

        /** Cancel every evolved notification and drop all archives. */
        fun cancelAll(context: Context) {
            val nm = notificationManager(context) ?: return
            val currentUserId = CurrentUserScope.id()
            val allConvs = ConversationStore.all()
            val convs = allConvs.filter { it.sourceUserId == currentUserId }
            for (conv in convs) {
                nm.cancel(conv.nid)
            }
            runCatching { nm.activeNotifications?.toList().orEmpty() }
                .getOrDefault(emptyList())
                .filter { sbn ->
                    sbn.id !in NON_CONVERSATION_NOTIFICATION_IDS &&
                        sbn.notification?.group == NotificationFactory.GROUP_UNIFIED
                }
                .forEach { sbn ->
                    if (sbn.tag != null) nm.cancel(sbn.tag, sbn.id) else nm.cancel(sbn.id)
                }
            bubbleExclusivity.clear()
            ConversationShortcuts.removeAll(context, allConvs)
            nm.cancel(NotificationFactory.SUMMARY_ID_UNIFIED)
            UnifiedConversationFoldingPolicy.LEGACY_SUMMARY_IDS.forEach(nm::cancel)
            WeChatCallNotificationBridge.cancelAll(context)
            ConversationStore.clear()
        }
    }

    private fun reconcileCurrentCalls(
        extra: StatusBarNotification? = null,
        finalizeMissing: Boolean = false,
    ): Int {
        if (!Prefs.isCallStyleEnabled(this)) {
            mainHandler.removeCallbacks(delayedCallReconcile)
            callSessionState = WeChatCallSessionState()
            WeChatCallNotificationBridge.cancel(this)
            return 0
        }
        val snapshot = runCatching { activeNotifications?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .filter { it.packageName == WECHAT_PACKAGE }
            .toMutableList()
        if (extra != null && snapshot.none { it.key == extra.key }) snapshot += extra

        val ringing = snapshot.firstOrNull { it.notification.category == Notification.CATEGORY_CALL }
        val ongoing = snapshot.firstOrNull { item ->
            val text = item.notification.extras
                ?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            WeChatCallPolicy.looksLikeOngoingCallText(text)
        }
        val selected = when {
            callSessionState.phase == WeChatCallSessionPhase.ONGOING && ongoing != null -> ongoing
            ringing != null -> ringing
            else -> ongoing
        }
        val caller = selected?.notification?.let(WeChatCallNotificationBridge::callerName).orEmpty()
        val signature = listOfNotNull(ringing?.key, ongoing?.key, selected?.notification?.channelId).joinToString("|")
        val transition = WeChatCallSessionMachine.update(
            current = callSessionState,
            hasRinging = ringing != null,
            hasOngoing = ongoing != null,
            callerName = caller,
            sourceSignature = signature,
            ongoingPostTimeMillis = ongoing?.postTime,
            nowMillis = System.currentTimeMillis(),
        )
        callSessionState = transition.state

        if (callSessionState.phase == WeChatCallSessionPhase.ENDING) {
            if (finalizeMissing) {
                val finished = WeChatCallSessionMachine.finishEnding(callSessionState)
                callSessionState = finished.state
                if (finished.shouldCancel) WeChatCallNotificationBridge.cancel(this)
            } else {
                scheduleCallReconcile()
            }
            return snapshot.size
        }
        mainHandler.removeCallbacks(delayedCallReconcile)
        if (selected != null && transition.shouldPublish) {
            val phase = if (callSessionState.phase == WeChatCallSessionPhase.ONGOING) {
                WeChatCallPhase.ONGOING
            } else WeChatCallPhase.INCOMING
            WeChatCallNotificationBridge.mirrorIfSupported(
                this,
                selected,
                forcedPhase = phase,
                forcedCallerName = callSessionState.callerName,
                ongoingSinceMillis = callSessionState.ongoingSinceMillis,
            )
        }
        return snapshot.size
    }

    override fun onListenerConnected() {
        listenerConnected.set(true)
        liveInstance = this
        NotificationFactory.ensureChannels(this)
        val staleUsers = ConversationStore.removeOtherUsers(CurrentUserScope.id())
        ConversationShortcuts.removeAll(this, staleUsers)
        ConversationShortcuts.pruneOrphans(this)
        reconcileNotifications(this)
        seedOwnBubbleStates()
        startAndroidAutoMonitoring()
        // An app update can reconnect the listener while a WeChat call notification
        // is already active; Android does not replay onNotificationPosted in that case.
        // Reconcile the current snapshot so an ongoing ringing call still gets CallStyle.
        reconcileCurrentCalls()
        // A listener connection is system-originated; all optional restoration
        // still goes through the coordinator and remains preference-gated.
        KeepAliveCoordinator.restoreIfEnabled(this)
        ShizukuReplyBridge.ensureListenersRegistered()
        ShizukuReplyBridge.warmUpIfEnabled(this)
    }

    private fun seedOwnBubbleStates() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val nm = notificationManager(this) ?: return
        val active = runCatching { nm.activeNotifications?.toList().orEmpty() }
            .getOrDefault(emptyList())
        val snapshots = active
            .filter { it.id !in NON_CONVERSATION_NOTIFICATION_IDS }
            .mapNotNull { sbn ->
                val n = sbn.notification ?: return@mapNotNull null
                val isBubble = (n.flags and Notification.FLAG_BUBBLE) != 0
                val meta = n.bubbleMetadata
                val isOpened = isBubble && meta != null &&
                    (meta.isNotificationSuppressed || meta.autoExpandBubble)
                ActiveOwnBubbleSnapshot(
                    id = sbn.id,
                    isBubble = isBubble,
                    isOpened = isOpened,
                )
            }
        bubbleExclusivity.seedFromActive(snapshots)
    }

    private fun handleOwnNotificationPosted(sbn: StatusBarNotification) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (sourceUserForProcessing(sbn) == null) return
        if (sbn.id in NON_CONVERSATION_NOTIFICATION_IDS) return
        val n = sbn.notification ?: return
        val isBubble = (n.flags and Notification.FLAG_BUBBLE) != 0
        val meta = n.bubbleMetadata
        val trigger = bubbleExclusivity.onOwnNotificationPosted(
            nid = sbn.id,
            isBubble = isBubble,
            isSuppressed = isBubble && meta?.isNotificationSuppressed == true,
            isAutoExpand = isBubble && meta?.autoExpandBubble == true,
            nowMillis = SystemClock.elapsedRealtime(),
        )
        when (trigger) {
            BubbleOpenTrigger.NONE -> refreshSummaries(this, onlyIfChanged = true)
            BubbleOpenTrigger.FROM_SHADE -> {
                val closed = closeOtherBubbles(this, keepNid = sbn.id, onlyOpened = false)
                if (closed > 0) {
                    Log.i(TAG, "Closed $closed other active bubble(s) on shade open for keepNid=${sbn.id}")
                } else {
                    refreshSummaries(this)
                }
            }
            BubbleOpenTrigger.FROM_STACK -> {
                val closed = closeOtherBubbles(this, keepNid = sbn.id, onlyOpened = true)
                if (closed > 0) {
                    Log.i(TAG, "Closed $closed other opened bubble(s) on stack open for keepNid=${sbn.id}")
                } else {
                    refreshSummaries(this)
                }
            }
        }
    }

    private fun startAndroidAutoMonitoring() {
        stopAndroidAutoMonitoring()
        runCatching {
            CarConnection(applicationContext).type.also { liveData ->
                androidAutoLiveData = liveData
                liveData.observeForever(androidAutoObserver)
            }
        }.onFailure {
            androidAutoLiveData = null
            AndroidAutoConnectionStateStore.update(AndroidAutoConnectionType.UNKNOWN)
            Log.w(TAG, "Android Auto monitoring unavailable: ${it.javaClass.simpleName}")
        }
    }

    private fun stopAndroidAutoMonitoring() {
        androidAutoLiveData?.removeObserver(androidAutoObserver)
        androidAutoLiveData = null
        androidAutoLastApplied = null
    }

    override fun onListenerDisconnected() {
        stopAndroidAutoMonitoring()
        listenerConnected.set(false)
        if (liveInstance === this) liveInstance = null
        // Missed updates make every captured snapshot untrustworthy.
        ownRemovals.clear()
        bubbleExclusivity.clear()
        callSessionState = WeChatCallSessionState()
        ManualConversationLearning.cancelPending()
        cancelAll(this)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        stopAndroidAutoMonitoring()
        mainHandler.removeCallbacks(delayedCallReconcile)
        listenerConnected.set(false)
        if (liveInstance === this) liveInstance = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) {
            handleOwnNotificationPosted(sbn)
            return
        }
        if (sbn.packageName != WECHAT_PACKAGE) return
        InMemoryDiagnostics.record(sbn.userId, DiagnosticStage.RECEIVED)
        // Earliest gate: only a concrete foreign Android user remains untouched.
        val sourceUserId = sourceUserForProcessing(sbn) ?: return
        val n = sbn.notification ?: return
        logCreatorUser(sourceUserId, n)
        if (!Prefs.isEnabled(this)) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.DISABLED)
            return
        }
        val rawTitle = n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val rawBody = n.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val isCall = WeChatCallPolicy.isCallNotification(
            titleAndText = "$rawTitle $rawBody",
            categoryCall = n.category == Notification.CATEGORY_CALL,
            notificationId = sbn.id,
        )
        if (WeChatCallPolicy.shouldSkipMessageEvolution(isCall, Prefs.isCallStyleEnabled(this))) {
            if (!WeChatCallPolicy.shouldMirrorCall(isCall, Prefs.isCallStyleEnabled(this))) {
                mainHandler.removeCallbacks(delayedCallReconcile)
                callSessionState = WeChatCallSessionState()
                WeChatCallNotificationBridge.cancel(this, sbn.key)
                InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.ONGOING)
                return
            }
            // Keep call-notification avatars too. Some WeChat versions move the
            // ringing RemoteViews into notification id=40 before ordinary messages
            // are observed, so capture any usable public large icon on the call path.
            val callName = WeChatCallNotificationBridge.callerName(n)
            val callAvatar = n.getLargeIcon()
            if (callAvatar != null) {
                CallerAvatarCache.put(this, sourceUserId, callName, callAvatar)
            } else if (sbn.id == 40) {
                ConversationStore.allForUser(sourceUserId)
                    .firstOrNull { it.title.trim() == callName.trim() }
                    ?.displayLargeIcon(Prefs.isCircularAvatarEnabled(this))
                    ?.let { cached ->
                        AvatarIconProcessor.toCircularBitmap(this, cached)?.let {
                            CallerAvatarCache.putBitmap(this, sourceUserId, callName, it)
                        }
                    }
            }
            reconcileCurrentCalls(sbn)
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.ONGOING)
            return
        }
        // Android Auto and phone taps must use WeChat's exact public entry.
        // If it is absent, leave the original notification untouched.
        if (n.contentIntent == null) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.MISSING_CONTENT_INTENT)
            return
        }
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.ONGOING)
            return
        }
        // WeChat's own group summary: drop it, our own summary replaces it.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.SUMMARY)
            cancelNotification(sbn.key)
            return
        }
        val extras = n.extras
        val sourceTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?.takeIf { it.isNotEmpty() } ?: run {
                InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.MISSING_TITLE)
                return
            }
        // No ticker means a non-conversation notification (e.g. web login
        // confirmation): leave it untouched.
        val ticker = n.tickerText?.toString() ?: run {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.MISSING_TICKER)
            return
        }
        val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: run {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.MISSING_TEXT)
            return
        }
        val carExt = Notification.CarExtender(n).unreadConversation
        val title = resolveEffectiveWeChatTitle(
            rawTitle = sourceTitle,
            rawText = rawText,
            ticker = ticker,
            carExtMessages = carExt?.messages?.toList().orEmpty(),
        )

        // Decide the conversation type before touching the store, so that a
        // group message we are configured to ignore never pollutes the archive.
        val (textNoCounter, _) = stripCounter(rawText)
        val (senderPrefix, _) = splitSender(textNoCounter)
        val isGroupCandidate = senderPrefix != null && senderPrefix != title &&
            !isBotTitle(title)
        if (isGroupCandidate && !Prefs.isGroupEnabled(this)) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.GROUP_DISABLED)
            return
        }

        // Never recover a mapping by title/nid. Reuse only this uninterrupted
        // object with the same full key and (when supplied) source shortcut identity.
        val identity = n.shortcutId
        val previous = ConversationStore.get(sbn.id, sourceUserId)
        if (previous != null && (previous.title != title || !previous.continues(sbn.key, identity))) {
            ConversationShortcuts.remove(this, previous.nid, previous.sourceUserId)
            ConversationStore.remove(previous.nid, previous.sourceUserId)
        }
        ConversationShortcuts.pruneOrphans(this)
        val conv = ConversationStore.getOrCreate(
            sbn.id,
            title,
            sourceUserId = sbn.userId,
            currentUserId = sourceUserId,
        )
        conv.replaceSnapshot(sbn.key, sbn.postTime, n.contentIntent, identity)
        // Capture eligibility only on a real source notification. Settings-side
        // reposts must not retrofit bubbles onto notifications that predate opt-in.
        conv.directChatEligible = Prefs.isDirectChatEnabled(this)
        InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.BUBBLE_ELIGIBILITY)
        conv.title = title
        val identityResolution = ConversationIdentityStore.resolve(
            this, conv.nid, conv.sourceUserId, conv.title, conv.sourceIdentity
        )
        conv.conversationStableId = identityResolution.id
        conv.conversationIdentityKind = identityResolution.kind
        conv.smallIcon = n.smallIcon
        // Keep the last known avatar: WeChat posts no large icon for a
        // multi-sender group message, and overwriting with null would
        // drop the avatar to the app icon on exactly those messages.
        n.getLargeIcon()?.let {
            conv.updateLargeIcon(this, it, Prefs.isCircularAvatarEnabled(this))
            CallerAvatarCache.put(this, sourceUserId, title, it)
        }
        conv.contentIntent = n.contentIntent
        captureBridgeActions(n, conv)

        // Prefer the car-extender unread conversation when WeChat provides
        // one: it carries an authoritative public message list. Action entry
        // points were selected above from standard actions first, then this
        // extender, without reconstructing any internal WeChat intent.
        var usedCarExtMessages = false
        if (carExt != null) {
            val extMessages = carExt.messages
            if (!extMessages.isNullOrEmpty()) {
                usedCarExtMessages = true
                conv.messages.clear()
                for (entry in extMessages) {
                    val (sender, body) = splitSender(entry)
                    conv.messages.add(
                        ChatMessage(body, sender ?: title, sbn.postTime)
                    )
                }
            }
        }

        if (conv.type == ConversationType.UNKNOWN) {
            conv.type = when {
                isBotTitle(title) -> ConversationType.BOT
                else -> ConversationType.DIRECT
            }
        }
        if (isGroupCandidate) {
            conv.type = ConversationType.GROUP
        } else if (usedCarExtMessages) {
            // A car-extender message from someone other than the title means
            // this is a group conversation even without a "sender: " prefix.
            if (conv.messages.any { it.sender != null && it.sender != title }) {
                conv.type = ConversationType.GROUP
            }
        }

        if (!usedCarExtMessages) {
            // Fall back to parsing this notification's own text.
            val (text, counter) = stripCounter(rawText)
            val (sender, body) = splitSender(text)
            val messageSender = when (conv.type) {
                ConversationType.GROUP -> sender
                else -> title
            }
            val last = conv.messages.lastOrNull()
            val duplicate = last != null && last.text == body &&
                last.sender == messageSender &&
                (counter < 0 || counter == conv.lastCounter)
            if (!duplicate) {
                conv.messages.add(ChatMessage(body, messageSender, sbn.postTime))
                if (counter > 0) conv.lastCounter = counter
            }
            while (conv.messages.size > 20) conv.messages.removeAt(0)
        }

        // Replace the original with the evolved notification. Publish the
        // conversation shortcut first so the system links this notification
        // to it (Android 11+ conversation status).
        replaceOriginal(sbn)
        val nm = notificationManager(this) ?: return
        ConversationShortcuts.publish(this, conv)
        if (!conv.shortcutPushed) {
            InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.SHORTCUT_FAILED)
        }
        bubbleExclusivity.noteConversationPosted(conv.nid, SystemClock.elapsedRealtime())
        nm.notify(
            conv.nid,
            NotificationFactory.buildConversationNotification(this, conv, silent = false)
        )
        InMemoryDiagnostics.record(sourceUserId, DiagnosticStage.EVOLVED_POSTED)
        // Only a successfully posted evolved notification is eligible for local history.
        // The recorder snapshots permitted fields and performs crypto/Room work off-thread;
        // failures are isolated and can never roll back or suppress the notification.
        HistoryRecorder.recordEvolved(this, conv)
        AppTelemetry.trackNotificationProcessed(this)
        refreshSummaries(this, freshlyPostedIds = setOf(conv.nid))
        ManualConversationLearning.considerAutomatic(this, conv)
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int,
    ) {
        if (sbn == null) return
        if (sbn.packageName == packageName) {
            val userId = sourceUserForProcessing(sbn)
            if (userId != null) {
                bubbleExclusivity.onNotificationRemoved(sbn.id)
                if (sbn.id !in NON_CONVERSATION_NOTIFICATION_IDS) {
                    ConversationStore.remove(sbn.id, userId)
                    refreshSummaries(this, excludeIds = setOf(sbn.id))
                }
            }
            return
        }
        if (sbn.packageName != WECHAT_PACKAGE) return
        val sourceUserId = sourceUserForProcessing(sbn) ?: return
        logCreatorUser(sourceUserId, sbn.notification)
        // Our own replacement cancellation must not remove the CallStyle mirror.
        val own = ownRemovals.remove(Triple(sbn.userId, sbn.key, sbn.postTime))
        if (own && reason == REASON_LISTENER_CANCEL) return
        val removedWasCall = WeChatCallPolicy.isCallNotification(
            titleAndText = "${sbn.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()} " +
                sbn.notification.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
            categoryCall = sbn.notification.category == Notification.CATEGORY_CALL,
            notificationId = sbn.id,
        )
        // WeChat swaps its ringing and lifecycle notifications during one call.
        // Rechecking synchronously observes a transient empty snapshot and cancels
        // our CallStyle immediately after publishing it. Wait for the swap to settle.
        if (removedWasCall && Prefs.isCallStyleEnabled(this)) scheduleCallReconcile()
        // WeChat itself removed the notification (read in-app, clicked, or
        // otherwise dismissed): drop our evolved copy too.
        val conv = ConversationStore.get(sbn.id, sourceUserId) ?: return
        if (conv.notificationKey != sbn.key || conv.notificationPostTime != sbn.postTime) return
        ConversationShortcuts.remove(this, sbn.id, sourceUserId)
        ConversationStore.remove(sbn.id, sourceUserId)
        val nm = notificationManager(this) ?: return
        nm.cancel(conv.nid)
        refreshSummaries(this, excludeIds = setOf(conv.nid))
    }
}
