package com.huimao.wechatnotifyevo

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast

/**
 * Handles actions on evolved notifications. All intents are explicit and
 * targeted at this receiver, so it stays non-exported in the manifest.
 *
 * Direct reply works by forwarding the typed text to WeChat's own reply
 * PendingIntent (taken from the original notification's car extender), the
 * same mechanism Nevolution's WeChat decorator used.
 */
class EvolutionActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_REPLY = "com.huimao.wechatnotifyevo.ACTION_REPLY"
        const val ACTION_SHIZUKU_REPLY = "com.huimao.wechatnotifyevo.ACTION_SHIZUKU_REPLY"
        const val ACTION_MARK_READ = "com.huimao.wechatnotifyevo.ACTION_MARK_READ"
        const val ACTION_DELETE = "com.huimao.wechatnotifyevo.ACTION_DELETE"
        const val EXTRA_NID = "nid"
        const val EXTRA_SOURCE_USER_ID = "source_user_id"
        const val EXTRA_REPLY_PI = "reply_pi"
        const val EXTRA_RESULT_KEY = "result_key"
        const val EXTRA_READ_PI = "read_pi"
        private const val TAG = "WeChatEvo"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val nid = intent.getIntExtra(EXTRA_NID, -1)
        val sourceUserId = intent.getIntExtra(EXTRA_SOURCE_USER_ID, -1)
        if (nid < 0 || sourceUserId != CurrentUserScope.id()) return
        val conv = ConversationStore.get(nid, sourceUserId)?.takeIf(CurrentUserScope::accepts)
        if (conv == null) {
            if (intent.action == ACTION_SHIZUKU_REPLY) {
                showToast(context, "该通知会话已失效，请等待新消息后再试")
            }
            return
        }
        when (intent.action) {
            ACTION_REPLY -> handleReply(context, intent, conv)
            ACTION_SHIZUKU_REPLY -> handleShizukuReply(context, intent, conv)
            ACTION_MARK_READ -> handleMarkRead(context, intent, conv)
            ACTION_DELETE -> handleDelete(context, conv)
        }
    }

    private fun handleShizukuReply(context: Context, intent: Intent, conv: Conversation) {
        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val input = results.getCharSequence(ShizukuReplyPolicy.REMOTE_INPUT_KEY)?.toString()
            ?.takeIf { it.isNotBlank() } ?: return
        val mainUser = conv.learnedMainUser?.takeIf { it.isNotBlank() } ?: run {
            WeChatListenerService.repostConversation(context, conv, silent = true)
            showToast(context, "该会话尚未完成直达学习，无法后台回复")
            return
        }
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        val nid = conv.nid
        val sourceUserId = conv.sourceUserId
        val expectedTitle = conv.title
        ShizukuReplyBridge.sendReplyAsync(
            context = appContext,
            mainUser = mainUser,
            expectedTitle = expectedTitle,
            messageText = input,
        ) { result ->
            try {
                val live = ConversationStore.get(nid, sourceUserId)
                    ?.takeIf(CurrentUserScope::accepts)
                if (result.ok) {
                    if (live === conv) {
                        conv.messages.add(ChatMessage(input, null, System.currentTimeMillis()))
                        WeChatListenerService.repostConversation(appContext, conv, silent = true)
                    }
                } else {
                    // Always repost silently so SystemUI clears the inline-reply spinner.
                    if (live === conv) {
                        WeChatListenerService.repostConversation(appContext, conv, silent = true)
                    }
                    showToast(appContext, "后台回复未发送：${result.detail}")
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun showToast(context: Context, message: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun handleReply(context: Context, intent: Intent, conv: Conversation) {
        val replyPi = intent.getParcelableExtra<PendingIntent>(EXTRA_REPLY_PI) ?: return
        if (!CurrentUserScope.accepts(conv.sourceUserId, replyPi)) return
        val nid = conv.nid
        val resultKey = intent.getStringExtra(EXTRA_RESULT_KEY) ?: return
        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val input = results.getCharSequence(resultKey)?.toString() ?: return
        // Forward the typed text to WeChat's own reply PendingIntent.
        val sendIntent = Intent().addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        replyPi.creatorPackage?.let { sendIntent.setPackage(it) }
        val forwardResults = Bundle().apply { putCharSequence(resultKey, input) }
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(resultKey).build()),
            sendIntent,
            forwardResults
        )
        try {
            replyPi.send(context, 0, sendIntent, { _, _, _, _, _ ->
                // Append the sent message as "self" and silently repost.
                val live = ConversationStore.get(nid, conv.sourceUserId)
                    ?.takeIf(CurrentUserScope::accepts)
                if (live === conv) {
                    conv.messages.add(
                        ChatMessage(input, null, System.currentTimeMillis())
                    )
                    WeChatListenerService.repostConversation(context, conv, silent = true)
                }
            }, null)
        } catch (e: PendingIntent.CanceledException) {
            Log.w(TAG, "Reply PendingIntent cancelled for nid=$nid")
        }
    }

    private fun handleMarkRead(context: Context, intent: Intent, conv: Conversation) {
        val nid = conv.nid
        val readPi = intent.getParcelableExtra<PendingIntent>(EXTRA_READ_PI)
        if (readPi != null && CurrentUserScope.accepts(conv.sourceUserId, readPi)) {
            val sendIntent = Intent().addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            readPi.creatorPackage?.let { sendIntent.setPackage(it) }
            try {
                readPi.send(context, 0, sendIntent)
            } catch (e: PendingIntent.CanceledException) {
                Log.w(TAG, "Read PendingIntent cancelled for nid=$nid")
            }
        }
        ConversationShortcuts.remove(context, nid, conv.sourceUserId)
        ConversationStore.remove(nid, conv.sourceUserId)
        WeChatListenerService.cancelEvolved(context, nid, conv.sourceUserId)
    }

    private fun handleDelete(context: Context, conv: Conversation) {
        val nid = conv.nid
        ConversationShortcuts.remove(context, nid, conv.sourceUserId)
        ConversationStore.remove(nid, conv.sourceUserId)
        WeChatListenerService.refreshSummaries(context, excludeIds = setOf(nid))
    }
}
