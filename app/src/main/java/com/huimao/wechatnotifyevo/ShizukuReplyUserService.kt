package com.huimao.wechatnotifyevo

import android.app.UiAutomation
import android.content.Context
import android.content.ContextWrapper
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.SparseArray
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.Keep
import org.lsposed.hiddenapibypass.HiddenApiBypass
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's remote shell process (UID 2000).
 * Creates a short-lived invisible trusted VirtualDisplay, launches WeChat's learned
 * direct-chat LauncherUI onto that display, verifies the chat title strictly via
 * UiAutomation (with FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES), fills text via
 * ACTION_SET_TEXT, taps Send, and tears down the virtual display without touching Display 0.
 *
 * Never logs message content, Main_User, or conversation titles.
 */
@Keep
class ShizukuReplyUserService : IShizukuReplyService.Stub {

    private val baseContext: Context?

    @Keep
    constructor() {
        baseContext = null
        ensureHiddenApiBypass()
    }

    @Keep
    constructor(context: Context) {
        baseContext = context
        ensureHiddenApiBypass()
    }

    override fun getUid(): Int = Process.myUid()

    override fun destroy() {
        exitProcess(0)
    }

    override fun probeVirtualDisplay(): String {
        val uid = Process.myUid()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ShizukuReplyPolicy.encodeError("UNSUPPORTED_SDK", "需要 Android 11+ (当前 API ${Build.VERSION.SDK_INT})")
        }
        val shellContext = resolveShellContext()
            ?: return ShizukuReplyPolicy.encodeError("NO_CONTEXT", "无法获取 shell Context (uid=$uid)")

