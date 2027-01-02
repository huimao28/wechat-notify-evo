package com.huimao.wechatnotifyevo

import android.content.Context
import android.content.SharedPreferences

/** Simple SharedPreferences-backed settings for the app. */
object Prefs {
    private const val FILE = "wechat_notify_evo"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DYNAMIC_COLOR = "dynamic_color_enabled"
    private const val KEY_REPLY = "reply_enabled"
    private const val KEY_GROUP = "group_enabled"
    private const val KEY_ICON = "icon_choice"
    private const val KEY_CIRCULAR_AVATAR = "circular_avatar_compat"
    private const val KEY_ANDROID_AUTO_COMPAT_ACTIONS = "android_auto_compat_actions"
    private const val KEY_ANDROID_AUTO_COMPAT_MODE = "android_auto_compat_mode"
    private const val KEY_CALL_STYLE = "call_style_enabled"

    // Keep these legacy keys for upgrades and for the already-verified runtime path.
    private const val KEY_BUBBLE = "bubble_enabled"
    private const val KEY_AUTO_LEARN = "auto_learning_experiment"
    private const val KEY_LAUNCHER_CONTROL = "launcher_control"
    private const val KEY_DIRECT_CHAT = "bubble_direct_chat_enabled"
    private const val KEY_DIRECT_CHAT_MIGRATED = "bubble_direct_chat_migrated_v1"

    const val ICON_DEFAULT = "default"
    const val ICON_WECHAT = "wechat"
    const val ICON_CUSTOM = "custom"

