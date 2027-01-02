package com.huimao.wechatnotifyevo

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.DeadObjectException
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import rikka.shizuku.Shizuku
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class ShizukuAvailability(val label: String) {
    NOT_INSTALLED("未安装 Shizuku"),
    NOT_RUNNING("Shizuku 未运行"),
    PERMISSION_DENIED("未授权 Shizuku"),
    READY("Shizuku 已授权就绪"),
}

/**
 * App-side controller for the experimental Shizuku invisible virtual-display reply route.
 * Serializes all UserService invocations on a dedicated worker thread so concurrent replies
 * never collide on the offscreen VirtualDisplay.
 */
object ShizukuReplyBridge {
    private const val TAG = "WNE.ShizukuBridge"
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val PERMISSION_REQUEST_CODE = 10412
    private const val SERVICE_BIND_TIMEOUT_SEC = 5L
    private const val USER_SERVICE_VERSION = 4

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "wne-shizuku-reply").apply { isDaemon = true }
    }

    private val lock = Any()
    @Volatile
    private var service: IShizukuReplyService? = null
    @Volatile
    private var pendingBind: CompletableFuture<IShizukuReplyService?>? = null
    @Volatile
    private var listenersRegistered = false

    var availability by mutableStateOf(ShizukuAvailability.NOT_RUNNING)
        private set
    var probeBusy by mutableStateOf(false)
        private set
    var probeSummary by mutableStateOf("尚未运行环境自检；点击下方按钮测试后台虚拟屏与 UiAutomation 权限")
        private set
    var lastReplySummary by mutableStateOf("")
        private set

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        updateAvailabilityOnly(null)
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        clearBinding()
        availability = ShizukuAvailability.NOT_RUNNING
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == PERMISSION_REQUEST_CODE) {
                availability = if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    ShizukuAvailability.READY
                } else {
                    ShizukuAvailability.PERMISSION_DENIED
                }
            }
        }

    fun ensureListenersRegistered() {
        if (listenersRegistered) return
        synchronized(lock) {
            if (listenersRegistered) return
            // Mark registered BEFORE addBinderReceivedListenerSticky because Shizuku invokes
            // the sticky listener synchronously on the calling thread when the binder is already live.
            listenersRegistered = true
            runCatching {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionResultListener)
            }.onFailure {
                listenersRegistered = false
            }
        }
    }

    fun isReady(): Boolean = runCatching {
        Shizuku.pingBinder() &&
            !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun refreshStatus(context: Context?): ShizukuAvailability {
        ensureListenersRegistered()
        return updateAvailabilityOnly(context)
    }

    private fun updateAvailabilityOnly(context: Context?): ShizukuAvailability {
        val state = runCatching {
            when {
                Shizuku.pingBinder() -> {
                    if (Shizuku.isPreV11()) {
                        ShizukuAvailability.NOT_RUNNING
                    } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                        ShizukuAvailability.READY
                    } else {
                        ShizukuAvailability.PERMISSION_DENIED
                    }
                }
                context != null && !isShizukuInstalled(context) -> ShizukuAvailability.NOT_INSTALLED
                else -> ShizukuAvailability.NOT_RUNNING
            }
        }.getOrDefault(ShizukuAvailability.NOT_RUNNING)
        availability = state
        return state
    }

    fun requestPermission(context: Context) {
        ensureListenersRegistered()
        val state = refreshStatus(context)
        if (state == ShizukuAvailability.PERMISSION_DENIED) {
            runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
                .onFailure { Log.w(TAG, "requestPermission failed: ${it.message}") }
        }
    }

    /** Pre-warms the remote Shizuku UserService so the first inline reply does not stall on cold bind. */
    fun warmUpIfEnabled(context: Context) {
        val appContext = context.applicationContext
        if (!Prefs.isShizukuReplyEnabled(appContext)) return
        if (refreshStatus(appContext) != ShizukuAvailability.READY) return
        worker.execute {
            runCatching { getOrBindService(appContext) }
        }
    }

    fun runProbe(context: Context, onComplete: ((ShizukuReplyPolicy.ReplyResult) -> Unit)? = null) {
        val appContext = context.applicationContext
        if (probeBusy) return
        probeBusy = true
        probeSummary = "正在连接 Shizuku 并探测后台隐形虚拟屏…"
        worker.execute {
            val result = try {
                if (refreshStatus(appContext) != ShizukuAvailability.READY) {
                    ShizukuReplyPolicy.ReplyResult(false, "NOT_READY", availability.label)
                } else {
                    val raw = withService(appContext) { it.probeVirtualDisplay() }
                    ShizukuReplyPolicy.parseResult(raw)
                }
            } catch (t: Throwable) {
                ShizukuReplyPolicy.ReplyResult(false, t.javaClass.simpleName, t.message ?: "探测失败")
            }
            probeBusy = false
            probeSummary = if (result.ok) {
                "探测通过：${result.detail}"
            } else {
                "探测失败 [${result.code}]：${result.detail}"
            }
            onComplete?.invoke(result)
        }
    }

    fun sendReplyAsync(
        context: Context,
        mainUser: String,
        expectedTitle: String,
        messageText: String,
        onComplete: (ShizukuReplyPolicy.ReplyResult) -> Unit,
    ) {
        val appContext = context.applicationContext
        worker.execute {
            val result = try {
                if (refreshStatus(appContext) != ShizukuAvailability.READY) {
                    ShizukuReplyPolicy.ReplyResult(false, "SHIZUKU_NOT_READY", availability.label)
                } else {
                    val raw = withService(appContext) { svc ->
                        svc.sendWeChatReply(
                            mainUser,
                            expectedTitle,
                            messageText,
                            ShizukuReplyPolicy.DEFAULT_TIMEOUT_MS,
                        )
                    }
                    ShizukuReplyPolicy.parseResult(raw)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "sendReplyAsync failed: ${t.javaClass.simpleName}")
                ShizukuReplyPolicy.ReplyResult(
                    false,
                    t.javaClass.simpleName,
                    t.message ?: "调用 Shizuku 服务失败",
                )
            }
            lastReplySummary = if (result.ok) {
                "最近一次后台回复成功（${result.detail}）"
            } else {
                "最近一次后台回复失败 [${result.code}]：${result.detail}"
            }
            onComplete(result)
        }
    }

    private fun <T> withService(context: Context, block: (IShizukuReplyService) -> T): T {
        val first = getOrBindService(context)
            ?: throw IllegalStateException("无法绑定 Shizuku UserService")
        return try {
            block(first)
        } catch (_: DeadObjectException) {
            clearBinding()
            val retry = getOrBindService(context)
                ?: throw IllegalStateException("Shizuku UserService 已断开且重连失败")
            block(retry)
        }
    }

    private fun getOrBindService(context: Context): IShizukuReplyService? {
        service?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
        val future: CompletableFuture<IShizukuReplyService?>
        var shouldBind = false
        synchronized(lock) {
            service?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
            val existing = pendingBind
            if (existing != null && !existing.isDone) {
                future = existing
            } else {
                future = CompletableFuture()
                pendingBind = future
                shouldBind = true
            }
        }
        if (shouldBind) {
            val args = Shizuku.UserServiceArgs(
                ComponentName(context.packageName, ShizukuReplyUserService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix("shizuku_reply")
                .debuggable(false)
                .version(USER_SERVICE_VERSION)

            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    val iface = if (binder != null && binder.pingBinder()) {
                        IShizukuReplyService.Stub.asInterface(binder)
                    } else null
                    synchronized(lock) {
                        service = iface
                        pendingBind?.complete(iface)
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    clearBinding()
                }
            }
            try {
                Shizuku.bindUserService(args, connection)
            } catch (t: Throwable) {
                synchronized(lock) {
                    pendingBind?.completeExceptionally(t)
                    pendingBind = null
                }
                throw t
            }
        }
        return try {
            future.get(SERVICE_BIND_TIMEOUT_SEC, TimeUnit.SECONDS)
        } catch (t: Throwable) {
            synchronized(lock) { pendingBind = null }
            throw t
        }
    }

    private fun clearBinding() {
        synchronized(lock) {
            service = null
            pendingBind = null
        }
    }

    private fun isShizukuInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)
}
