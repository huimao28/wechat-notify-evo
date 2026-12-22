package com.huimao.wechatnotifyevo

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

private enum class SettingsPage(val title: String) {
    HOME("设置"),
    PERMISSIONS("权限状态"),
    CORE("核心功能"),
    PRIVACY("隐私与本地记录"),
    AI("AI Provider"),
    BACKGROUND("后台可靠性"),
    BUBBLES("气泡聊天"),
    APPEARANCE("外观"),
    DIAGNOSTICS("诊断与学习"),
}

private data class SettingsUiState(
    val listenerGranted: Boolean,
    val postGranted: Boolean,
    val showPostPermission: Boolean,
    val enabled: Boolean,
    val callStyleEnabled: Boolean,
    val replyEnabled: Boolean,
    val androidAutoCompatMode: String,
    val groupEnabled: Boolean,
    val keepAliveEnabled: Boolean,
    val directChatEnabled: Boolean,
    val circularAvatarEnabled: Boolean,
    val iconChoice: String,
    val hasCustomIcon: Boolean,
    val learningBusy: Boolean,
    val learningStatus: String,
)

private data class SettingsActions(
    val openListenerSettings: () -> Unit = {},
    val requestPostPermission: () -> Unit = {},
    val setEnabled: (Boolean) -> Unit = {},
    val setCallStyleEnabled: (Boolean) -> Unit = {},
    val setReplyEnabled: (Boolean) -> Unit = {},
    val setAndroidAutoCompatMode: (String) -> Unit = {},
    val setGroupEnabled: (Boolean) -> Unit = {},
    val setKeepAliveEnabled: (Boolean) -> Unit = {},
    val openBatteryOptimization: () -> Unit = {},
    val openAppDetails: () -> Unit = {},
    val setDirectChatEnabled: (Boolean) -> Unit = {},
    val setCircularAvatarEnabled: (Boolean) -> Unit = {},
    val setIconChoice: (String) -> Unit = {},
    val chooseCustomIcon: () -> Unit = {},
    val learnConversation: (Conversation, String) -> Unit = { _, _ -> },
    val refreshLearning: () -> Unit = {},
    val forgetLearning: () -> Unit = {},
    val rebindListener: () -> Unit = {},
)

