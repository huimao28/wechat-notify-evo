package com.huimao.wechatnotifyevo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.content.LocusId
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.Person as CompatPerson

/** Builds the evolved notifications and owns the app's notification channels. */
object NotificationFactory {
    const val CHANNEL_MESSAGE = "evo_message"
    const val CHANNEL_GROUP = "evo_group"
    const val CHANNEL_BOT = "evo_bot"

    const val GROUP_UNIFIED = UnifiedConversationFoldingPolicy.GROUP_KEY
    const val SUMMARY_ID_UNIFIED = UnifiedConversationFoldingPolicy.SUMMARY_ID

    private const val WECHAT_GREEN = 0xFF07C160.toInt()

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MESSAGE,
                context.getString(R.string.channel_message),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = context.getString(R.string.channel_message_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_GROUP,
                context.getString(R.string.channel_group),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = context.getString(R.string.channel_group_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_BOT,
                context.getString(R.string.channel_bot),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = context.getString(R.string.channel_bot_desc) }
        )
    }

    fun channelFor(type: ConversationType): String = when (type) {
        ConversationType.GROUP -> CHANNEL_GROUP
        ConversationType.BOT -> CHANNEL_BOT
        else -> CHANNEL_MESSAGE
    }

    /** Create once. Never recreate or delete: user-locked sound/importance/bubble state must survive. */
    fun ensureConversationChannel(context: Context, conv: Conversation): String {
        val parentId = channelFor(conv.type)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !conv.shortcutPushed) return parentId
        val nm = context.getSystemService(NotificationManager::class.java) ?: return parentId
        val shortcutId = ConversationShortcuts.shortcutId(conv)
        val id = ConversationChannelPolicy.channelId(parentId, shortcutId)
        val existing = nm.getNotificationChannel(id)
        if (ConversationChannelPolicy.shouldCreate(existing != null, conv.shortcutPushed)) {
            val parent = nm.getNotificationChannel(parentId) ?: return parentId
            val channel = NotificationChannel(id, conv.title, parent.importance)
            channel.setConversationId(parentId, shortcutId)
            nm.createNotificationChannel(channel)
        } else if (existing != null && ConversationChannelPolicy.shouldUpdateName(
                existing.name?.toString(), conv.title
            )
        ) {
            existing.name = conv.title
            nm.createNotificationChannel(existing)
        }
        return if (nm.getNotificationChannel(id) != null) id else parentId
    }

    fun groupKeyFor(type: ConversationType): String = GROUP_UNIFIED

    /** Small icon is shared with the status bar; shade rendering is system-controlled. */
    private fun smallIcon(context: Context, conv: Conversation?): Icon {
        when (Prefs.iconChoice(context)) {
            Prefs.ICON_WECHAT -> return Icon.createWithResource(context, R.drawable.ic_stat_wechat)
            Prefs.ICON_CUSTOM -> CustomNotificationIcon.load(context)?.let { return it }
        }
        return conv?.smallIcon ?: Icon.createWithResource(context, R.drawable.ic_stat_message)
    }

    /**
     * Sender identity for MessagingStyle messages (Android 9+). Direct chats
     * and service accounts reuse the chat avatar as the sender avatar; group
     * senders have no per-sender avatar from WeChat, so they get none.
     */
    private fun messagePerson(conv: Conversation, sender: String, avatar: Icon?): Person {
        val builder = Person.Builder()
            .setName(sender)
            .setKey(ConversationPersonKeys.sender(ConversationShortcuts.shortcutId(conv), sender))
            .setBot(false)
        if (conv.type != ConversationType.GROUP) {
            avatar?.let { builder.setIcon(it) }
        }
        return builder.build()
    }

    /** Summary-only fallback; conversation notifications always use WeChat's exact contentIntent. */
    private fun wechatLaunchIntent(context: Context): PendingIntent? {
        val launch = context.packageManager
            .getLaunchIntentForPackage(WeChatListenerService.WECHAT_PACKAGE)
            ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: return null
        return PendingIntent.getActivity(
            context, 0, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun compatPendingIntent(
        context: Context,
        conv: Conversation,
        action: String,
        mutable: Boolean,
    ): PendingIntent {
        val intent = Intent(context, AndroidAutoCompatActionReceiver::class.java).apply {
            this.action = action
            // Identity is part of PendingIntent matching; old conversation generations cannot alias.
            data = Uri.Builder().scheme("wne-aa-compat")
                .authority(context.packageName)
                .appendPath(conv.sourceUserId.toString())
                .appendPath(conv.nid.toString())
                .appendPath(conv.routeToken)
                .appendPath(action.substringAfterLast('.'))
                .build()
            putExtra(AndroidAutoCompatActionReceiver.EXTRA_NID, conv.nid)
            putExtra(AndroidAutoCompatActionReceiver.EXTRA_SOURCE_USER_ID, conv.sourceUserId)
            putExtra(AndroidAutoCompatActionReceiver.EXTRA_ROUTE_TOKEN, conv.routeToken)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) {
            PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getBroadcast(context, 0, intent, flags)
    }

    private fun deletePendingIntent(context: Context, conv: Conversation): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            conv.nid,
            Intent(context, EvolutionActionReceiver::class.java).apply {
                action = EvolutionActionReceiver.ACTION_DELETE
                putExtra(EvolutionActionReceiver.EXTRA_NID, conv.nid)
                putExtra(EvolutionActionReceiver.EXTRA_SOURCE_USER_ID, conv.sourceUserId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun buildConversationNotification(
        context: Context,
        conv: Conversation,
        silent: Boolean,
    ): Notification {
        require(CurrentUserScope.accepts(conv)) { "conversation is outside current user" }
        val avatar = conv.displayLargeIcon(Prefs.isCircularAvatarEnabled(context))
        val selfName = context.getString(R.string.self_display_name)
        val style = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Notification.MessagingStyle(
                Person.Builder().setName(selfName).setKey(ConversationPersonKeys.SELF).setBot(false).build()
            )
        } else {
            @Suppress("DEPRECATION")
            Notification.MessagingStyle(selfName)
        }
        for (msg in conv.messages.takeLast(20)) {
            if (msg.sender != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            ) {
                style.addMessage(msg.text, msg.timestamp, messagePerson(conv, msg.sender, avatar))
            } else {
                // Self messages (null sender) and pre-9 devices: plain text sender.
                style.addMessage(msg.text, msg.timestamp, msg.sender)
            }
        }
        val metadata = ConversationMetadataPolicy.forConversation(conv.title, conv.type)
        style.conversationTitle = metadata.conversationTitle
        style.isGroupConversation = metadata.isGroupConversation
        val builder = Notification.Builder(context, ensureConversationChannel(context, conv))
            .setSmallIcon(smallIcon(context, conv))
            .setColor(WECHAT_GREEN)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentTitle(conv.title)
            .setContentText(conv.messages.lastOrNull()?.text ?: "")
            .setShowWhen(true)
            .setWhen(conv.messages.lastOrNull()?.timestamp ?: System.currentTimeMillis())
            .setContentIntent(requireNotNull(conv.contentIntent) { "original WeChat contentIntent is required" })
            .setDeleteIntent(deletePendingIntent(context, conv))
            .setAutoCancel(true)
            .setGroup(GROUP_UNIFIED)
            .setStyle(style)
            .setOnlyAlertOnce(silent)
        // Android 11+: link the notification to its conversation shortcut so
        // the system offers per-conversation priority/silent settings.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            ConversationPublicationPolicy.associateAsConversation(conv.shortcutPushed)) {
            builder.setShortcutId(ConversationShortcuts.shortcutId(conv))
            builder.setLocusId(LocusId(ConversationShortcuts.shortcutId(conv)))
        }
        // Android 11+: shortcut target is normally our trampoline. The manual
        // launcher control uses only WeChat's public home entry, never chat extras.
        // Neither mode guarantees embedding; the system controls bubble display.
        // A stale or missing target must never receive bubble metadata.
        if (Prefs.isBubbleEnabled(context) &&
            conv.directChatEligible &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            (conv.type == ConversationType.DIRECT || conv.type == ConversationType.GROUP) &&
            ConversationShortcuts.isTargetPublished(context, conv)
        ) {
            builder.setBubbleMetadata(
                Notification.BubbleMetadata.Builder(ConversationShortcuts.shortcutId(conv))
                    .setDesiredHeight(Int.MAX_VALUE)
                    .build()
            )
        }
        avatar?.let { builder.setLargeIcon(it) }
        val unread = AndroidAutoUnreadCountPolicy.count(conv.lastCounter, conv.messages.size)
        builder.setNumber(unread)

        val replyEnabled = Prefs.isReplyEnabled(context)
        val replyIntent = conv.replyPendingIntent
        val replyInputs = conv.replyRemoteInputs
        val hasRealReply = replyEnabled && replyIntent != null && replyInputs.isNotEmpty()
        val useShizukuReply = ShizukuReplyPolicy.shouldAttachShizukuReply(
            replyEnabled = replyEnabled,
            shizukuReplyEnabled = Prefs.isShizukuReplyEnabled(context),
            hasRealReply = hasRealReply,
            learnedMainUser = conv.learnedMainUser,
            shizukuReady = ShizukuReplyBridge.isReady(),
        )
        val plan = AndroidAutoCompatPolicy.plan(
            enabled = Prefs.isAndroidAutoCompatActionsEnabled(context),
            hasRealReply = hasRealReply,
            hasRealMarkRead = conv.readPendingIntent != null,
        )
        when {
            plan.reply == CompatActionKind.REAL -> {
                val actionBuilder = Notification.Action.Builder(
                    conv.replySourceAction?.getIcon()
                        ?: Icon.createWithResource(context, R.drawable.ic_stat_message),
                    context.getString(R.string.action_reply),
                    requireNotNull(replyIntent),
                )
                replyInputs.forEach(actionBuilder::addRemoteInput)
                actionBuilder.setAllowGeneratedReplies(
                    conv.replySourceAction?.allowGeneratedReplies ?: true
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    actionBuilder.setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                }
                builder.addAction(actionBuilder.build())
            }
            useShizukuReply -> {
                val remoteInput = android.app.RemoteInput.Builder(
                    ShizukuReplyPolicy.REMOTE_INPUT_KEY
                ).setLabel(context.getString(R.string.action_reply)).build()
                val shizukuPi = PendingIntent.getBroadcast(
                    context,
                    conv.nid,
                    Intent(context, EvolutionActionReceiver::class.java).apply {
                        action = EvolutionActionReceiver.ACTION_SHIZUKU_REPLY
                        data = Uri.Builder().scheme("wne-shizuku-reply")
                            .authority(context.packageName)
                            .appendPath(conv.sourceUserId.toString())
                            .appendPath(conv.nid.toString())
                            .appendPath(conv.routeToken)
                            .build()
                        putExtra(EvolutionActionReceiver.EXTRA_NID, conv.nid)
                        putExtra(EvolutionActionReceiver.EXTRA_SOURCE_USER_ID, conv.sourceUserId)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                val actionBuilder = Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_message),
                    context.getString(R.string.action_reply),
                    shizukuPi,
                ).addRemoteInput(remoteInput).setAllowGeneratedReplies(true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    actionBuilder.setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                }
                builder.addAction(actionBuilder.build())
            }
            plan.reply == CompatActionKind.SIMULATED -> if (replyEnabled) {
                val remoteInput = android.app.RemoteInput.Builder(
                    AndroidAutoCompatPolicy.REMOTE_INPUT_RESULT_KEY
                ).setLabel(context.getString(R.string.action_reply_simulated)).build()
                val actionBuilder = Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_message),
                    context.getString(R.string.action_reply_simulated),
                    compatPendingIntent(
                        context, conv,
                        AndroidAutoCompatActionReceiver.ACTION_SIMULATED_REPLY,
                        mutable = true,
                    ),
                ).addRemoteInput(remoteInput).setAllowGeneratedReplies(true)
                    .addExtras(Bundle().apply {
                        putBoolean(
                            AndroidAutoCompatPolicy.EXTRA_SHOWS_USER_INTERFACE,
                            AndroidAutoCompatPolicy.REPLY_SHOWS_USER_INTERFACE,
                        )
                    })
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    actionBuilder.setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                }
                builder.addAction(actionBuilder.build())
            }
            else -> Unit
        }

        when (plan.markRead) {
            CompatActionKind.REAL -> {
                val actionBuilder = Notification.Action.Builder(
                    conv.readSourceAction?.getIcon()
                        ?: Icon.createWithResource(context, R.drawable.ic_stat_message),
                    context.getString(R.string.action_mark_read),
                    requireNotNull(conv.readPendingIntent),
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    actionBuilder.setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
                }
                builder.addAction(actionBuilder.build())
            }
            CompatActionKind.SIMULATED -> {
                val actionBuilder = Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_message),
                    context.getString(R.string.action_mark_read_simulated),
                    compatPendingIntent(
                        context, conv,
                        AndroidAutoCompatActionReceiver.ACTION_SIMULATED_MARK_READ,
                        mutable = false,
                    ),
                ).addExtras(Bundle().apply {
                    putBoolean(
                        AndroidAutoCompatPolicy.EXTRA_SHOWS_USER_INTERFACE,
                        AndroidAutoCompatPolicy.MARK_READ_SHOWS_USER_INTERFACE,
                    )
                })
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    actionBuilder.setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
                }
                builder.addAction(actionBuilder.build())
            }
            CompatActionKind.NONE -> Unit
        }

        return builder.build().also { notification ->
            notification.extras.putInt("android.conversationUnreadMessageCount", unread)
            // Some OEM Android Auto hosts parse the AndroidX compatibility
            // metadata for the visual card, while voice reading uses the platform
            // android.messages array. Add both representations, as Telegram does.
            val compatStyle = NotificationCompat.MessagingStyle(
                CompatPerson.Builder()
                    .setName(selfName)
                    .setKey(ConversationPersonKeys.SELF)
                    .setBot(false)
                    .build()
            ).setConversationTitle(metadata.conversationTitle)
                .setGroupConversation(metadata.isGroupConversation)
            conv.messages.takeLast(20).forEach { message ->
                val sender = message.sender?.let { name ->
                    CompatPerson.Builder()
                        .setName(name)
                        .setKey(ConversationPersonKeys.sender(ConversationShortcuts.shortcutId(conv), name))
                        .setBot(false)
                        .build()
                }
                compatStyle.addMessage(message.text, message.timestamp, sender)
            }
            compatStyle.addCompatExtras(notification.extras)
        }
    }

    sealed class SummarySyncPlan {
        data class Post(val notification: Notification) : SummarySyncPlan()
        data object Cancel : SummarySyncPlan()
        data object NoChange : SummarySyncPlan()
    }

    private fun summaryChannelId(context: Context): String {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return CHANNEL_MESSAGE
        val candidates = listOf(CHANNEL_MESSAGE, CHANNEL_GROUP, CHANNEL_BOT)
        return candidates.firstOrNull { id ->
            val ch = nm.getNotificationChannel(id)
            ch != null && ch.importance != NotificationManager.IMPORTANCE_NONE
        } ?: CHANNEL_MESSAGE
    }

    /** Computes the summary update action from live shade + in-memory conversation state. */
    fun planSummarySync(
        context: Context,
        excludeIds: Set<Int> = emptySet(),
        freshlyPostedIds: Set<Int> = emptySet(),
        onlyIfChanged: Boolean = false,
    ): SummarySyncPlan {
        val nm = context.getSystemService(NotificationManager::class.java)
        val activeShade = runCatching { nm?.activeNotifications?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .mapNotNull { sbn ->
                val n = sbn.notification ?: return@mapNotNull null
                val isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
                val isBubbleSuppressed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    (n.flags and Notification.FLAG_BUBBLE) != 0 &&
                    n.bubbleMetadata?.isNotificationSuppressed == true
                val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val text = n.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                UnifiedConversationFoldingPolicy.ActiveShadeEntry(
                    id = sbn.id,
                    groupKey = n.group,
                    isGroupSummary = isGroupSummary,
                    isBubbleSuppressed = isBubbleSuppressed,
                    title = title,
                    lastMessage = text,
                    postTime = n.`when`.takeIf { it > 0L } ?: sbn.postTime,
                )
            }
        val merged = UnifiedConversationFoldingPolicy.mergeWithActiveShade(
            conversations = ConversationStore.allForUser(CurrentUserScope.id()),
            activeShade = activeShade,
            ignoredIds = WeChatListenerService.nonConversationNotificationIds() + excludeIds,
            freshlyPostedIds = freshlyPostedIds,
        )
        val policy = UnifiedConversationFoldingPolicy.evaluate(merged)
        val summaryText = "${policy.totalCount} 个会话有新消息"
        if (onlyIfChanged && !UnifiedConversationFoldingPolicy.shouldUpdateSummary(
                activeShade = activeShade,
                result = policy,
                summaryText = summaryText,
                summaryId = SUMMARY_ID_UNIFIED,
            )
        ) {
            return SummarySyncPlan.NoChange
        }
        if (!policy.showSummary) return SummarySyncPlan.Cancel
        val latestTimestamp = policy.entries.firstOrNull()?.lastTimestamp ?: System.currentTimeMillis()
        val style = Notification.InboxStyle().setBigContentTitle("微信通知进化")
        policy.entries.forEach { entry ->
            style.addLine("${entry.title}：${entry.lastMessage}")
        }
        style.setSummaryText(summaryText)
        val notification = Notification.Builder(context, summaryChannelId(context))
            .setSmallIcon(smallIcon(context, null))
            .setColor(WECHAT_GREEN)
            .setContentTitle("微信通知进化")
            .setContentText(summaryText)
            .setShowWhen(true)
            .setWhen(latestTimestamp)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setGroup(GROUP_UNIFIED)
            .setGroupSummary(true)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setContentIntent(wechatLaunchIntent(context))
            .setAutoCancel(true)
            .setStyle(style)
            .setOnlyAlertOnce(true)
            .build()
        return SummarySyncPlan.Post(notification)
    }

    /** A single cross-type summary, present for two or more active shade conversations. */
    fun buildSummaryNotification(
        context: Context,
        excludeIds: Set<Int> = emptySet(),
        freshlyPostedIds: Set<Int> = emptySet(),
    ): Notification? = when (val plan = planSummarySync(context, excludeIds, freshlyPostedIds)) {
        is SummarySyncPlan.Post -> plan.notification
        SummarySyncPlan.Cancel, SummarySyncPlan.NoChange -> null
    }

}
