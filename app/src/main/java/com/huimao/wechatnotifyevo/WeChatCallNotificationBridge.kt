package com.huimao.wechatnotifyevo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.service.notification.StatusBarNotification
import android.util.Log

/** Mirrors eligible WeChat call notifications as the public Android CallStyle template. */
object WeChatCallNotificationBridge {
    private const val INCOMING_CHANNEL_ID = "wechat_calls_incoming_v3"
    private const val ONGOING_CHANNEL_ID = "wechat_calls_ongoing_v1"
    private const val CHANNEL_NAME = "微信来电"
    private const val TAG = "WNE.CallStyle"
    const val CALL_NOTIFICATION_ID = 0x5ca11001
    private const val DIAGNOSTIC_ID = 0x5ca11fff

    fun notificationId(@Suppress("UNUSED_PARAMETER") key: String): Int = CALL_NOTIFICATION_ID

    fun cancel(context: Context, @Suppress("UNUSED_PARAMETER") key: String = "") {
        WeChatCallForegroundService.stop(context)
        context.getSystemService(NotificationManager::class.java)?.cancel(CALL_NOTIFICATION_ID)
    }

    fun cancelAll(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        WeChatCallForegroundService.stop(context)
        nm.cancel(CALL_NOTIFICATION_ID)
        nm.cancel(DIAGNOSTIC_ID)
    }