@Composable
fun SettingsRoute(
    onOpenAbout: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    privacyContent: @Composable () -> Unit = {},
    aiContent: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    var listenerGranted by remember { mutableStateOf(false) }
    var postGranted by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(Prefs.isEnabled(context)) }
    var callStyleEnabled by remember { mutableStateOf(Prefs.isCallStyleEnabled(context)) }
    var replyEnabled by remember { mutableStateOf(Prefs.isReplyEnabled(context)) }
    var androidAutoCompatMode by remember { mutableStateOf(Prefs.androidAutoCompatMode(context)) }
    var groupEnabled by remember { mutableStateOf(Prefs.isGroupEnabled(context)) }
    var keepAliveEnabled by remember { mutableStateOf(Prefs.isKeepAliveEnabled(context)) }
    var iconChoice by remember { mutableStateOf(Prefs.iconChoice(context)) }
    var circularAvatarEnabled by remember { mutableStateOf(Prefs.isCircularAvatarEnabled(context)) }
    var directChatEnabled by remember { mutableStateOf(Prefs.isDirectChatEnabled(context)) }
    var confirmDirectChat by rememberSaveable { mutableStateOf(false) }
    var showIconDialog by rememberSaveable { mutableStateOf(false) }
    var learningChoices by remember { mutableStateOf<List<Pair<Conversation, String>>?>(null) }

    fun refreshPermissions() {
        listenerGranted = isListenerGranted(context)
        postGranted = isPostGranted(context)
    }
    fun repostConversations() {
        ConversationStore.allForUser(CurrentUserScope.id()).filter(CurrentUserScope::accepts).forEach {
            WeChatListenerService.repostConversation(context, it, silent = true)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshPermissions() }

    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val appContext = context.applicationContext
            Thread {
                val success = CustomNotificationIcon.import(appContext, uri)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (success) {
                        iconChoice = Prefs.ICON_CUSTOM
                        Prefs.setIconChoice(appContext, iconChoice)
                        showIconDialog = false
                        ConversationStore.allForUser(CurrentUserScope.id()).filter(CurrentUserScope::accepts).forEach {
                            WeChatListenerService.repostConversation(appContext, it, silent = true)
                        }
                    } else {
                        Toast.makeText(appContext, "图片无法导入，请选择不超过 10 MB 的有效图片", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
    }
    val postPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshPermissions() }

    val state = SettingsUiState(
        listenerGranted = listenerGranted,
        postGranted = postGranted,
        showPostPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
        enabled = enabled,
        callStyleEnabled = callStyleEnabled,
        replyEnabled = replyEnabled,
        androidAutoCompatMode = androidAutoCompatMode,
        groupEnabled = groupEnabled,
        keepAliveEnabled = keepAliveEnabled,
        directChatEnabled = directChatEnabled,
        circularAvatarEnabled = circularAvatarEnabled,
        iconChoice = iconChoice,
        hasCustomIcon = CustomNotificationIcon.load(context) != null,
        learningBusy = ManualConversationLearning.busy,
        learningStatus = ManualConversationLearning.status,
    )
    val actions = SettingsActions(
        openListenerSettings = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
        requestPostPermission = { postPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
        setEnabled = {
            enabled = it
            Prefs.setEnabled(context, it)
            if (!it) WeChatListenerService.cancelAll(context)
        },
        setCallStyleEnabled = {
            callStyleEnabled = it
            Prefs.setCallStyleEnabled(context, it)
        },
        setReplyEnabled = { replyEnabled = it; Prefs.setReplyEnabled(context, it); repostConversations() },
        setAndroidAutoCompatMode = { mode ->
            androidAutoCompatMode = mode
            Prefs.setAndroidAutoCompatMode(context, mode)
            if (mode == Prefs.ANDROID_AUTO_MODE_AUTO) {
                AndroidAutoCompatAutoPolicy.simulatedActionsEnabled(AndroidAutoConnectionStateStore.current().type)
                    ?.let { Prefs.setAndroidAutoCompatAutoEffective(context, it) }
            }
            repostConversations()
        },
        setGroupEnabled = { groupEnabled = it; Prefs.setGroupEnabled(context, it) },
        setKeepAliveEnabled = { requested ->
            var started = true
            KeepAliveTransition(
                writePreference = { Prefs.setKeepAliveEnabled(context, it) },
                // This callback is invoked only by the visible settings Activity.
                enableKeepAlive = { started = KeepAliveCoordinator.enable(context) },
                disableKeepAlive = { KeepAliveCoordinator.disable(context) },
            ).setEnabled(requested)
            keepAliveEnabled = Prefs.isKeepAliveEnabled(context)
            if (requested && !started) {
                Toast.makeText(context, "系统未允许启动前台保活，请稍后在本页重试", Toast.LENGTH_LONG).show()
            }
        },
        openBatteryOptimization = {
            try {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: RuntimeException) {
                context.startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        },
        openAppDetails = {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            })
        },
        setDirectChatEnabled = { requested ->
            if (requested) {
                confirmDirectChat = true
            } else {
                DirectChatTransition(
                    writeLinkedFlags = { Prefs.setDirectChatEnabled(context, it) },
                    cancelPendingLearning = ManualConversationLearning::cancelPending,
                    cleanupLearnedRoutes = {
                        ManualConversationLearning.forget(context, repostNotifications = false)
                    },
                    // Reposting to remove BubbleMetadata is normally safe, but
                    // canceling is stricter on OEM bubble implementations: no
                    // notification update can expand or dispatch its shortcut.
                    removeActiveNotifications = { WeChatListenerService.cancelAll(context) },
                ).setEnabled(false)
                directChatEnabled = false
            }
        },
        setCircularAvatarEnabled = { enabled ->
            circularAvatarEnabled = enabled
            Prefs.setCircularAvatarEnabled(context, enabled)
            ConversationStore.allForUser(CurrentUserScope.id())
                .filter(CurrentUserScope::accepts)
                .forEach { it.rebuildLargeIcon(context, enabled) }
            repostConversations()
        },
        setIconChoice = { iconChoice = it; Prefs.setIconChoice(context, it); repostConversations() },
        chooseCustomIcon = { imageLauncher.launch("image/*") },
        learnConversation = { conversation, token ->
            val activity = context.findActivity()
            if (activity != null) ManualConversationLearning.learn(activity, conversation, token)
        },
        refreshLearning = { ManualConversationLearning.refresh(context) },
        forgetLearning = { ManualConversationLearning.forget(context) },
        rebindListener = {
            NotificationListenerService.requestRebind(ComponentName(context, WeChatListenerService::class.java))
            Toast.makeText(context, "已请求重新绑定监听服务", Toast.LENGTH_SHORT).show()
        },
    )

    SettingsScreen(
        state = state,
        actions = actions,
        onShowIconDialog = { showIconDialog = true },
        onShowLearningChoices = {
            learningChoices = ConversationStore.allForUser(CurrentUserScope.id())
                .filter { CurrentUserScope.accepts(it) && it.contentIntent != null }
                .sortedByDescending { it.notificationPostTime }.map { it to it.snapshotToken }
        },
        onOpenAbout = onOpenAbout,
        onOpenDiagnostics = onOpenDiagnostics,
        privacyContent = privacyContent,
        aiContent = aiContent,
    )

    if (confirmDirectChat) DirectChatRiskDialog(
        onConfirm = {
            DirectChatTransition(
                writeLinkedFlags = { Prefs.setDirectChatEnabled(context, it) },
                cancelPendingLearning = ManualConversationLearning::cancelPending,
                cleanupLearnedRoutes = { ManualConversationLearning.forget(context) },
                removeActiveNotifications = { WeChatListenerService.cancelAll(context) },
            ).setEnabled(true)
            directChatEnabled = true
            confirmDirectChat = false
            Toast.makeText(context, "已开启，从下一条新消息起生效", Toast.LENGTH_LONG).show()
        },
        onDismiss = { confirmDirectChat = false },
    )
    if (showIconDialog) IconChoiceDialog(
        currentChoice = iconChoice,
        hasCustomIcon = state.hasCustomIcon,
        onChooseImage = actions.chooseCustomIcon,
        onConfirm = { actions.setIconChoice(it); showIconDialog = false },
        onDismiss = { showIconDialog = false },
    )
    learningChoices?.let { choices ->
        LearningChoicesDialog(
            choices = choices,
            onChoose = { conversation, token ->
                learningChoices = null
                actions.learnConversation(conversation, token)
            },
            onDismiss = { learningChoices = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    state: SettingsUiState,
    actions: SettingsActions,
    onShowIconDialog: () -> Unit,
    onShowLearningChoices: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    privacyContent: @Composable () -> Unit,
    aiContent: @Composable () -> Unit,
) {
    var pageName by rememberSaveable { mutableStateOf(SettingsPage.HOME.name) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val page = runCatching { SettingsPage.valueOf(pageName) }.getOrDefault(SettingsPage.HOME)
    fun open(target: SettingsPage) { pageName = target.name; searchQuery = "" }
    fun goHome() { pageName = SettingsPage.HOME.name }
    BackHandler(enabled = page != SettingsPage.HOME, onBack = ::goHome)

    AnimatedContent(
        targetState = page,
        transitionSpec = {
            if (targetState == SettingsPage.HOME) {
                GoogleSettingsTransitions.backward()
            } else {
                GoogleSettingsTransitions.forward()
            }
        },
        label = "SettingsPageTransition",
    ) { currentPage ->
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                if (currentPage != SettingsPage.HOME) {
                    TopAppBar(
                        title = { Text(currentPage.title) },
                        navigationIcon = {
                            IconButton(onClick = ::goHome) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                        },
                    )
                }
            },
        ) { innerPadding ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 420.dp),
                modifier = Modifier.fillMaxSize().consumeWindowInsets(innerPadding),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = innerPadding.calculateTopPadding() + if (currentPage == SettingsPage.HOME) 20.dp else 8.dp,
                    end = 16.dp,
                    bottom = innerPadding.calculateBottomPadding() + 32.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (currentPage) {
                    SettingsPage.HOME -> {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                Text("设置", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp))
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    placeholder = { Text("搜索设置") },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(32.dp),
                                )
                                if (searchQuery.isBlank()) IntroCard()
                            }
                        }
                        val entries = listOf(
                            SettingsHomeEntry(SettingsPage.PERMISSIONS, "权限状态", if (state.listenerGranted && (!state.showPostPermission || state.postGranted)) "通知权限均已就绪" else "有权限需要处理", Icons.Default.Security, "权限 通知使用权 发送通知"),
                            SettingsHomeEntry(SettingsPage.CORE, "通知功能", "CallStyle、回复、Android Auto、群聊", Icons.Default.Notifications, "核心 CallStyle 回复 Android Auto 群聊"),
                            SettingsHomeEntry(SettingsPage.PRIVACY, "隐私与本地记录", "本地加密记录与保留策略", Icons.Default.Security, "隐私 记录 本地 加密"),
                            SettingsHomeEntry(SettingsPage.AI, "AI Provider", "模型、端点与 API Key", Icons.Default.AutoAwesome, "AI Provider 模型 API"),
                            SettingsHomeEntry(SettingsPage.BACKGROUND, "后台可靠性", "保活、电池优化与应用详情", Icons.Default.BatterySaver, "后台 保活 电池"),
                            SettingsHomeEntry(SettingsPage.BUBBLES, "气泡聊天", "气泡内直达微信会话", Icons.Default.ChatBubble, "气泡 聊天 直达"),
                            SettingsHomeEntry(SettingsPage.APPEARANCE, "外观", "头像兼容与通知图标", Icons.Default.Palette, "外观 头像 图标"),
                            SettingsHomeEntry(SettingsPage.DIAGNOSTICS, "诊断与学习", "诊断、会话学习与监听恢复", Icons.Default.BugReport, "诊断 学习 监听"),
                        )
                        val filtered = entries.filter { searchQuery.isBlank() || (it.title + it.summary + it.keywords).contains(searchQuery.trim(), true) }
                        filtered.forEachIndexed { index, entry ->
                            item {
                                SettingsCategoryRow(
                                    entry = entry,
                                    colorIndex = index,
                                    onClick = { open(entry.page) },
                                )
                            }
                        }
                        if (searchQuery.isBlank() || "关于 版本 许可".contains(searchQuery.trim(), true)) item { AboutSection(onOpenAbout) }
                        if (filtered.isEmpty() && searchQuery.isNotBlank() && !"关于 版本 许可".contains(searchQuery.trim(), true)) item(span = { GridItemSpan(maxLineSpan) }) {
                            Text("未找到相关设置", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
                        }
                    }
                    SettingsPage.PERMISSIONS -> item { PermissionsSection(state, actions) }
                    SettingsPage.CORE -> item { CoreSection(state, actions) }
                    SettingsPage.PRIVACY -> item { privacyContent() }
                    SettingsPage.AI -> item { aiContent() }
                    SettingsPage.BACKGROUND -> item { KeepAliveSection(state, actions) }
                    SettingsPage.BUBBLES -> item { DirectChatSection(state, actions) }
                    SettingsPage.APPEARANCE -> item { AppearanceSection(state, actions, onShowIconDialog) }
                    SettingsPage.DIAGNOSTICS -> item { DiagnosticsSection(state, actions, onShowLearningChoices, onOpenDiagnostics) }
                }
            }
        }
    }
}

