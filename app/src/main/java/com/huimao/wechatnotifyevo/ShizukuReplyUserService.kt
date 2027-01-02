package com.huimao.wechatnotifyevo

import android.app.ActivityOptions
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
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
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.Keep
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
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
    private val uiLock = Any()
    @Volatile
    private var sharedUiSession: UiAutomationSession? = null
    private val cleanupExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "wne-shizuku-cleanup").apply { isDaemon = true }
    }
    @Volatile
    private var pendingCleanup: Future<*>? = null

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
        invalidateSharedUiSession()
        exitProcess(0)
    }

    private fun awaitPendingCleanup() {
        val future = pendingCleanup ?: return
        runCatching { future.get(2_500L, TimeUnit.MILLISECONDS) }
        pendingCleanup = null
    }

    private fun getOrConnectUiAutomation(shellContext: Context): UiAutomationSession {
        synchronized(uiLock) {
            sharedUiSession?.takeIf { it.isAlive() }?.let { return it }
            sharedUiSession?.closeQuietly()
            sharedUiSession = null
            val fresh = connectUiAutomation(shellContext)
            sharedUiSession = fresh
            return fresh
        }
    }

    private fun invalidateSharedUiSession() {
        synchronized(uiLock) {
            sharedUiSession?.closeQuietly()
            sharedUiSession = null
        }
    }

    override fun probeVirtualDisplay(): String {
        val uid = Process.myUid()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ShizukuReplyPolicy.encodeError("UNSUPPORTED_SDK", "需要 Android 11+ (当前 API ${Build.VERSION.SDK_INT})")
        }
        awaitPendingCleanup()
        val shellContext = resolveShellContext()
            ?: return ShizukuReplyPolicy.encodeError("NO_CONTEXT", "无法获取 shell Context (uid=$uid)")

        var imageReader: ImageReader? = null
        var virtualDisplay: VirtualDisplay? = null
        return try {
            val dm = instantiateDisplayManager(shellContext)
            val spec = resolveTargetDisplaySpec(dm)
            imageReader = ImageReader.newInstance(
                spec.width,
                spec.height,
                PixelFormat.RGBA_8888,
                2,
            )
            val created = createInvisibleVirtualDisplay(dm, spec, imageReader)
            virtualDisplay = created.display
            val displayId = virtualDisplay.display.displayId
            val displayFlags = virtualDisplay.display.flags
            val isTrusted = (displayFlags and FLAG_DISPLAY_TRUSTED) != 0

            val uiSession = getOrConnectUiAutomation(shellContext)
            val allDisplays = uiSession.windowsOnAllDisplays()
            val displayCount = allDisplays.size()

            ShizukuReplyPolicy.encodeOk(
                "uid=$uid, displayId=$displayId(${spec.width}x${spec.height}@${spec.dpi}), trusted=$isTrusted, reqFlags=0x${created.usedFlags.toString(16)}, a11yDisplays=$displayCount"
            )
        } catch (t: Throwable) {
            if (t is IllegalStateException && t.message?.contains("not connected", ignoreCase = true) == true) {
                invalidateSharedUiSession()
            }
            Log.w(TAG, "probeVirtualDisplay failed: ${t.javaClass.simpleName}: ${t.message}")
            ShizukuReplyPolicy.encodeError(
                t.javaClass.simpleName,
                t.message ?: "虚拟屏探测失败",
            )
        } finally {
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

        val callStartedAt = SystemClock.elapsedRealtime()
        awaitPendingCleanup()
        val shellContext = resolveShellContext()
            ?: return ShizukuReplyPolicy.encodeError("NO_CONTEXT", "无法获取 shell Context")

        val effectiveTimeout = timeoutMs.coerceIn(2_500L, 12_000L)
        var imageReader: ImageReader? = null
        var virtualDisplay: VirtualDisplay? = null
        var cleanupHandedOff = false

        return try {
            val uiSession = getOrConnectUiAutomation(shellContext)

            // Guardrail: never yank WeChat's single Task away if the user is actively viewing WeChat on Display 0.
            if (isWeChatForegroundOnMainDisplay(uiSession)) {
                return ShizukuReplyPolicy.encodeError(
                    "WECHAT_IN_FOREGROUND",
                    "微信当前正在前台显示，为避免打断已取消后台回复",
                )
            }

            val dm = instantiateDisplayManager(shellContext)
            val spec = resolveTargetDisplaySpec(dm)
            imageReader = ImageReader.newInstance(
                spec.width,
                spec.height,
                PixelFormat.RGBA_8888,
                2,
            )
            val created = createInvisibleVirtualDisplay(dm, spec, imageReader)
            virtualDisplay = created.display
            val displayId = virtualDisplay.display.displayId

            val launchResult = launchWeChatOnDisplay(shellContext, displayId, targetUser, mode = 0)
            if (!launchResult.ok) {
                return ShizukuReplyPolicy.encodeError("LAUNCH_FAILED", launchResult.detail)
            }

            val setupMs = SystemClock.elapsedRealtime() - callStartedAt
            val activeDisplay = virtualDisplay
            val activeReader = imageReader
            executeReplyStateMachine(
                shellContext = shellContext,
                uiSession = uiSession,
                displayId = displayId,
                spec = spec,
                mainUser = targetUser,
                expectedTitle = targetTitle,
                messageText = textToSend,
                timeoutMs = effectiveTimeout,
                initialLaunchTag = launchResult.detail,
                setupMs = setupMs,
                onCommit = {
                    cleanupHandedOff = true
                    schedulePostCommitCleanup(uiSession, activeDisplay, activeReader, displayId)
                },
            )
        } catch (t: Throwable) {
            if (t is IllegalStateException && t.message?.contains("not connected", ignoreCase = true) == true) {
                invalidateSharedUiSession()
            }
            Log.w(TAG, "sendWeChatReply failed: ${t.javaClass.simpleName}: ${t.message}")
            ShizukuReplyPolicy.encodeError(
                t.javaClass.simpleName,
                t.message ?: "后台回复异常",
            )
        } finally {
            if (!cleanupHandedOff) {
                runCatching { virtualDisplay?.release() }
                runCatching { imageReader?.close() }
            }
        }
    }

    private fun executeReplyStateMachine(
        shellContext: Context,
        uiSession: UiAutomationSession,
        displayId: Int,
        spec: DisplaySpec,
        mainUser: String,
        expectedTitle: String,
        messageText: String,
        timeoutMs: Long,
        initialLaunchTag: String,
        setupMs: Long,
        onCommit: () -> Unit,
    ): String {
        val startedAt = SystemClock.elapsedRealtime()
        val deadline = startedAt + timeoutMs
        var keyboardToggleClicked = false
        var inputFocused = false
        var textFilled = false
        var sawWeChatWindow = false
        var firstWindowAt = 0L
        var titleMatchedOnce = false
        var matchModeTag = "-"
        var matchAt = 0L
        var fillAt = 0L
        var relaunchCount = 0
        var lastRelaunchAt = 0L
        var directFallbackTried = false
        var fillLenObserved = -1
        var loopCount = 0
        var maxVisited = 0
        var lastFrame: WeChatFrame? = null
        val launchTrace = ArrayList<String>(4).apply { add(initialLaunchTag) }

        // Give WeChat's UI thread uninterrupted time to launch & inflate ChattingUIFragment before
        // sending accessibility tree dump IPCs.
        SystemClock.sleep(INITIAL_LAUNCH_SETTLE_MS)

        while (SystemClock.elapsedRealtime() < deadline) {
            loopCount++
            val now = SystemClock.elapsedRealtime()
            val frame = readWeChatFrame(uiSession, displayId)
            if (frame == null) {
                // If in-process startActivity didn't surface WeChat quickly, fall back to `am start` mode 0.
                if (initialLaunchTag == "direct" && !directFallbackTried && now - startedAt >= 400L) {
                    directFallbackTried = true
                    val fbRes = launchWeChatViaAm(displayId, mainUser, mode = 0)
                    launchTrace.add(if (fbRes.ok) "fb:${fbRes.detail}" else "fb:err")
                }
                SystemClock.sleep(POLL_INTERVAL_MS)
                continue
            }
            if (frame.visitedNodes > maxVisited) maxVisited = frame.visitedNodes
            if (!sawWeChatWindow) {
                sawWeChatWindow = true
                firstWindowAt = now
            }
            lastFrame = frame

            val effWidth = maxOf(spec.width, frame.windowBounds.right)
            val effHeight = maxOf(spec.height, frame.windowBounds.bottom)

            val strictTitle = frame.windowTitles.any {
                ShizukuReplyPolicy.titlesMatch(it, expectedTitle)
            } || ShizukuReplyPolicy.hasMatchingChatTitle(
                nodes = frame.snapshots,
                expectedTitle = expectedTitle,
                displayHeight = effHeight,
                displayWidth = effWidth,
            )
            // WeChat 8.0.80 hides the chat ActionBar title from accessibility. Main_User already targets
            // the conversation; accept it once the chat input exists and the target name is present
            // on the page (e.g. the contact avatar description), after the page has settled.
            val softTitle = !strictTitle &&
                now - firstWindowAt >= SOFT_MATCH_SETTLE_MS &&
                ShizukuReplyPolicy.findMessageInputIndex(frame.snapshots, effHeight, effWidth) != null &&
                ShizukuReplyPolicy.hasSubstringMatchAnywhere(frame.snapshots, expectedTitle)
            val titleMatches = strictTitle || softTitle
            if (!titleMatches) {
                // If WeChat migrated to the virtual display onto the home tab or another chat,
                // back out of any active chat and re-deliver Main_User on displayId.
                val sinceFirstWindow = now - firstWindowAt
                val sinceLastRelaunch = now - lastRelaunchAt
                if (relaunchCount < MAX_RELAUNCH_ATTEMPTS &&
                    sinceFirstWindow >= RELAUNCH_FIRST_DELAY_MS &&
                    (relaunchCount == 0 || sinceLastRelaunch >= RELAUNCH_RETRY_INTERVAL_MS)
                ) {
                    val nextMode = relaunchCount + 1
                    if (nextMode == 1) {
                        sendBackKeyOnDisplay(uiSession, displayId)
                        SystemClock.sleep(160L)
                    }
                    val rlRes = launchWeChatOnDisplay(shellContext, displayId, mainUser, mode = nextMode)
                    launchTrace.add(if (rlRes.ok) rlRes.detail else "err")
                    relaunchCount++
                    lastRelaunchAt = SystemClock.elapsedRealtime()
                }
                SystemClock.sleep(POLL_INTERVAL_MS)
                continue
            }
            if (!titleMatchedOnce) {
                titleMatchedOnce = true
                matchAt = now - startedAt
                matchModeTag = if (strictTitle) "S" else "F"
            }

            val inputIdx = ShizukuReplyPolicy.findMessageInputIndex(
                nodes = frame.snapshots,
                displayHeight = effHeight,
                displayWidth = effWidth,
            )
            if (inputIdx == null) {
                if (!keyboardToggleClicked) {
                    val switchIdx = ShizukuReplyPolicy.findKeyboardSwitchIndex(
                        nodes = frame.snapshots,
                        displayHeight = effHeight,
                        displayWidth = effWidth,
                    )
                    if (switchIdx != null) {
                        val switchSnap = frame.snapshots[switchIdx]
                        if (!clickNodeOrParent(frame.rawNodes[switchIdx])) {
                            tapOnDisplay(uiSession, displayId, switchSnap)
                        }
                        keyboardToggleClicked = true
                    }
                }
                SystemClock.sleep(POLL_INTERVAL_MS)
                continue
            }

            val inputNode = frame.rawNodes[inputIdx]
            val inputSnap = frame.snapshots[inputIdx]

            if (!textFilled) {
                inputNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val args = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        messageText,
                    )
                }
                val filled = inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (filled) {
                    inputFocused = true
                    textFilled = true
                    fillAt = SystemClock.elapsedRealtime() - startedAt
                    SystemClock.sleep(POST_FILL_SETTLE_MS)
                    continue
                }
                if (!inputFocused) {
                    clickNodeOrParent(inputNode)
                    injectMotionTapOnDisplay(
                        uiSession,
                        displayId,
                        (inputSnap.left + inputSnap.right) / 2f,
                        (inputSnap.top + inputSnap.bottom) / 2f,
                    )
                    inputFocused = true
                    SystemClock.sleep(POST_FOCUS_SETTLE_MS)
                    continue
                }
                SystemClock.sleep(POLL_INTERVAL_MS)
                continue
            }

            fillLenObserved = inputSnap.text?.length ?: 0
            val sendIdx = ShizukuReplyPolicy.findSendButtonIndex(
                nodes = frame.snapshots,
                displayWidth = effWidth,
                displayHeight = effHeight,
                inputNode = inputSnap,
            )
            if (sendIdx == null) {
                if (fillLenObserved == 0) {
                    val args = Bundle().apply {
                        putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            messageText,
                        )
                    }
                    inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
                SystemClock.sleep(POLL_INTERVAL_MS)
                continue
            }

            val sendRaw = frame.rawNodes[sendIdx]
            val sendSnap = frame.snapshots[sendIdx]
            val cx = (sendSnap.left + sendSnap.right) / 2f
            val cy = (sendSnap.top + sendSnap.bottom) / 2f
            val winAt = if (firstWindowAt > 0L) firstWindowAt - startedAt else -1L
            val timingNote = "setup=$setupMs, win=$winAt, match=$matchAt($matchModeTag), fill=$fillAt, loops=$loopCount, vis=$maxVisited, am=${launchTrace.joinToString("/")}"

            // Attempt 1: Accessibility ACTION_CLICK, then poll briefly until EditText clears.
            clickNodeOrParent(sendRaw)
            val (clickCommitted, afterClickLen) = waitForReplyCommitted(
                uiSession, displayId, messageText, effWidth, effHeight, POST_CLICK_VERIFY_MS
            )
            if (clickCommitted) {
                return finishCommittedSend(displayId, "a11y_click", startedAt, fillLenObserved, timingNote, onCommit)
            }

            // Attempt 2: Direct MotionEvent touch injection targeting virtual displayId.
            injectMotionTapOnDisplay(uiSession, displayId, cx, cy)
            val (motionCommitted, afterMotionLen) = waitForReplyCommitted(
                uiSession, displayId, messageText, effWidth, effHeight, POST_TAP_VERIFY_MS
            )
            if (motionCommitted) {
                return finishCommittedSend(displayId, "motion_tap", startedAt, fillLenObserved, timingNote, onCommit)
            }

            // Attempt 3: `input -d <displayId> tap <x> <y>` shell fallback.
            shellTapOnDisplay(displayId, cx.toInt(), cy.toInt())
            val (shellCommitted, afterShellLen) = waitForReplyCommitted(
                uiSession, displayId, messageText, effWidth, effHeight, POST_TAP_VERIFY_MS
            )
            if (shellCommitted) {
                return finishCommittedSend(displayId, "shell_tap", startedAt, fillLenObserved, timingNote, onCommit)
            }

            val elapsed = SystemClock.elapsedRealtime() - startedAt
            return ShizukuReplyPolicy.encodeError(
                "SEND_NOT_CONSUMED",
                "已点发送但输入框未清空 (disp=$displayId, ms=$elapsed, fill=$fillLenObserved, len=$afterClickLen/$afterMotionLen/$afterShellLen, send=[${sendSnap.left},${sendSnap.top},${sendSnap.right},${sendSnap.bottom}])",
            )
        }

        val elapsed = SystemClock.elapsedRealtime() - startedAt
        val diag = buildFrameDiagnostic(lastFrame, spec, expectedTitle, relaunchCount, launchTrace)
        return when {
            !sawWeChatWindow -> ShizukuReplyPolicy.encodeError(
                "NO_WECHAT_WINDOW",
                "虚拟屏未出现微信窗口 (disp=$displayId(${spec.width}x${spec.height}@${spec.dpi}), ms=$elapsed, am=${launchTrace.joinToString("/")})",
            )
            !titleMatchedOnce -> ShizukuReplyPolicy.encodeError(
                "TITLE_MISMATCH",
                "未匹配到目标会话标题，已安全中止 (disp=$displayId, ms=$elapsed, $diag)",
            )
            !textFilled -> ShizukuReplyPolicy.encodeError(
                "NO_INPUT_BOX",
                "未找到聊天输入框 (disp=$displayId, ms=$elapsed, $diag)",
            )
            else -> ShizukuReplyPolicy.encodeError(
                "NO_SEND_BUTTON",
                "已填文本(len=$fillLenObserved)但未找到输入框右侧发送按钮 (disp=$displayId, ms=$elapsed, $diag)",
            )
        }
    }

    private fun buildFrameDiagnostic(
        frame: WeChatFrame?,
        spec: DisplaySpec,
        expectedTitle: String,
        relaunchCount: Int,
        launchTrace: List<String>,
    ): String {
        if (frame == null) return "noFrame, am=${launchTrace.joinToString("/")}"
        val snaps = frame.snapshots
        val visCount = snaps.count { it.visibleToUser }
        val effW = maxOf(spec.width, frame.windowBounds.right)
        val effH = maxOf(spec.height, frame.windowBounds.bottom)
        val maxTop = (effH * 0.24f).toInt()
        val topTextNodes = snaps.filter {
            it.top in 0..maxTop && it.bottom > it.top &&
                (!it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank())
        }
        val topLenSig = topTextNodes.take(8).joinToString(",") { n ->
            val tLen = n.text?.trim()?.length ?: 0
            val dLen = n.contentDescription?.trim()?.length ?: 0
            when {
                tLen > 0 && dLen > 0 -> "TD$tLen/$dLen"
                tLen > 0 -> "T$tLen"
                else -> "D$dLen"
            }
        }
        val hasInput = ShizukuReplyPolicy.findMessageInputIndex(snaps, effH, effW) != null
        val matchAny = ShizukuReplyPolicy.hasMatchingTitleAnywhere(snaps, expectedTitle)
        val subAny = ShizukuReplyPolicy.hasSubstringMatchAnywhere(snaps, expectedTitle)
        val expNorm = ShizukuReplyPolicy.normalizeTitle(expectedTitle)
        val subSig = snaps.firstOrNull { n ->
            n.text?.contains(expNorm) == true || n.contentDescription?.contains(expNorm) == true
        }?.let { n ->
            val tLen = n.text?.trim()?.length ?: 0
            val dLen = n.contentDescription?.trim()?.length ?: 0
            "y=${n.top}(T$tLen/D$dLen)"
        } ?: "none"
        val winTLens = frame.windowTitles.joinToString(",") { it.length.toString() }.ifEmpty { "-" }
        val expLen = expNorm.length
        val wb = frame.windowBounds
        return "nodes=${snaps.size}/${frame.visitedNodes}/vis=$visCount, expLen=$expLen, winT=[$winTLens], top=${topTextNodes.size}[$topLenSig], in=$hasInput, any=$matchAny, sub=$subAny($subSig), rl=$relaunchCount, am=${launchTrace.joinToString("/")}, win=[${wb.left},${wb.top},${wb.right},${wb.bottom}]"
    }

    private data class WeChatFrame(
        val rawNodes: List<AccessibilityNodeInfo>,
        val snapshots: List<ShizukuReplyPolicy.NodeSnapshot>,
        val windowBounds: Rect,
        val windowTitles: List<String>,
        val visitedNodes: Int,
    )

    private fun readWeChatFrame(uiSession: UiAutomationSession, displayId: Int): WeChatFrame? {
        uiSession.clearCacheQuietly()
        val windows = uiSession.windowsForDisplay(displayId)
        val wechatWindows = windows.filter { w ->
            w.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                w.root?.packageName?.toString() == WECHAT_PACKAGE
        }
        if (wechatWindows.isEmpty()) return null

        val bounds = Rect()
        val windowTitles = ArrayList<String>(2)
        val rawNodes = ArrayList<AccessibilityNodeInfo>(256)
        val snapshots = ArrayList<ShizukuReplyPolicy.NodeSnapshot>(256)
        val visited = intArrayOf(0)
        for (w in wechatWindows) {
            val wb = Rect()
            w.getBoundsInScreen(wb)
            bounds.union(wb)
            w.title?.toString()?.takeIf { it.isNotBlank() }?.let { windowTitles.add(it) }
            collectNodes(w.root, rawNodes, snapshots, visited)
        }
        return WeChatFrame(rawNodes, snapshots, bounds, windowTitles, visited[0])
    }

    private fun currentInputLength(
        snapshots: List<ShizukuReplyPolicy.NodeSnapshot>,
        displayWidth: Int,
        displayHeight: Int,
    ): Int {
        val idx = ShizukuReplyPolicy.findMessageInputIndex(snapshots, displayHeight, displayWidth)
            ?: return -1
        return snapshots[idx].text?.length ?: 0
    }

    private fun waitForReplyCommitted(
        uiSession: UiAutomationSession,
        displayId: Int,
        messageText: String,
        effWidth: Int,
        effHeight: Int,
        maxWaitMs: Long,
    ): Pair<Boolean, Int> {
        val waitUntil = SystemClock.elapsedRealtime() + maxWaitMs
        var lastLen = -1
        while (true) {
            SystemClock.sleep(VERIFY_POLL_MS)
            val after = readWeChatFrame(uiSession, displayId)
            if (after != null) {
                lastLen = currentInputLength(after.snapshots, effWidth, effHeight)
                if (ShizukuReplyPolicy.isReplyCommitted(after.snapshots, messageText, effWidth, effHeight)) {
                    return true to lastLen
                }
            }
            if (SystemClock.elapsedRealtime() >= waitUntil) {
                return false to lastLen
            }
        }
    }

    private fun finishCommittedSend(
        displayId: Int,
        via: String,
        startedAt: Long,
        fillLen: Int,
        timingNote: String,
        onCommit: () -> Unit,
    ): String {
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        // Return OK immediately so the notification spinner clears right away, while WeChat
        // finishes NetSceneSendMsg and the invisible VirtualDisplay tears down asynchronously.
        onCommit()
        return ShizukuReplyPolicy.encodeOk("disp=$displayId, via=$via, fill=$fillLen->0, ms=$elapsed [$timingNote]")
    }

    private fun schedulePostCommitCleanup(
        uiSession: UiAutomationSession,
        virtualDisplay: VirtualDisplay,
        imageReader: ImageReader,
        displayId: Int,
    ) {
        pendingCleanup = cleanupExecutor.submit {
            try {
                // Give WeChat's NetSceneSendMsg enough time to persist & dispatch before tearing down the display.
                SystemClock.sleep(POST_COMMIT_SETTLE_MS)
                sendBackKeyOnDisplay(uiSession, displayId, allowShellFallback = false)
                SystemClock.sleep(POST_BACK_WAIT_MS)
            } finally {
                runCatching { virtualDisplay.release() }
                runCatching { imageReader.close() }
            }
        }
    }

    private fun sendBackKeyOnDisplay(
        uiSession: UiAutomationSession,
        displayId: Int,
        allowShellFallback: Boolean = true,
    ) {
        val injected = runCatching {
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0).apply {
                setEventDisplayId(this, displayId)
            }
            val up = KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0).apply {
                setEventDisplayId(this, displayId)
            }
            val dOk = uiSession.injectInputEvent(down, false)
            SystemClock.sleep(20L)
            val uOk = uiSession.injectInputEvent(up, false)
            dOk && uOk
        }.getOrDefault(false)
        if (!injected && allowShellFallback) {
            runShellCommand(listOf("input", "-d", displayId.toString(), "keyevent", "4"), 2_000L)
        }
    }

    private fun tapOnDisplay(
        uiSession: UiAutomationSession,
        displayId: Int,
        snap: ShizukuReplyPolicy.NodeSnapshot,
    ) {
        val cx = (snap.left + snap.right) / 2f
        val cy = (snap.top + snap.bottom) / 2f
        if (!injectMotionTapOnDisplay(uiSession, displayId, cx, cy)) {
            shellTapOnDisplay(displayId, cx.toInt(), cy.toInt())
        }
    }

    private fun injectMotionTapOnDisplay(
        uiSession: UiAutomationSession,
        displayId: Int,
        x: Float,
        y: Float,
    ): Boolean = runCatching {
        val now = SystemClock.uptimeMillis()
        val down = android.view.MotionEvent.obtain(
            now, now, android.view.MotionEvent.ACTION_DOWN, x, y, 0
        ).apply {
            source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            setEventDisplayId(this, displayId)
        }
        val up = android.view.MotionEvent.obtain(
            now, now + 35L, android.view.MotionEvent.ACTION_UP, x, y, 0
        ).apply {
            source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            setEventDisplayId(this, displayId)
        }
        try {
            val dOk = uiSession.injectInputEvent(down, false)
            SystemClock.sleep(35L)
            val uOk = uiSession.injectInputEvent(up, false)
            dOk && uOk
        } finally {
            down.recycle()
            up.recycle()
        }
    }.getOrDefault(false)

    private fun setEventDisplayId(event: android.view.InputEvent, displayId: Int) {
        val m = android.view.InputEvent::class.java.getMethod(
            "setDisplayId",
            Int::class.javaPrimitiveType,
        )
        m.invoke(event, displayId)
    }

    private fun shellTapOnDisplay(displayId: Int, x: Int, y: Int): Boolean {
        val res = runShellCommand(
            listOf("input", "-d", displayId.toString(), "tap", x.toString(), y.toString()),
            3_000L,
        )
        return res.ok
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo?,
        rawOut: MutableList<AccessibilityNodeInfo>,
        snapOut: MutableList<ShizukuReplyPolicy.NodeSnapshot>,
        visited: IntArray,
    ) {
        if (node == null || visited[0] >= MAX_VISIT_NODES || rawOut.size >= MAX_NODES_PER_TICK) return
        visited[0]++
        val cls = node.className?.toString().orEmpty()
        val text = node.text?.toString()
        val desc = node.contentDescription?.toString()
        val editable = node.isEditable
        val clickable = node.isClickable
        val interesting = !text.isNullOrBlank() ||
            !desc.isNullOrBlank() ||
            editable ||
            clickable ||
            cls.endsWith("EditText") ||
            cls.endsWith("Button") ||
            cls.endsWith("TextView")
        if (interesting) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val idx = rawOut.size
            rawOut.add(node)
            snapOut.add(
                ShizukuReplyPolicy.NodeSnapshot(
                    index = idx,
                    className = cls,
                    text = text,
                    contentDescription = desc,
                    editable = editable,
                    clickable = clickable,
                    visibleToUser = node.isVisibleToUser,
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                )
            )
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            collectNodes(node.getChild(i), rawOut, snapOut, visited)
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

    private fun launchWeChatOnDisplay(
        shellContext: Context,
        displayId: Int,
        mainUser: String,
        mode: Int,
    ): LaunchResult {
        // Fast path for mode 0: startActivity directly from the shell process (~10ms) instead of
        // forking an `am` app_process (~400ms). Falls back to `am start` on any error.
        if (mode == 0) {
            val directOk = runCatching {
                val intent = Intent().apply {
                    component = ComponentName(WECHAT_PACKAGE, WECHAT_LAUNCHER_CLASS)
                    putExtra("Main_User", mainUser)
                    putExtra("Intro_Is_Muti_Talker", false)
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                }
                val opts = ActivityOptions.makeBasic()
                    .setLaunchDisplayId(displayId)
                    .toBundle()
                shellContext.startActivity(intent, opts)
                true
            }.getOrDefault(false)
            if (directOk) {
                return LaunchResult(true, "direct")
            }
        }
        return launchWeChatViaAm(displayId, mainUser, mode)
    }

    private fun launchWeChatViaAm(
        displayId: Int,
        mainUser: String,
        mode: Int,
    ): LaunchResult {
        // Use ProcessBuilder argument array directly (no shell string parsing) so mainUser cannot inject commands.
        // Mode 0 omits ACTION_MAIN/CATEGORY_LAUNCHER so ActivityStarter delivers onNewIntent(Main_User)
        // instead of short-circuiting to START_TASK_TO_FRONT and dropping extras.
        val cmd = ArrayList<String>(20).apply {
            add("am")
            add("start")
            add("--display")
            add(displayId.toString())
            when (mode) {
                0 -> {
                    add("-n")
                    add("$WECHAT_PACKAGE/$WECHAT_LAUNCHER_CLASS")
                    add("--es")
                    add("Main_User")
                    add(mainUser)
                    add("--ez")
                    add("Intro_Is_Muti_Talker")
                    add("false")
                    add("-f")
                    add("0x34000000")
                }
                1 -> {
                    add("-a")
                    add("android.intent.action.MAIN")
                    add("-n")
                    add("$WECHAT_PACKAGE/$WECHAT_LAUNCHER_CLASS")
                    add("--es")
                    add("Main_User")
                    add(mainUser)
                    add("--ez")
                    add("Intro_Is_Muti_Talker")
                    add("false")
                    add("-f")
                    add("0x34000000")
                }
                else -> {
                    add("-a")
                    add("android.intent.action.MAIN")
                    add("-c")
                    add("android.intent.category.LAUNCHER")
                    add("-n")
                    add("$WECHAT_PACKAGE/$WECHAT_LAUNCHER_CLASS")
                    add("--es")
                    add("Main_User")
                    add(mainUser)
                    add("--ez")
                    add("Intro_Is_Muti_Talker")
                    add("false")
                    add("--ez")
                    add("Intro_Notify")
                    add("true")
                    add("-f")
                    add("0x14000000")
                }
            }
        }
        return runShellCommand(cmd, 3_500L, classifyAmOutput = true)
    }

    private fun runShellCommand(
        cmd: List<String>,
        timeoutMs: Long,
        classifyAmOutput: Boolean = false,
    ): LaunchResult {
        var proc: java.lang.Process? = null
        return try {
            proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val finished = proc.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return LaunchResult(false, "${cmd.firstOrNull()} timed out (${timeoutMs}ms)")
            }
            val output = proc.inputStream.bufferedReader().use { it.readText().trim() }
            val code = proc.exitValue()
            if (code == 0 && !output.contains("Error:", ignoreCase = true) &&
                !output.contains("SecurityException", ignoreCase = true)
            ) {
                val tag = if (classifyAmOutput) {
                    when {
                        output.contains("delivered to currently running", ignoreCase = true) -> "delivered"
                        output.contains("current task has been brought to the front", ignoreCase = true) -> "task_front"
                        output.contains("Starting:", ignoreCase = true) -> "started"
                        else -> "ok"
                    }
                } else {
                    "ok"
                }
                LaunchResult(true, tag)
            } else {
                val sanitizedErr = if (classifyAmOutput) "am_exit=$code" else "exit=$code: ${output.take(180)}"
                LaunchResult(false, sanitizedErr)
            }
        } catch (t: Throwable) {
            proc?.destroyForcibly()
            LaunchResult(false, "${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private data class DisplaySpec(val width: Int, val height: Int, val dpi: Int)

    private data class CreatedVirtualDisplay(val display: VirtualDisplay, val usedFlags: Int)

    private fun instantiateDisplayManager(shellContext: Context): DisplayManager {
        val ctor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
        ctor.isAccessible = true
        return ctor.newInstance(shellContext)
    }

    /**
     * Match Display 0's portrait dimensions and densityDpi so moving WeChat's singleTask
     * LauncherUI onto the virtual display does not trigger a density/screen-size recreation
     * that could drop Main_User and land on the home tab.
     */
    private fun resolveTargetDisplaySpec(dm: DisplayManager): DisplaySpec {
        val fallback = DisplaySpec(
            ShizukuReplyPolicy.DISPLAY_WIDTH,
            ShizukuReplyPolicy.DISPLAY_HEIGHT,
            ShizukuReplyPolicy.DISPLAY_DPI,
        )
        return runCatching {
            val mainDisplay = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return fallback
            val metrics = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            mainDisplay.getRealMetrics(metrics)
            val w = metrics.widthPixels
            val h = metrics.heightPixels
            val dpi = metrics.densityDpi
            if (w in 480..2160 && h in 800..4096 && dpi in 160..800) {
                if (w <= h) DisplaySpec(w, h, dpi) else DisplaySpec(h, w, dpi)
            } else {
                fallback
            }
        }.getOrDefault(fallback)
    }

    private fun createInvisibleVirtualDisplay(
        dm: DisplayManager,
        spec: DisplaySpec,
        imageReader: ImageReader,
    ): CreatedVirtualDisplay {
        var lastError: Throwable? = null
        for (flags in ShizukuReplyPolicy.virtualDisplayFlagCandidates(Build.VERSION.SDK_INT)) {
            try {
                val vd = dm.createVirtualDisplay(
                    VIRTUAL_DISPLAY_NAME,
                    spec.width,
                    spec.height,
                    spec.dpi,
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
        fun isAlive(): Boolean = runCatching {
            thread.isAlive && uiAutomation.serviceInfo != null
        }.getOrDefault(false)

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

        fun injectInputEvent(event: android.view.InputEvent, sync: Boolean): Boolean =
            uiAutomation.injectInputEvent(event, sync)

        fun closeQuietly() {
            runCatching {
                uiAutomation.javaClass.getMethod("disconnect").invoke(uiAutomation)
            }
            runCatching { thread.quitSafely() }
        }
    }

    private fun connectUiAutomation(shellContext: Context): UiAutomationSession {
        var lastError: Throwable? = null
        for (attempt in 0..2) {
            val thread = HandlerThread("WneShizukuUiAuto").apply { start() }
            var uiAutomation: UiAutomation? = null
            try {
                val connClass = Class.forName("android.app.UiAutomationConnection")
                val iConnClass = Class.forName("android.app.IUiAutomationConnection")
                val connection = connClass.getDeclaredConstructor().newInstance()

                uiAutomation = instantiateUiAutomation(shellContext, thread.looper, iConnClass, connection)
                // Always pass FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES so we never disable TalkBack or user services.
                val connectWithFlags = UiAutomation::class.java.getMethod("connect", Int::class.javaPrimitiveType)
                try {
                    connectWithFlags.invoke(uiAutomation, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                } catch (ite: java.lang.reflect.InvocationTargetException) {
                    throw ite.targetException ?: ite
                }

                val info = uiAutomation.serviceInfo
                    ?: throw IllegalStateException("UiAutomation connected with null serviceInfo")
                info.flags = info.flags or
                    android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                uiAutomation.serviceInfo = info
                return UiAutomationSession(thread, uiAutomation)
            } catch (t: Throwable) {
                lastError = t
                runCatching {
                    uiAutomation?.let { it.javaClass.getMethod("disconnect").invoke(it) }
                }
                runCatching { thread.quitSafely() }
                if (attempt < 2) {
                    if (t.message?.contains("already registered", ignoreCase = true) == true) {
                        killStaleSiblingServices()
                        SystemClock.sleep(300L)
                    } else {
                        SystemClock.sleep(200L)
                    }
                }
            }
        }
        throw lastError ?: IllegalStateException("UiAutomation connect failed")
    }

    /**
     * Kills any orphaned earlier `shizuku_reply` shell process (same UID 2000) that may still be
     * holding AccessibilityManagerService's single UiAutomationService slot after an upgrade/hang.
     */
    private fun killStaleSiblingServices(): Int {
        val myPid = Process.myPid()
        var killed = 0
        val procDir = java.io.File("/proc")
        val entries = runCatching { procDir.listFiles() }.getOrNull() ?: return 0
        for (entry in entries) {
            val pid = entry.name.toIntOrNull() ?: continue
            if (pid == myPid) continue
            val cmdline = runCatching {
                java.io.File(entry, "cmdline").readText()
            }.getOrNull() ?: continue
            if (cmdline.contains("wechatnotifyevo") &&
                (cmdline.contains("shizuku_reply") || cmdline.contains("ShizukuReplyUserService"))
            ) {
                runCatching {
                    Process.killProcess(pid)
                    killed++
                }
            }
        }
        return killed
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
        private const val INITIAL_LAUNCH_SETTLE_MS = 350L
        private const val POLL_INTERVAL_MS = 100L
        private const val VERIFY_POLL_MS = 90L
        private const val RELAUNCH_FIRST_DELAY_MS = 950L
        private const val RELAUNCH_RETRY_INTERVAL_MS = 1_500L
        private const val MAX_RELAUNCH_ATTEMPTS = 2
        private const val POST_FOCUS_SETTLE_MS = 120L
        private const val POST_FILL_SETTLE_MS = 90L
        private const val POST_CLICK_VERIFY_MS = 270L
        private const val POST_TAP_VERIFY_MS = 300L
        private const val POST_COMMIT_SETTLE_MS = 850L
        private const val POST_BACK_WAIT_MS = 100L
        private const val MAX_NODES_PER_TICK = 2_500
        private const val MAX_VISIT_NODES = 6_000
        private const val SOFT_MATCH_SETTLE_MS = 80L

        private fun ensureHiddenApiBypass() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
            }
        }
    }
}
