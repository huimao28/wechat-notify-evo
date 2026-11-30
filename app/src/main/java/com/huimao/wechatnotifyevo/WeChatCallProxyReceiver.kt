package com.huimao.wechatnotifyevo

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

/** Opens WeChat's authoritative call UI when no real call action is exposed. */
class WeChatCallProxyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(EXTRA_NOTIFICATION_KEY) ?: return
        when (intent.action) {
            ACTION_OPEN_WECHAT_CALL, ACTION_DISMISS_MIRROR -> {
                val source = intent.pendingIntentExtra(EXTRA_SOURCE_CONTENT_INTENT)
                val opened = source?.let { sendSourceIntent(context, it) } ?: false
                Log.i(TAG, "Proxy action=${intent.action} opened WeChat call UI=$opened key=$key")
                // Keep the mirror alive. These fallback controls only navigate to
                // WeChat; they do not prove that the call was answered or ended.
            }
        }
    }

    private fun sendSourceIntent(context: Context, pending: PendingIntent): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = android.app.ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                pending.send(context, 0, null, null, null, null, options.toBundle())
            } else {
                pending.send()
            }
            true
        }.onFailure {
            Log.e(TAG, "Unable to open WeChat call UI: ${it.javaClass.simpleName}:${it.message}", it)
        }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun Intent.pendingIntentExtra(name: String): PendingIntent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(name, PendingIntent::class.java)
        } else {
            getParcelableExtra(name)
        }

    companion object {
        private const val TAG = "WNE.CallStyle"
        const val ACTION_OPEN_WECHAT_CALL = "com.huimao.wechatnotifyevo.ACTION_OPEN_WECHAT_CALL"
        const val ACTION_DISMISS_MIRROR = "com.huimao.wechatnotifyevo.ACTION_DISMISS_CALL_MIRROR"
        const val EXTRA_NOTIFICATION_KEY = "notification_key"
        const val EXTRA_SOURCE_CONTENT_INTENT = "source_content_intent"
    }
}