    internal fun store(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun prefs(context: Context) = store(context)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, true)
    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, value).apply()
    }

    /** Monet dynamic color, off by default (brand palette + gradient). */
    fun isDynamicColorEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_DYNAMIC_COLOR, false)
    fun setDynamicColorEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_DYNAMIC_COLOR, value).apply()
    }

    fun isReplyEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_REPLY, true)
    fun setReplyEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_REPLY, value).apply()
    }

    private const val KEY_SHIZUKU_REPLY = "shizuku_inline_reply_enabled"

    fun isShizukuReplyEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHIZUKU_REPLY, false)

    fun setShizukuReplyEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHIZUKU_REPLY, value).apply()
    }

    fun isCallStyleEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_CALL_STYLE, true)
    fun setCallStyleEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_CALL_STYLE, value).apply()
        if (!value) WeChatCallNotificationBridge.cancelAll(context)
    }

    const val ANDROID_AUTO_MODE_AUTO = "auto"
    const val ANDROID_AUTO_MODE_ON = "on"
    const val ANDROID_AUTO_MODE_OFF = "off"

    fun androidAutoCompatMode(context: Context): String =
        prefs(context).getString(KEY_ANDROID_AUTO_COMPAT_MODE, ANDROID_AUTO_MODE_AUTO)
            ?.takeIf { it == ANDROID_AUTO_MODE_AUTO || it == ANDROID_AUTO_MODE_ON || it == ANDROID_AUTO_MODE_OFF }
            ?: ANDROID_AUTO_MODE_AUTO

    fun setAndroidAutoCompatMode(context: Context, mode: String) {
        require(mode == ANDROID_AUTO_MODE_AUTO || mode == ANDROID_AUTO_MODE_ON || mode == ANDROID_AUTO_MODE_OFF)
        val editor = prefs(context).edit().putString(KEY_ANDROID_AUTO_COMPAT_MODE, mode)
        when (mode) {
            ANDROID_AUTO_MODE_ON -> editor.putBoolean(KEY_ANDROID_AUTO_COMPAT_ACTIONS, true)
            ANDROID_AUTO_MODE_OFF -> editor.putBoolean(KEY_ANDROID_AUTO_COMPAT_ACTIONS, false)
        }
        editor.apply()
    }

    fun isAndroidAutoCompatActionsEnabled(context: Context): Boolean = when (androidAutoCompatMode(context)) {
        ANDROID_AUTO_MODE_ON -> true
        ANDROID_AUTO_MODE_OFF -> false
        else -> prefs(context).getBoolean(KEY_ANDROID_AUTO_COMPAT_ACTIONS, false)
    }

    /** Internal effective value written only by automatic CarConnection updates. */
    fun setAndroidAutoCompatAutoEffective(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ANDROID_AUTO_COMPAT_ACTIONS, value).apply()
    }

    fun isGroupEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_GROUP, true)
    fun setGroupEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_GROUP, value).apply()
    }

    /** Normalize old independent switches once without touching unrelated settings. */
    @Synchronized
    private fun migrateDirectChatIfNeeded(prefs: SharedPreferences): Boolean {
        if (prefs.getBoolean(KEY_DIRECT_CHAT_MIGRATED, false)) {
            return prefs.getBoolean(KEY_DIRECT_CHAT, false)
        }
        val migrated = DirectChatModePolicy.migrate(
            DirectChatFlags(
                bubble = prefs.getBoolean(KEY_BUBBLE, true),
                autoLearn = prefs.getBoolean(KEY_AUTO_LEARN, false),
                launcherControl = prefs.getBoolean(KEY_LAUNCHER_CONTROL, false),
            )
        ).enabled
        writeLinkedFlags(prefs, migrated, markMigrated = true)
        return migrated
    }

    private fun writeLinkedFlags(
        prefs: SharedPreferences,
        enabled: Boolean,
        markMigrated: Boolean = true,
    ) {
        // One SharedPreferences commit publishes the master and all compatibility
        // keys together, so readers cannot be left with a persisted mixed state.
        prefs.edit()
            .putBoolean(KEY_DIRECT_CHAT, enabled)
            .putBoolean(KEY_BUBBLE, enabled)
            .putBoolean(KEY_AUTO_LEARN, enabled)
            .putBoolean(KEY_LAUNCHER_CONTROL, enabled)
            .putBoolean(KEY_DIRECT_CHAT_MIGRATED, markMigrated)
            .commit()
    }

    fun isDirectChatEnabled(context: Context): Boolean = migrateDirectChatIfNeeded(prefs(context))

    @Synchronized
    fun setDirectChatEnabled(context: Context, enabled: Boolean) {
        writeLinkedFlags(prefs(context), enabled)
    }

    // Compatibility accessors: all three now represent the one public setting.
    fun isBubbleEnabled(context: Context): Boolean = isDirectChatEnabled(context)
    fun isLauncherControlEnabled(context: Context): Boolean = isDirectChatEnabled(context)
    fun isAutoLearningEnabled(context: Context): Boolean = isDirectChatEnabled(context)
    fun setBubbleEnabled(context: Context, value: Boolean) = setDirectChatEnabled(context, value)
    fun setLauncherControlEnabled(context: Context, value: Boolean) = setDirectChatEnabled(context, value)
    fun setAutoLearningEnabled(context: Context, value: Boolean) = setDirectChatEnabled(context, value)

    fun iconChoice(context: Context): String =
        prefs(context).getString(KEY_ICON, ICON_WECHAT) ?: ICON_WECHAT

    fun setIconChoice(context: Context, value: String) {
        prefs(context).edit().putString(KEY_ICON, value).apply()
    }

    fun isCircularAvatarEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CIRCULAR_AVATAR, CircularAvatarPolicy.DEFAULT_ENABLED)

    fun setCircularAvatarEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_CIRCULAR_AVATAR, value).apply()
    }

    fun isKeepAliveEnabled(context: Context): Boolean =
        KeepAlivePreferencePolicy.read { key, default ->
            prefs(context).getBoolean(key, default)
        }

    fun setKeepAliveEnabled(context: Context, value: Boolean) {
        // This setting controls a running service, so publish it synchronously
        // before start/stop to close races with service creation and restart.
        prefs(context).edit().putBoolean(KeepAlivePreferencePolicy.KEY, value).commit()
    }

    private const val KEY_AUTO_CHECK_UPDATE = "auto_check_update"
    private const val KEY_UPDATE_CHANNEL = "update_channel"
    private const val KEY_UPDATE_ENDPOINT = "update_endpoint"

    fun isAutoCheckUpdateEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_CHECK_UPDATE, true)

    fun setAutoCheckUpdateEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CHECK_UPDATE, value).apply()
    }

    fun updateChannel(context: Context, defaultVersionName: String = ""): AppUpdateChannel =
        AppUpdateChannel.of(prefs(context).getString(KEY_UPDATE_CHANNEL, null), defaultVersionName)

    fun setUpdateChannel(context: Context, channel: AppUpdateChannel) {
        prefs(context).edit().putString(KEY_UPDATE_CHANNEL, channel.value).apply()
    }

    fun updateEndpoint(context: Context): AppUpdateEndpoint =
        AppUpdateEndpoint.of(prefs(context).getString(KEY_UPDATE_ENDPOINT, null))

    fun setUpdateEndpoint(context: Context, endpoint: AppUpdateEndpoint) {
        prefs(context).edit().putString(KEY_UPDATE_ENDPOINT, endpoint.value).apply()
    }

    private const val KEY_ANALYTICS_ENABLED = "anonymous_analytics_enabled"
    private const val KEY_TELEMETRY_CLIENT_ID = "telemetry_client_id"
    private const val KEY_TELEMETRY_LAST_NOTIFY_MS = "telemetry_last_notify_ms"

    fun isAnalyticsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ANALYTICS_ENABLED, true)

    fun setAnalyticsEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ANALYTICS_ENABLED, value).apply()
    }

    /** Lazily generates and persists a random UUID without reading any hardware/device ID. */
    @Synchronized
    fun getOrCreateTelemetryClientId(context: Context): String {
        val store = prefs(context)
        val existing = store.getString(KEY_TELEMETRY_CLIENT_ID, null)?.trim()
        if (!existing.isNullOrEmpty()) return existing
        val created = java.util.UUID.randomUUID().toString()
        store.edit().putString(KEY_TELEMETRY_CLIENT_ID, created).apply()
        return created
    }

    fun lastTelemetryNotificationSentAtMs(context: Context): Long =
        prefs(context).getLong(KEY_TELEMETRY_LAST_NOTIFY_MS, 0L)

    fun setLastTelemetryNotificationSentAtMs(context: Context, timestampMs: Long) {
        prefs(context).edit().putLong(KEY_TELEMETRY_LAST_NOTIFY_MS, timestampMs).apply()
    }
}