        var imageReader: ImageReader? = null
        var virtualDisplay: VirtualDisplay? = null
        var uiSession: UiAutomationSession? = null
        return try {
            imageReader = ImageReader.newInstance(
                ShizukuReplyPolicy.DISPLAY_WIDTH,
                ShizukuReplyPolicy.DISPLAY_HEIGHT,
                PixelFormat.RGBA_8888,
                2,
            )
            val created = createInvisibleVirtualDisplay(shellContext, imageReader)
            virtualDisplay = created.display
            val displayId = virtualDisplay.display.displayId
            val displayFlags = virtualDisplay.display.flags
            val isTrusted = (displayFlags and FLAG_DISPLAY_TRUSTED) != 0

            uiSession = connectUiAutomation(shellContext)
            val allDisplays = uiSession.windowsOnAllDisplays()
            val displayCount = allDisplays.size()

            ShizukuReplyPolicy.encodeOk(
                "uid=$uid, displayId=$displayId, trusted=$isTrusted, reqFlags=0x${created.usedFlags.toString(16)}, a11yDisplays=$displayCount"
            )
        } catch (t: Throwable) {
            Log.w(TAG, "probeVirtualDisplay failed: ${t.javaClass.simpleName}: ${t.message}")
            ShizukuReplyPolicy.encodeError(
                t.javaClass.simpleName,
                t.message ?: "虚拟屏探测失败",
            )
        } finally {
            uiSession?.closeQuietly()
            runCatching { virtualDisplay?.release() }
            runCatching { imageReader?.close() }
        }
    }

    override fun sendWeChatReply(
        mainUser: String?,
        expectedTitle: String?,
        messageText: String?,
        timeoutMs: Long,
    ): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ShizukuReplyPolicy.encodeError("UNSUPPORTED_SDK", "需要 Android 11+")
        }
        val targetUser = mainUser?.trim().orEmpty()
        val targetTitle = expectedTitle?.trim().orEmpty()
        val textToSend = messageText.orEmpty()
        if (targetUser.isEmpty() || targetTitle.isEmpty() || textToSend.isBlank()) {
            return ShizukuReplyPolicy.encodeError("INVALID_ARGS", "会话标识、标题或回复内容为空")
        }

        val shellContext = resolveShellContext()
            ?: return ShizukuReplyPolicy.encodeError("NO_CONTEXT", "无法获取 shell Context")

        val effectiveTimeout = timeoutMs.coerceIn(2_500L, 12_000L)
        var imageReader: ImageReader? = null
        var virtualDisplay: VirtualDisplay? = null
        var uiSession: UiAutomationSession? = null

        return try {
            uiSession = connectUiAutomation(shellContext)

            // Guardrail: never yank WeChat's single Task away if the user is actively viewing WeChat on Display 0.
            if (isWeChatForegroundOnMainDisplay(uiSession)) {
                return ShizukuReplyPolicy.encodeError(
                    "WECHAT_IN_FOREGROUND",
                    "微信当前正在前台显示，为避免打断已取消后台回复",
                )
            }

            imageReader = ImageReader.newInstance(
                ShizukuReplyPolicy.DISPLAY_WIDTH,
                ShizukuReplyPolicy.DISPLAY_HEIGHT,
                PixelFormat.RGBA_8888,
                2,
            )
            val created = createInvisibleVirtualDisplay(shellContext, imageReader)
            virtualDisplay = created.display
            val displayId = virtualDisplay.display.displayId

            val launchResult = launchWeChatOnDisplay(displayId, targetUser)
            if (!launchResult.ok) {
                return ShizukuReplyPolicy.encodeError("LAUNCH_FAILED", launchResult.detail)
            }

            executeReplyStateMachine(
                uiSession = uiSession,
                displayId = displayId,
                expectedTitle = targetTitle,
                messageText = textToSend,
                timeoutMs = effectiveTimeout,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "sendWeChatReply failed: ${t.javaClass.simpleName}: ${t.message}")
            ShizukuReplyPolicy.encodeError(
                t.javaClass.simpleName,
                t.message ?: "后台回复异常",
            )
        } finally {
            uiSession?.closeQuietly()
            runCatching { virtualDisplay?.release() }
            runCatching { imageReader?.close() }
        }
    }

    private fun executeReplyStateMachine(
        uiSession: UiAutomationSession,
        displayId: Int,
        expectedTitle: String,
        messageText: String,
        timeoutMs: Long,
    ): String {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        var keyboardToggleClicked = false
        var textFilled = false
        var sawWeChatWindow = false
        var titleMatchedOnce = false

        while (SystemClock.elapsedRealtime() < deadline) {
            uiSession.clearCacheQuietly()
            val windows = uiSession.windowsForDisplay(displayId)
            val wechatRoots = windows
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { it.root }
                .filter { it.packageName?.toString() == WECHAT_PACKAGE }

            if (wechatRoots.isEmpty()) {
                SystemClock.sleep(POLL_INTERVAL_MS)
                continue
            }
            sawWeChatWindow = true

            val rawNodes = ArrayList<AccessibilityNodeInfo>(128)
            val snapshots = ArrayList<ShizukuReplyPolicy.NodeSnapshot>(128)
            for (root in wechatRoots) {
                collectNodes(root, rawNodes, snapshots)
            }

            val titleMatches = ShizukuReplyPolicy.hasMatchingChatTitle(
                nodes = snapshots,
                expectedTitle = expectedTitle,
                displayHeight = ShizukuReplyPolicy.DISPLAY_HEIGHT,
            )
            if (!titleMatches) {
                SystemClock.sleep(POLL_INTERVAL_MS)
                continue
            }
            titleMatchedOnce = true

            val inputIdx = ShizukuReplyPolicy.findMessageInputIndex(
                nodes = snapshots,
                displayHeight = ShizukuReplyPolicy.DISPLAY_HEIGHT,
            )
            if (inputIdx == null) {
                if (!keyboardToggleClicked) {
                    val switchIdx = ShizukuReplyPolicy.findKeyboardSwitchIndex(
                        nodes = snapshots,
                        displayHeight = ShizukuReplyPolicy.DISPLAY_HEIGHT,
                    )
                    if (switchIdx != null) {
                        clickNodeOrParent(rawNodes[switchIdx])
                        keyboardToggleClicked = true
                    }
                }
                SystemClock.sleep(POLL_INTERVAL_MS)
                continue
            }

            if (!textFilled) {
                val inputNode = rawNodes[inputIdx]
                val args = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        messageText,
                    )
                }
                val filled = inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (!filled) {
                    SystemClock.sleep(POLL_INTERVAL_MS)
                    continue
                }
                textFilled = true
                // Wait briefly for WeChat to switch '+' into the green Send button.
                SystemClock.sleep(POST_FILL_SETTLE_MS)
                continue
            }

            val sendIdx = ShizukuReplyPolicy.findSendButtonIndex(
                nodes = snapshots,
                displayWidth = ShizukuReplyPolicy.DISPLAY_WIDTH,
                displayHeight = ShizukuReplyPolicy.DISPLAY_HEIGHT,
            )
            if (sendIdx != null) {
                val clicked = clickNodeOrParent(rawNodes[sendIdx])
                if (clicked) {
                    SystemClock.sleep(POST_SEND_WAIT_MS)
                    return ShizukuReplyPolicy.encodeOk("sent_on_display=$displayId")
                }
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }

        return when {
            !sawWeChatWindow -> ShizukuReplyPolicy.encodeError(
                "NO_WECHAT_WINDOW",
                "虚拟屏未出现微信窗口（可能被系统强制切回主屏或权限受限）",
            )
            !titleMatchedOnce -> ShizukuReplyPolicy.encodeError(
                "TITLE_MISMATCH",
                "未匹配到目标会话标题，为防止发错人已安全中止",
            )
            !textFilled -> ShizukuReplyPolicy.encodeError(
                "NO_INPUT_BOX",
                "未找到聊天输入框（可能处于语音/异常状态）",
            )
            else -> ShizukuReplyPolicy.encodeError(
                "NO_SEND_BUTTON",
                "已填文本但未找到发送按钮",
            )
        }
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo?,
        rawOut: MutableList<AccessibilityNodeInfo>,
        snapOut: MutableList<ShizukuReplyPolicy.NodeSnapshot>,
    ) {
        if (node == null || rawOut.size >= MAX_NODES_PER_TICK) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val idx = rawOut.size
        rawOut.add(node)
        snapOut.add(
            ShizukuReplyPolicy.NodeSnapshot(
                index = idx,
                className = node.className?.toString().orEmpty(),
                text = node.text?.toString(),
                contentDescription = node.contentDescription?.toString(),
                editable = node.isEditable,
                clickable = node.isClickable,
                visibleToUser = node.isVisibleToUser,
                left = rect.left,
                top = rect.top,
                right = rect.right,
                bottom = rect.bottom,
            )
        )
        val childCount = node.childCount
        for (i in 0 until childCount) {
            collectNodes(node.getChild(i), rawOut, snapOut)
        }
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 4) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            cur = cur.parent
            depth++
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun isWeChatForegroundOnMainDisplay(uiSession: UiAutomationSession): Boolean {
        uiSession.clearCacheQuietly()
        val mainWindows = uiSession.windowsForDisplay(0)
        return mainWindows.any { window ->
            window.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                window.root?.packageName?.toString() == WECHAT_PACKAGE
        }
    }

    private data class LaunchResult(val ok: Boolean, val detail: String)

    private fun launchWeChatOnDisplay(displayId: Int, mainUser: String): LaunchResult {
        // Use ProcessBuilder argument array directly (no shell string parsing) so mainUser cannot inject commands.
        val cmd = listOf(
            "am",
            "start",
            "--display",
            displayId.toString(),
            "-a",
            "android.intent.action.MAIN",
            "-c",
            "android.intent.category.LAUNCHER",
            "-n",
            "$WECHAT_PACKAGE/$WECHAT_LAUNCHER_CLASS",
            "--es",
            "Main_User",
            mainUser,
            "--ez",
            "Intro_Is_Muti_Talker",
            "false",
            "-f",
            "0x34000000",
        )
        return try {
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val output = proc.inputStream.bufferedReader().use { it.readText().trim() }
            val code = proc.waitFor()
            if (code == 0 && !output.contains("Error:", ignoreCase = true) &&
                !output.contains("SecurityException", ignoreCase = true)
            ) {
                LaunchResult(true, "am_ok")
            } else {
                LaunchResult(false, "am exit=$code: ${output.take(180)}")
            }
        } catch (t: Throwable) {
            LaunchResult(false, "${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private data class CreatedVirtualDisplay(val display: VirtualDisplay, val usedFlags: Int)

    private fun createInvisibleVirtualDisplay(
        shellContext: Context,
        imageReader: ImageReader,
    ): CreatedVirtualDisplay {
        val ctor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
        ctor.isAccessible = true
        val dm = ctor.newInstance(shellContext)
        var lastError: Throwable? = null
        for (flags in ShizukuReplyPolicy.virtualDisplayFlagCandidates(Build.VERSION.SDK_INT)) {
            try {
                val vd = dm.createVirtualDisplay(
                    VIRTUAL_DISPLAY_NAME,
                    ShizukuReplyPolicy.DISPLAY_WIDTH,
                    ShizukuReplyPolicy.DISPLAY_HEIGHT,
                    ShizukuReplyPolicy.DISPLAY_DPI,
                    imageReader.surface,
                    flags,
                )
                if (vd != null) return CreatedVirtualDisplay(vd, flags)
            } catch (t: Throwable) {
                lastError = t
                Log.w(TAG, "createVirtualDisplay flags=0x${flags.toString(16)} failed: ${t.message}")
            }
        }
        throw lastError ?: IllegalStateException("createVirtualDisplay returned null")
    }

    private fun resolveShellContext(): Context? {
        val root = baseContext ?: obtainSystemContext() ?: return null
        val pkgContext = runCatching {
            root.createPackageContext(SHELL_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
        }.getOrNull()
        return ShellContextWrapper(pkgContext ?: root)
    }

    private fun obtainSystemContext(): Context? = runCatching {
        val atClass = Class.forName("android.app.ActivityThread")
        val current = atClass.getMethod("currentActivityThread").invoke(null)
            ?: atClass.getMethod("systemMain").invoke(null)
        atClass.getMethod("getSystemContext").invoke(current) as? Context
    }.getOrNull()

    private class ShellContextWrapper(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = SHELL_PACKAGE
        override fun getOpPackageName(): String = SHELL_PACKAGE
        override fun getApplicationContext(): Context = this
    }

    private class UiAutomationSession(
        private val thread: HandlerThread,
        private val uiAutomation: UiAutomation,
    ) {
        fun clearCacheQuietly() {
            runCatching {
                uiAutomation.javaClass.getMethod("clearCache").invoke(uiAutomation)
            }
        }

        fun windowsOnAllDisplays(): SparseArray<MutableList<AccessibilityWindowInfo>> {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                uiAutomation.windowsOnAllDisplays
            } else {
                SparseArray<MutableList<AccessibilityWindowInfo>>().apply {
                    put(0, uiAutomation.windows.toMutableList())
                }
            }
        }

        fun windowsForDisplay(displayId: Int): List<AccessibilityWindowInfo> =
            windowsOnAllDisplays().get(displayId).orEmpty()

        fun closeQuietly() {
            runCatching {
                uiAutomation.javaClass.getMethod("disconnect").invoke(uiAutomation)
            }
            runCatching { thread.quitSafely() }
        }
    }

    private fun connectUiAutomation(shellContext: Context): UiAutomationSession {
        val thread = HandlerThread("WneShizukuUiAuto").apply { start() }
        try {
            val connClass = Class.forName("android.app.UiAutomationConnection")
            val iConnClass = Class.forName("android.app.IUiAutomationConnection")
            val connection = connClass.getDeclaredConstructor().newInstance()

            val uiAutomation = instantiateUiAutomation(shellContext, thread.looper, iConnClass, connection)
            // Always pass FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES so we never disable TalkBack or user services.
            val connected = runCatching {
                val m = UiAutomation::class.java.getMethod("connect", Int::class.javaPrimitiveType)
                m.invoke(uiAutomation, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                true
            }.getOrElse {
                val m = UiAutomation::class.java.getMethod("connect")
                m.invoke(uiAutomation)
                true
            }
            if (!connected) throw IllegalStateException("UiAutomation connect failed")

            runCatching {
                val info = uiAutomation.serviceInfo
                if (info != null) {
                    info.flags = info.flags or
                        android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                        android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                    uiAutomation.serviceInfo = info
                }
            }
            return UiAutomationSession(thread, uiAutomation)
        } catch (t: Throwable) {
            runCatching { thread.quitSafely() }
            throw t
        }
    }

    private fun instantiateUiAutomation(
        context: Context,
        looper: Looper,
        iConnClass: Class<*>,
        connection: Any,
    ): UiAutomation {
        runCatching {
            val ctor = UiAutomation::class.java.getDeclaredConstructor(Looper::class.java, iConnClass)
            ctor.isAccessible = true
            return ctor.newInstance(looper, connection)
        }
        val ctor = UiAutomation::class.java.getDeclaredConstructor(Context::class.java, iConnClass)
        ctor.isAccessible = true
        return ctor.newInstance(context, connection)
    }

    companion object {
        private const val TAG = "WNE.ShizukuSvc"
        private const val SHELL_PACKAGE = "com.android.shell"
        private const val WECHAT_PACKAGE = "com.tencent.mm"
        private const val WECHAT_LAUNCHER_CLASS = "com.tencent.mm.ui.LauncherUI"
        private const val VIRTUAL_DISPLAY_NAME = "wne_bg_reply"
        private const val FLAG_DISPLAY_TRUSTED = 1 shl 7 // Display.FLAG_TRUSTED
        private const val POLL_INTERVAL_MS = 120L
        private const val POST_FILL_SETTLE_MS = 180L
        private const val POST_SEND_WAIT_MS = 450L
        private const val MAX_NODES_PER_TICK = 400

        private fun ensureHiddenApiBypass() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
            }
        }
    }
}
