package com.huimao.wechatnotifyevo

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log

/** Hosts the mirrored CallStyle as a foreground-service notification. */
class WeChatCallForegroundService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = pendingNotification
        if (notification == null) {
            Log.w(TAG, "STOP no pending CallStyle")
            stopSelf()
            return START_NOT_STICKY
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    WeChatCallNotificationBridge.CALL_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(WeChatCallNotificationBridge.CALL_NOTIFICATION_ID, notification)
            }
            Log.w(TAG, "STARTED CallStyle foreground notification")
            START_NOT_STICKY
        } catch (error: RuntimeException) {
            Log.e(TAG, "START_FAIL ${error.javaClass.simpleName}:${error.message}", error)
            stopSelf()
            START_NOT_STICKY
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WNE.CallForeground"
        @Volatile private var pendingNotification: Notification? = null

        fun publish(context: Context, notification: Notification): Boolean {
            pendingNotification = notification
            return try {
                val intent = Intent(context, WeChatCallForegroundService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                Log.w(TAG, "REQUESTED CallStyle foreground service")
                true
            } catch (error: ForegroundServiceStartNotAllowedException) {
                Log.e(TAG, "REQUEST_REJECTED ${error.message}", error)
                false
            } catch (error: RuntimeException) {
                Log.e(TAG, "REQUEST_FAIL ${error.javaClass.simpleName}:${error.message}", error)
                false
            }
        }

        fun stop(context: Context) {
            pendingNotification = null
            runCatching { context.stopService(Intent(context, WeChatCallForegroundService::class.java)) }
                .onFailure { Log.w(TAG, "STOP_FAIL ${it.javaClass.simpleName}:${it.message}") }
        }
    }
}
