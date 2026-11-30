package com.huimao.wechatnotifyevo

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast

/** Visible, user-triggered trampoline for opening WeChat's call UI. */
class WeChatCallActionActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var sent = false
    private val forward = Runnable {
        if (!sent && hasWindowFocus()) {
            sent = true
            sendToWeChat()
        }
    }
    private val timeout = Runnable {
        if (!isFinishing) {
            Toast.makeText(this, "未能打开微信通话界面", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "正在打开微信通话…"
            textSize = 18f
            gravity = Gravity.CENTER
            setBackgroundColor(Color.WHITE)
            setTextColor(Color.BLACK)
        })
        handler.postDelayed(timeout, 5_000L)
    }

    override fun onResume() {
        super.onResume()
        handler.postDelayed(forward, 300L)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !sent) handler.postDelayed(forward, 300L)
        if (!hasFocus && sent) {
            handler.removeCallbacks(timeout)
            finish()
        }
    }

    override fun onPause() {
        super.onPause()
        if (sent) finish()
    }

    private fun sendToWeChat() {
        val pending = intent.pendingIntentExtra(EXTRA_SOURCE_CONTENT_INTENT)
        if (pending == null) {
            Log.w(TAG, "No source call PendingIntent")
            finish()
            return
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                pending.send(this, 0, null, null, null, null, options.toBundle())
            } else pending.send()
        }.onSuccess {
            Log.i(TAG, "WeChat call PendingIntent send returned")
        }.onFailure {
            Log.e(TAG, "Unable to open WeChat call UI: ${it.javaClass.simpleName}:${it.message}", it)
            Toast.makeText(this, "未能打开微信通话界面", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    @Suppress("DEPRECATION")
    private fun android.content.Intent.pendingIntentExtra(name: String): PendingIntent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(name, PendingIntent::class.java)
        } else getParcelableExtra(name)

    override fun onDestroy() {
        handler.removeCallbacks(forward)
        handler.removeCallbacks(timeout)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WNE.CallAction"
        const val EXTRA_SOURCE_CONTENT_INTENT = "source_content_intent"
    }
}