private data class SettingsHomeEntry(
    val page: SettingsPage,
    val title: String,
    val summary: String,
    val icon: ImageVector,
    val keywords: String,
)

@Composable
private fun SettingsCategoryRow(entry: SettingsHomeEntry, colorIndex: Int, onClick: () -> Unit) {
    // Google Settings-style categorical colors stay distinguishable even when
    // Material You derives a nearly monochrome palette from the wallpaper.
    val colors = listOf(
        Color(0xFF1A73E8), // Google blue
        Color(0xFFD93025), // red
        Color(0xFF188038), // green
        Color(0xFF9334E6), // purple
        Color(0xFFE8710A), // orange
        Color(0xFF007B83), // teal
        Color(0xFFC2185B), // pink
        Color(0xFF5F6368), // neutral diagnostics
    )
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        ListItem(
            headlineContent = { Text(entry.title, fontWeight = FontWeight.SemiBold) },
            supportingContent = { Text(entry.summary) },
            leadingContent = { SettingsIcon(entry.icon, colors[colorIndex % colors.size]) },
            trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
            colors = transparentListItemColors(),
            modifier = Modifier.padding(vertical = 6.dp),
        )
    }
}
@Composable
private fun IntroCard() {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsIcon(Icons.Default.AutoAwesome, Color(0xFF9334E6))
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("微信通知进化", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("让微信通知更现代、更原生", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "MessagingStyle、CallStyle、Android Auto 与气泡会话均在本地处理。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@Composable
private fun PermissionsSection(state: SettingsUiState, actions: SettingsActions) {
    SectionCard("") {
        PermissionItem("通知使用权", state.listenerGranted, "允许读取并改写微信通知", actions.openListenerSettings)
        if (state.showPostPermission) {
            HorizontalDivider()
            PermissionItem("发送通知", state.postGranted, "允许显示进化版通知", actions.requestPostPermission)
        }
    }
}

@Composable
private fun CoreSection(state: SettingsUiState, actions: SettingsActions) {
    SectionCard("") {
        SwitchItem("总开关", "关闭后不再进化新通知，并清除已有进化版通知", state.enabled, actions.setEnabled)
        HorizontalDivider()
        SwitchItem(
            "通话 CallStyle",
            "默认开启。为微信语音/视频通话显示系统 CallStyle；关闭后仅保留微信原生通话通知。",
            state.callStyleEnabled,
            actions.setCallStyleEnabled,
        )
        HorizontalDivider()
        SwitchItem("直接回复", "依赖微信在原通知中提供回复入口；兼容模拟回复也受此开关控制", state.replyEnabled, actions.setReplyEnabled)
        HorizontalDivider()
        Text(
            "Android Auto 兼容动作（模拟）",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        IconRadioItem(
            "自动",
            "连接 Android Auto / Automotive 时开启，断开时关闭（默认）",
            state.androidAutoCompatMode == Prefs.ANDROID_AUTO_MODE_AUTO,
        ) { actions.setAndroidAutoCompatMode(Prefs.ANDROID_AUTO_MODE_AUTO) }
        IconRadioItem(
            "开启",
            "始终提供模拟回复与模拟已读，不随车机连接状态改变",
            state.androidAutoCompatMode == Prefs.ANDROID_AUTO_MODE_ON,
        ) { actions.setAndroidAutoCompatMode(Prefs.ANDROID_AUTO_MODE_ON) }
        IconRadioItem(
            "关闭",
            "始终关闭模拟动作，只使用微信通知公开的真实操作",
            state.androidAutoCompatMode == Prefs.ANDROID_AUTO_MODE_OFF,
        ) { actions.setAndroidAutoCompatMode(Prefs.ANDROID_AUTO_MODE_OFF) }
        HorizontalDivider()
        SwitchItem("群聊进化", "关闭后群聊通知保持原样", state.groupEnabled, actions.setGroupEnabled)
        Text(
            "真实回复/已读入口始终优先且行为不变；兼容动作只补缺失项。它不能绕过 Android Auto 对侧载应用的“未知来源”或 Play 所有权信任过滤。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun KeepAliveSection(state: SettingsUiState, actions: SettingsActions) {
    SectionCard("") {
        SwitchItem(
            "前台保活（可选）",
            "默认关闭。开启会显示常驻低优先级通知，并启用系统调度健康检查与断线监听重绑定；只能提高存活率，不能保证不被系统终止。",
            state.keepAliveEnabled,
            actions.setKeepAliveEnabled,
        )
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "请在厂商系统设置中同时允许本应用自启动、后台运行，并将电池策略设为不优化。这里不会自动申请电池优化白名单。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = actions.openBatteryOptimization,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("打开电池优化设置") }
            TextButton(onClick = actions.openAppDetails, modifier = Modifier.fillMaxWidth()) {
                Text("打开应用详情")
            }
        }
    }
}

@Composable
private fun DirectChatSection(state: SettingsUiState, actions: SettingsActions) {
    SectionCard("") {
        SwitchItem(
            "气泡内直达聊天",
            "仅影响下一条新消息；遇到尚未学习的新会话时，自动学习仍可能短暂打开微信",
            state.directChatEnabled,
            actions.setDirectChatEnabled,
        )
        Text(
            "是否显示气泡及能否嵌入聊天由 Android、系统桌面与微信版本共同决定。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun AppearanceSection(
    state: SettingsUiState,
    actions: SettingsActions,
    onShowIconDialog: () -> Unit,
) {
    SectionCard("") {
        SwitchItem(
            "圆形头像兼容",
            "默认开启。把微信方形头像中心裁剪成圆形透明位图，改善部分厂商的通知头像显示；关闭后使用微信原头像。",
            state.circularAvatarEnabled,
            actions.setCircularAvatarEnabled,
        )
        HorizontalDivider()
        ListItem(
            headlineContent = { Text("通知小图标") },
            supportingContent = { Text("修改状态栏小图标；头像角标由系统绘制，无法保证同步改变") },
            trailingContent = {
                Button(onClick = onShowIconDialog) {
                    Text(when (state.iconChoice) {
                        Prefs.ICON_WECHAT -> "微信图标"
                        Prefs.ICON_CUSTOM -> "自定义"
                        else -> "默认"
                    })
                }
            },
            colors = transparentListItemColors(),
        )
    }
}

@Composable
private fun DiagnosticsSection(
    state: SettingsUiState,
    actions: SettingsActions,
    onShowLearningChoices: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    SectionCard("") {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth()) {
                Text("打开诊断中心")
            }
            Text("逐项自检、厂商后台/气泡引导、重新绑定与脱敏报告", style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            FilledTonalButton(
                onClick = onShowLearningChoices,
                enabled = !state.learningBusy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("手动学习会话（会打开微信）") }
            Text(state.learningStatus, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(
                onClick = actions.refreshLearning,
                enabled = !state.learningBusy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("刷新当前通知 / shortcut（不打开微信）") }
            TextButton(onClick = actions.forgetLearning, modifier = Modifier.fillMaxWidth()) {
                Text("清除学习结果")
            }
            HorizontalDivider()
            OutlinedButton(onClick = actions.rebindListener, modifier = Modifier.fillMaxWidth()) {
                Text("重新绑定监听服务")
            }
            Text(
                "Main_User 随系统 Shortcut 保存在本机，用于已明确启用的气泡直达；不写入日志或导出。本应用私有存储只持久保存随机盐和不可逆 HMAC 身份。覆盖更新后身份保持，卸载重装会重置。既有随机会话升级后可能需要最后设置一次优先级。",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "仅隔离标准独立 Android 用户或工作资料；ColorOS 同用户分身无法可靠区分，请将主微信设为默认打开。已知限制：回复与标为已读取决于微信通知入口；群聊判定采用“发送者：内容”启发式；不做表情翻译。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun AboutSection(onOpenAbout: () -> Unit) {
    SectionCard(stringResource(R.string.settings_other_title), icon = Icons.Default.Info, iconColor = MaterialTheme.colorScheme.secondary) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.about_title)) },
            supportingContent = { Text(stringResource(R.string.settings_about_summary)) },
            modifier = Modifier
                .clickable(onClick = onOpenAbout)
                .semantics { role = Role.Button },
            colors = transparentListItemColors(),
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    warning: Boolean = false,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column {
            if (title.isNotBlank()) {
                Row(
                    Modifier.padding(start = 18.dp, top = 18.dp, end = 18.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    icon?.let { SettingsIcon(it, iconColor) }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        subtitle?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            content()
        }
    }
}

@Composable
private fun SettingsIcon(icon: ImageVector, color: Color) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.18f)),
            shape = CircleShape,
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
private fun PermissionItem(label: String, granted: Boolean, description: String, onAction: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = {
            Column {
                Text(description)
                Text(
                    if (granted) "已授予" else "未授予",
                    color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        },
        leadingContent = {
            SettingsIcon(
                if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
                if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        },
        trailingContent = {
            if (!granted) FilledTonalButton(onClick = onAction) { Text("去设置") }
        },
        colors = transparentListItemColors(),
    )
}

@Composable
private fun SwitchItem(
    label: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = { Text(description) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier
            .clickable { onCheckedChange(!checked) }
            .semantics { role = Role.Switch },
        colors = transparentListItemColors(),
    )
}

@Composable
private fun transparentListItemColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

@Composable
private fun DirectChatRiskDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("开启气泡内直达聊天？") },
        text = {
            Text("确认开启时只保存开关，不刷新现有通知或 shortcut，也不会立即打开微信；功能从下一条新消息起生效。遇到尚未学习的新会话时，自动学习仍可能短暂打开微信并影响未读状态。每条新通知最多触发一次；进程内至少间隔 60 秒、每小时最多 6 次。忙碌、限频、超时、发送失败或无有效回调时不在同一通知内循环，下一条新通知可重试。系统必须允许本应用显示气泡。Main_User 随系统 Shortcut 保存在本机，不写入日志或导出；本应用私有存储仅持久保存不可逆身份。关闭会立即失效在途结果，并取消当前进化通知以避免厂商系统触发旧气泡；请等待下一条新消息。")
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("了解风险并开启") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun IconChoiceDialog(
    currentChoice: String,
    hasCustomIcon: Boolean,
    onChooseImage: () -> Unit,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by rememberSaveable(currentChoice) { mutableStateOf(currentChoice) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("通知小图标") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                IconRadioItem("默认", "微信原始通知的小图标", selected == Prefs.ICON_DEFAULT) {
                    selected = Prefs.ICON_DEFAULT
                }
                IconRadioItem("微信图标", "透明背景、白色微信样式双气泡", selected == Prefs.ICON_WECHAT) {
                    selected = Prefs.ICON_WECHAT
                }
                if (hasCustomIcon) {
                    IconRadioItem("自定义", "使用已保存的图片", selected == Prefs.ICON_CUSTOM) {
                        selected = Prefs.ICON_CUSTOM
                    }
                }
                TextButton(onClick = onChooseImage) { Text("选择自定义图片") }
                Text(
                    "透明图片使用透明度；不透明图片以亮度作为遮罩（白色显示，黑色透明）。选择成功后立即应用。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(selected) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun IconRadioItem(label: String, description: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = { Text(description) },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        modifier = Modifier
            .clickable(onClick = onClick)
            .semantics { role = Role.RadioButton },
        colors = transparentListItemColors(),
    )
}

@Composable
private fun LearningChoicesDialog(
    choices: List<Pair<Conversation, String>>,
    onChoose: (Conversation, String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择会话并打开微信") },
        text = {
            Column(
                Modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("点击会发送一次该通知原始入口并打开微信。只读取回调 Main_User；返回后请刷新 shortcut。")
                if (choices.isEmpty()) Text("没有当前通知，请等待新通知后再试。")
                choices.forEach { (conversation, token) ->
                    FilledTonalButton(
                        onClick = { onChoose(conversation, token) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("学习并打开：${conversation.title}") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

internal fun isListenerGranted(context: Context): Boolean {
    val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        ?: return false
    val component = ComponentName(context, WeChatListenerService::class.java).flattenToString()
    return flat.split(":").any { it == component }
}

private fun isPostGranted(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}

private val previewState = SettingsUiState(
    listenerGranted = true,
    postGranted = false,
    showPostPermission = true,
    enabled = true,
    callStyleEnabled = true,
    replyEnabled = true,
    androidAutoCompatMode = Prefs.ANDROID_AUTO_MODE_AUTO,
    groupEnabled = true,
    keepAliveEnabled = false,
    directChatEnabled = false,
    circularAvatarEnabled = true,
    iconChoice = Prefs.ICON_DEFAULT,
    hasCustomIcon = false,
    learningBusy = false,
    learningStatus = "等待操作",
)

@Preview(name = "Phone", widthDp = 412, heightDp = 892, showBackground = true)
@Preview(name = "Tablet", widthDp = 840, heightDp = 900, showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    WeChatNotifyEvoTheme(dynamicColor = false) {
        SettingsScreen(previewState, SettingsActions(), {}, {}, {}, {}, {}, {})
    }
}
