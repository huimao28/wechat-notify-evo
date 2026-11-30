package com.huimao.wechatnotifyevo

import android.content.Context
import android.content.SharedPreferences

/** Simple SharedPreferences-backed settings for the app. */
object Prefs {
    private const val FILE = "wechat_notify_evo"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_REPLY = "reply_enabled"
    private const val KEY_GROUP = "group_enabled"
    private const val KEY_ICON = "icon_choice"
    private const val KEY_CIRCULAR_AVATAR = "circular_avatar_compat"
    private const val KEY_ANDROID_AUTO_COMPAT_ACTIONS = "android_auto_compat_actions"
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

    fun isReplyEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_REPLY, true)
    fun setReplyEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_REPLY, value).apply()
    }

    fun isCallStyleEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_CALL_STYLE, true)
    fun setCallStyleEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_CALL_STYLE, value).apply()
        if (!value) WeChatCallNotificationBridge.cancelAll(context)
    }

    fun isAndroidAutoCompatActionsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ANDROID_AUTO_COMPAT_ACTIONS, false)

    fun setAndroidAutoCompatActionsEnabled(context: Context, value: Boolean) {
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
}