    @Suppress("DEPRECATION")
    fun mirrorIfSupported(
        context: Context,
        sbn: StatusBarNotification,
        forcedPhase: WeChatCallPhase? = null,
        forcedCallerName: String? = null,
        ongoingSinceMillis: Long? = null,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Log.w(TAG, "SKIP unsupportedSdk sdk=${Build.VERSION.SDK_INT} key=${sbn.key}")
            return false
        }
        Log.w(TAG, "ENTER key=${sbn.key} id=${sbn.id} user=${sbn.userId}")
        val result = runCatching {
            mirrorInternal(context, sbn, forcedPhase, forcedCallerName, ongoingSinceMillis)
        }
            .onFailure { error ->
                Log.e(TAG, "FAIL key=${sbn.key} error=${error.javaClass.simpleName}:${error.message}", error)
                publishDiagnostic(context, sbn.key, error)
            }
            .getOrDefault(false)
        Log.w(TAG, "EXIT key=${sbn.key} mirrored=$result")
        return result
    }

    @Suppress("DEPRECATION")
    private fun mirrorInternal(
        context: Context,
        sbn: StatusBarNotification,
        forcedPhase: WeChatCallPhase?,
        forcedCallerName: String?,
        ongoingSinceMillis: Long?,
    ): Boolean {
        val source = sbn.notification ?: run {
            Log.w(TAG, "SKIP noNotification key=${sbn.key}")
            return false
        }
        val extras = source.extras ?: run {
            Log.w(TAG, "SKIP noExtras key=${sbn.key} category=${source.category} channel=${source.channelId}")
            return false
        }
        val actions = source.actions.orEmpty()
        val candidates = actions.mapIndexed { index, action ->
            CallActionCandidate(
                index = index,
                label = action.title?.toString().orEmpty(),
                hasIntent = action.actionIntent != null,
                semanticAction = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) action.semanticAction else 0,
            )
        }
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        val callerName = forcedCallerName?.takeIf { it.isNotBlank() } ?: extractCallerName(title, text)
        val answerExtra = extras.pendingIntent("android.answerIntent")
        val declineExtra = extras.pendingIntent("android.declineIntent")
        val hangUpExtra = extras.pendingIntent("android.hangUpIntent")
        val categoryCall = source.category == Notification.CATEGORY_CALL
        val callStyleTemplate = template.contains("CallStyle", ignoreCase = true)
        val hasCallPerson = extras.containsKey("android.callPerson")
        Log.w(
            TAG,
            "SOURCE key=${sbn.key} category=${source.category} channel=${source.channelId} " +
                "template=${template.substringAfterLast('.')} categoryCall=$categoryCall " +
                "callStyle=$callStyleTemplate answer=${answerExtra != null} " +
                "decline=${declineExtra != null} hangup=${hangUpExtra != null} " +
                "person=$hasCallPerson fullScreen=${source.fullScreenIntent != null} " +
                "content=${source.contentIntent != null} titleLen=${title.length} textLen=${text.length} " +
                "actions=${candidates.joinToString { "${it.index}:${it.label}/${it.semanticAction}/${it.hasIntent}" }}"
        )
        val detectedDecision = WeChatCallPolicy.decide(
            categoryCall = categoryCall,
            callStyleTemplate = callStyleTemplate,
            hasAnswerExtra = answerExtra != null,
            hasDeclineExtra = declineExtra != null,
            hasHangUpExtra = hangUpExtra != null,
            hasCallPerson = hasCallPerson,
            channelId = source.channelId.orEmpty(),
            titleAndText = "$title $text",
            actions = candidates,
        ) ?: run {
            Log.w(TAG, "SKIP policyRejected key=${sbn.key}")
            return false
        }
        val decision = forcedPhase?.let { phase -> detectedDecision.copy(phase = phase) } ?: detectedDecision
        Log.w(TAG, "DECISION key=${sbn.key} phase=${decision.phase} answerIndex=${decision.answerIndex} declineIndex=${decision.declineIndex} hangUpIndex=${decision.hangUpIndex}")

        fun actionIntent(index: Int?): PendingIntent? = index?.let { actions.getOrNull(it)?.actionIntent }
        ensureChannel(context, decision.phase)
        val realAnswer = answerExtra ?: actionIntent(decision.answerIndex)
        val realDecline = declineExtra ?: actionIntent(decision.declineIndex)
        val hangUp = hangUpExtra ?: actionIntent(decision.hangUpIndex)
        val style = when (decision.phase) {
            WeChatCallPhase.INCOMING -> {
                val callUiIntent = source.fullScreenIntent ?: source.contentIntent
                val answer = realAnswer ?: proxyIntent(
                    context, sbn, WeChatCallProxyReceiver.ACTION_OPEN_WECHAT_CALL, callUiIntent
                )
                val decline = realDecline ?: proxyIntent(
                    context, sbn, WeChatCallProxyReceiver.ACTION_DISMISS_MIRROR, callUiIntent
                )
                Log.i(TAG, "Incoming CallStyle controls realAnswer=${realAnswer != null} realDecline=${realDecline != null}")
                Notification.CallStyle.forIncomingCall(person(context, sbn, callerName), decline, answer)
            }
            WeChatCallPhase.ONGOING -> {
                val endOrDismiss = hangUp ?: proxyIntent(
                    context,
                    sbn,
                    WeChatCallProxyReceiver.ACTION_DISMISS_MIRROR,
                    source.fullScreenIntent ?: source.contentIntent,
                )
                Log.i(TAG, "Ongoing CallStyle control realHangUp=${hangUp != null}")
                Notification.CallStyle.forOngoingCall(person(context, sbn, callerName), endOrDismiss)
            }
        }

        val notificationChannelId = channelId(decision.phase)
        val builder = Notification.Builder(context, notificationChannelId)
            .setSmallIcon(com.huimao.wechatnotifyevo.R.drawable.ic_stat_wechat)
            .setCategory(Notification.CATEGORY_CALL)
            .setStyle(style)
            .setContentTitle(if (decision.phase == WeChatCallPhase.INCOMING) "${callerName}来电" else callerName)
            .setContentText(text)
            .setContentIntent(source.fullScreenIntent ?: source.contentIntent)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(decision.phase == WeChatCallPhase.ONGOING)
            .setWhen(if (decision.phase == WeChatCallPhase.ONGOING) {
                ongoingSinceMillis?.takeIf { it > 0L }
                    ?: source.`when`.takeIf { it > 0L }
                    ?: sbn.postTime
            } else sbn.postTime)
            .setUsesChronometer(decision.phase == WeChatCallPhase.ONGOING)
            .setShowWhen(true)
        // Do not request USE_FULL_SCREEN_INTENT on behalf of WeChat. CallStyle still
        // receives system call ranking/heads-up treatment, while WeChat keeps the
        // authoritative lock-screen/full-screen entry point.
        val manager = context.getSystemService(NotificationManager::class.java) ?: run {
            Log.w(TAG, "SKIP noNotificationManager key=${sbn.key}")
            return false
        }
        val posted = runCatching {
            val built = builder.build()
            Log.w(TAG, "POST key=${sbn.key} id=$CALL_NOTIFICATION_ID phase=${decision.phase} channel=$notificationChannelId")
            WeChatCallForegroundService.publish(context, built)
        }.onFailure {
            Log.e(TAG, "POST_FAIL key=${sbn.key} error=${it.javaClass.simpleName}:${it.message}", it)
        }.getOrDefault(false)
        if (!posted) return false
        manager.cancel(DIAGNOSTIC_ID)
        Log.i(TAG, "Published ${decision.phase} CallStyle for key=${sbn.key}")
        return true
    }

    private fun publishDiagnostic(context: Context, key: String, error: Throwable) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val detail = buildString {
            append(error.javaClass.simpleName)
            append(": ")
            append(error.message.orEmpty())
            error.cause?.let { cause ->
                append(" | cause=")
                append(cause.javaClass.simpleName)
                append(": ")
                append(cause.message.orEmpty())
            }
        }.take(1000)
        runCatching {
            manager.notify(
                DIAGNOSTIC_ID,
                Notification.Builder(context, ONGOING_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_wechat)
                    .setContentTitle("CallStyle 转换失败")
                    .setContentText(detail)
                    .setStyle(Notification.BigTextStyle().bigText("key=$key\n$detail"))
                    .setOnlyAlertOnce(true)
                    .build(),
            )
        }
    }

    private fun proxyIntent(
        context: Context,
        sbn: StatusBarNotification,
        action: String,
        sourceContentIntent: PendingIntent?,
    ): PendingIntent {
        val intent = Intent(context, WeChatCallActionActivity::class.java).apply {
            this.action = action
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(WeChatCallProxyReceiver.EXTRA_NOTIFICATION_KEY, sbn.key)
            putExtra(WeChatCallActionActivity.EXTRA_SOURCE_CONTENT_INTENT, sourceContentIntent)
        }
        val requestCode = 31 * notificationId(sbn.key) + action.hashCode()
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun callerName(notification: Notification?): String {
        val extras = notification?.extras ?: return "微信联系人"
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        return extractCallerName(title, text)
    }

    private fun extractCallerName(title: String, text: String): String {
        val body = text.trim()
        val suffixes = listOf(
            "邀请你语音通话", "邀请你视频通话", "邀请您语音通话", "邀请您视频通话",
            "语音来电", "视频来电", "正在呼叫", "通话中",
        )
        suffixes.firstOrNull { body.endsWith(it) }?.let { suffix ->
            body.removeSuffix(suffix).trim().trimEnd('：', ':', '-', '—').trim()
                .takeIf { it.isNotBlank() }?.let { return it }
        }
        return title.trim()
            .takeUnless { it.isBlank() || it.equals("WeChat", true) || it == "微信" }
            ?: body.substringBefore("邀请你").substringBefore("邀请您").trim()
                .takeIf { it.isNotBlank() }
            ?: "微信联系人"
    }

    private fun person(context: Context, sbn: StatusBarNotification, fallbackName: String): Person {
        val source = sbn.notification
        val extras = source.extras
        val sourcePerson = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras?.getParcelable("android.callPerson", Person::class.java)
        } else {
            @Suppress("DEPRECATION") extras?.getParcelable("android.callPerson")
        }
        val builder = Person.Builder()
            .setName(sourcePerson?.name ?: fallbackName.ifBlank { "微信联系人" })
            .setImportant(true)

        val candidates = buildList {
            sourcePerson?.icon?.let { add("callPerson" to it) }
            source.getLargeIcon()?.let { add("largeIcon" to it) }
            extras?.iconOrBitmap(Notification.EXTRA_LARGE_ICON_BIG)?.let { add("largeIconBig" to it) }
            extras?.iconOrBitmap(Notification.EXTRA_LARGE_ICON)?.let { add("extraLargeIcon" to it) }
        }
        val selected = candidates.firstNotNullOfOrNull { (origin, icon) ->
            // Re-render foreign resource icons into a bitmap owned by this app so
            // SystemUI can resolve them after WeChat's temporary URI grants expire.
            val safe = AvatarIconProcessor.circularize(context, icon)
                ?: icon.takeUnless { Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && it.type == Icon.TYPE_RESOURCE }
            if (safe != null) {
                Log.w(TAG, "AVATAR source=$origin type=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) icon.type else -1} converted=${safe !== icon}")
                safe
            } else null
        } ?: cachedConversationAvatar(context, sbn.userId, builderName = sourcePerson?.name?.toString() ?: fallbackName)
        if (selected == null) Log.w(TAG, "AVATAR none") else builder.setIcon(selected)
        return builder.build()
    }

    private fun cachedConversationAvatar(context: Context, sourceUserId: Int, builderName: String): Icon? {
        val normalizedName = builderName.trim()
        if (normalizedName.isBlank() || normalizedName == "微信联系人") return null
        val currentUserId = CurrentUserScope.id()
        val normalizedUserId = UserIsolationPolicy.normalizeSourceUserId(sourceUserId, currentUserId)
        val match = ConversationStore.allForUser(normalizedUserId)
            .asSequence()
            .filter { it.title.trim() == normalizedName }
            .sortedByDescending { it.notificationPostTime }
            .firstOrNull { it.displayLargeIcon(Prefs.isCircularAvatarEnabled(context)) != null }
        if (match != null) {
            val icon = match.displayLargeIcon(Prefs.isCircularAvatarEnabled(context))
            if (icon != null) {
                val safe = AvatarIconProcessor.circularize(context, icon)
                    ?: icon.takeUnless { Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && it.type == Icon.TYPE_RESOURCE }
                if (safe != null) {
                    Log.w(TAG, "AVATAR source=conversationCache name=$normalizedName user=$normalizedUserId converted=${safe !== icon}")
                    return safe
                }
            }
        }
        val persisted = CallerAvatarCache.get(context, normalizedUserId, normalizedName)
        Log.w(TAG, "AVATAR source=${if (persisted != null) "diskCache" else "cacheMiss"} name=$normalizedName user=$normalizedUserId")
        return persisted
    }

    @Suppress("DEPRECATION")
    private fun android.os.Bundle.iconOrBitmap(key: String): Icon? {
        val value = get(key)
        return when (value) {
            is Icon -> value
            is Bitmap -> Icon.createWithBitmap(value)
            else -> null
        }
    }

    private fun channelId(phase: WeChatCallPhase): String = when (phase) {
        WeChatCallPhase.INCOMING -> INCOMING_CHANNEL_ID
        WeChatCallPhase.ONGOING -> ONGOING_CHANNEL_ID
    }

    private fun ensureChannel(context: Context, phase: WeChatCallPhase) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val id = channelId(phase)
        if (nm.getNotificationChannel(id) != null) return
        val incoming = phase == WeChatCallPhase.INCOMING
        nm.createNotificationChannel(NotificationChannel(
            id,
            if (incoming) CHANNEL_NAME else "$CHANNEL_NAME（通话中）",
            if (incoming) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = if (incoming) "微信语音和视频来电铃声" else "微信正在进行的通话状态"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
            if (incoming) {
                val ringtone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                if (ringtone != null) setSound(ringtone, AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build())
            } else {
                setSound(null, null)
            }
        })
    }

    @Suppress("DEPRECATION")
    private fun android.os.Bundle.pendingIntent(key: String): PendingIntent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelable(key, PendingIntent::class.java)
        } else {
            getParcelable(key)
        }
}
