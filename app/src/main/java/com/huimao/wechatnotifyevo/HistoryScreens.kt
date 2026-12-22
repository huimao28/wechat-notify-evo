@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.huimao.wechatnotifyevo

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.text.DateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Date

object HomeGreetingPolicy {
    fun dateHeader(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val dt = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val weekday = when (dt.dayOfWeek) {
            DayOfWeek.MONDAY -> "星期一"
            DayOfWeek.TUESDAY -> "星期二"
            DayOfWeek.WEDNESDAY -> "星期三"
            DayOfWeek.THURSDAY -> "星期四"
            DayOfWeek.FRIDAY -> "星期五"
            DayOfWeek.SATURDAY -> "星期六"
            DayOfWeek.SUNDAY -> "星期日"
        }
        return "${dt.year}年${dt.monthValue}月${dt.dayOfMonth}日$weekday"
    }

    fun greeting(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val hour = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone).hour
        return when (hour) {
            in 0..5 -> "夜深了"
            in 6..10 -> "早上好"
            in 11..13 -> "中午好"
            in 14..17 -> "下午好"
            else -> "晚上好"
        }
    }
}

@Composable
fun HomeScreen(
    state: HistoryUiState,
    onToggleRecording: (Boolean) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onOpenAi: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    var listenerGranted by remember { mutableStateOf(isListenerGranted(context)) }
    var listenerConnected by remember { mutableStateOf(WeChatListenerService.isListenerConnected()) }
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        listenerGranted = isListenerGranted(context)
        listenerConnected = WeChatListenerService.isListenerConnected()
        nowMillis = System.currentTimeMillis()
    }

    val dateHeader = remember(nowMillis) { HomeGreetingPolicy.dateHeader(nowMillis) }
    val greeting = remember(nowMillis) { HomeGreetingPolicy.greeting(nowMillis) }
    val todayMessages = remember(state.todayConversations) { state.todayConversations.sumOf { it.messageCount } }
    val todayCount = state.todayConversations.size
    val latestToday = state.todayConversations.firstOrNull()
    val timeFormat = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 18.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = dateHeader,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = greeting,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = onOpenHistory) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.List,
                                contentDescription = "消息记录",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "设置",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                // Classing-inspired serene briefing card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shadowElevation = 6.dp,
                    tonalElevation = 1.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        val headline = when {
                            !listenerGranted -> "需要通知使用权"
                            !state.settings.enabled -> "本地记录未开启"
                            todayMessages == 0 -> "今日暂无新消息"
                            else -> "今日捕获 $todayMessages 条消息"
                        }
                        val subline = when {
                            !listenerGranted -> "授权后才能进化微信通知并同步捕获消息"
                            !state.settings.enabled -> "开启本地加密记录后，即可随时向 AI 提问"
                            todayMessages == 0 -> if (listenerConnected) "监听运行中 · 累计保存 ${state.stats.count} 条" else "监听待连接 · 累计保存 ${state.stats.count} 条"
                            else -> "今天共 $todayCount 个会话${if (listenerConnected) " · 监听已连接" else ""}"
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = headline,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = subline,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    when {
                                        !listenerGranted -> Modifier.clickable {
                                            runCatching {
                                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                            }
                                        }
                                        state.settings.enabled && latestToday != null -> Modifier.clickable {
                                            onOpenConversation(latestToday.stableId)
                                        }
                                        state.settings.enabled -> Modifier.clickable(onClick = onOpenHistory)
                                        else -> Modifier
                                    }
                                ),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            when {
                                !listenerGranted -> {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            "权限待处理",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                        Text(
                                            "点击前往开启通知使用权",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            "仅处理本机微信通知，不上传任何消息",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                !state.settings.enabled -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 18.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                "开启本地加密记录",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Text(
                                                "仅保存在本机并由 Keystore 加密",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Switch(
                                            checked = false,
                                            onCheckedChange = onToggleRecording,
                                        )
                                    }
                                }
                                latestToday != null -> {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = "最近活跃",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Text(
                                                text = timeFormat.format(Date(latestToday.lastTimestamp)),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Text(
                                                text = latestToday.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = "今日 ${latestToday.messageCount} 条消息 · 点击查看详情",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                else -> {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = "本地加密记录",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = "已就绪，等待微信新消息",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = if (state.stats.count > 0) "点击浏览过往 ${state.stats.count} 条记录" else "收到微信通知后会自动归档到这里",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Floating Classing-style "Ask AI" pill anchored at bottom
            Surface(
                onClick = onOpenAi,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .height(58.dp),
                shape = RoundedCornerShape(32.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                shadowElevation = 8.dp,
                tonalElevation = 2.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = if (todayMessages > 0) "询问今日 $todayMessages 条微信消息…" else "询问 微信消息助手",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun HistoryScreen(state: HistoryUiState, onRange: (HistoryRange) -> Unit, onOpen: (String) -> Unit, onLoadMore: () -> Unit, onClear: () -> Unit) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    if (confirmClear) ConfirmDialog("清空所有本地记录？", "此操作不可撤销。加密数据库中的全部消息会被删除。", "清空", { confirmClear = false; onClear() }, { confirmClear = false })
    ScreenList(title = "记录") {
        item(key = "filters", contentType = "filters") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HistoryRange.entries.forEach { range -> FilterChip(selected = state.range == range, onClick = { onRange(range) }, label = { Text(range.label) }) }
            }
        }
        state.error?.let { error -> item(key = "error", contentType = "error") { CryptoErrorCard(error, onClear) } }
        if (!state.settings.enabled) {
            item(key = "off", contentType = "empty") { EmptyCard("本地记录未开启", "前往设置或首页开启后，才会从新的进化通知开始记录。已有通知不会补录。") }
        } else if (state.conversations.isEmpty() && !state.loading && state.error == null) {
            item(key = "empty", contentType = "empty") { EmptyCard("暂无记录", "所选时间范围内还没有捕获到会话。") }
        }
        items(state.conversations, key = { it.stableId }, contentType = { "conversation" }) { conversation ->
            val formatter = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
            ListItem(
                headlineContent = { Text(conversation.title) },
                supportingContent = { Text("${formatter.format(Date(conversation.lastTimestamp))} · ${conversation.messageCount} 条${if (conversation.titleDecryptionFailed) " · 标题解密失败" else ""}") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onOpen(conversation.stableId) }.semantics { role = Role.Button },
            )
            HorizontalDivider()
        }
        if (state.hasMoreConversations) item(key = "more", contentType = "action") { FilledTonalButton(onClick = onLoadMore, enabled = !state.loading, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("加载更多会话") } }
        if (state.stats.count > 0) item(key = "clear", contentType = "action") { TextButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("清空所有本地记录") } }
    }
}

@Composable
fun HistoryDetailScreen(state: HistoryUiState, onBack: () -> Unit, onLoadMore: () -> Unit, onDelete: (String) -> Unit, onClear: () -> Unit) {
    val id = state.detailStableId ?: return
    var confirmDelete by rememberSaveable(id) { mutableStateOf(false) }
    val title = state.conversations.firstOrNull { it.stableId == id }?.title
        ?: state.todayConversations.firstOrNull { it.stableId == id }?.title
        ?: "会话记录"
    if (confirmDelete) ConfirmDialog("删除此会话？", "该会话的全部本地记录会被永久删除。", "删除", { confirmDelete = false; onDelete(id) }, { confirmDelete = false })
    Scaffold(topBar = { TopAppBar(title = { Text(title) }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }, actions = { TextButton(onClick = { confirmDelete = true }) { Text("删除") } }) }) { inner ->
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, top = inner.calculateTopPadding() + 8.dp, end = 16.dp, bottom = inner.calculateBottomPadding() + 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            state.error?.let { item(key = "error", contentType = "error") { CryptoErrorCard(it, onClear) } }
            items(state.detailMessages, key = { it.id }, contentType = { "message" }) { message -> MessageCard(message) }
            if (state.hasMoreMessages) item(key = "more", contentType = "action") { FilledTonalButton(onClick = onLoadMore, enabled = !state.loading, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("加载更早/更多消息") } }
        }
    }
}

@Composable
private fun MessageCard(message: StoredHistoryMessage) {
    val formatter = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Card(colors = CardDefaults.cardColors(containerColor = if (message.incoming) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(message.sender.ifBlank { message.title }, style = MaterialTheme.typography.labelLarge)
            Text(message.text, style = MaterialTheme.typography.bodyLarge)
            Text(formatter.format(Date(message.timestamp)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun HistoryPrivacySettingsCard(state: HistoryUiState, onEnabled: (Boolean) -> Unit, onRetention: (Retention) -> Unit, onExcluded: (Set<String>, Boolean) -> Unit, onClear: () -> Unit) {
    var retentionDialog by rememberSaveable { mutableStateOf(false) }
    var exclusionDialog by rememberSaveable { mutableStateOf(false) }
    var clearDialog by rememberSaveable { mutableStateOf(false) }
    if (retentionDialog) RetentionDialog(state.settings.retention, { retentionDialog = false; onRetention(it) }, { retentionDialog = false })
    if (exclusionDialog) ExclusionDialog(state.conversations, state.settings.excludedStableConversationIds, { ids, delete -> exclusionDialog = false; onExcluded(ids, delete) }, { exclusionDialog = false })
    if (clearDialog) ConfirmDialog("清空所有本地记录？", "设置会保留，但所有已记录消息会被删除。", "清空", { clearDialog = false; onClear() }, { clearDialog = false })
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column {
            ListItem(headlineContent = { Text("记录新消息") }, supportingContent = { Text("只记录成功生成的进化通知；排除会话不会写入") }, trailingContent = { Switch(state.settings.enabled, null) }, modifier = Modifier.clickable { onEnabled(!state.settings.enabled) })
            HorizontalDivider()
            ListItem(headlineContent = { Text("保留期") }, supportingContent = { Text(RetentionSelection.label(state.settings.retention)) }, modifier = Modifier.clickable { retentionDialog = true }.heightIn(min = 56.dp))
            ListItem(headlineContent = { Text("用量") }, supportingContent = { Text("${state.stats.count} / ${HistoryPolicy.MAX_ROWS} 条 · ${formatBytes(state.stats.encryptedBytes)} 加密内容") })
            ListItem(headlineContent = { Text("排除会话") }, supportingContent = { Text("已排除 ${state.settings.excludedStableConversationIds.size} 个；从已记录会话选择") }, modifier = Modifier.clickable { exclusionDialog = true }.heightIn(min = 56.dp))
            TextButton(onClick = { clearDialog = true }, enabled = state.stats.count > 0, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("清空本地记录") }
        }
    }
}

@Composable
private fun RetentionDialog(current: Retention, onSelect: (Retention) -> Unit, onDismiss: () -> Unit) { AlertDialog(onDismissRequest = onDismiss, title = { Text("选择保留期") }, text = { Column { RetentionSelection.values.forEach { value -> ListItem(headlineContent = { Text(RetentionSelection.label(value)) }, leadingContent = { RadioButton(current == value, onClick = { onSelect(value) }) }, modifier = Modifier.clickable { onSelect(value) }) } } }, confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }) }

@Composable
private fun ExclusionDialog(conversations: List<ConversationHistorySummary>, current: Set<String>, onSave: (Set<String>, Boolean) -> Unit, onDismiss: () -> Unit) {
    var selected by remember(current) { mutableStateOf(current) }
    var deleteExisting by rememberSaveable { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("排除会话") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("选中的会话今后不会记录。")
        if (conversations.isEmpty()) Text("暂无可选择的已记录会话。")
        conversations.forEach { item -> ListItem(headlineContent = { Text(item.title) }, leadingContent = { Checkbox(item.stableId in selected, onCheckedChange = null) }, modifier = Modifier.clickable { selected = if (item.stableId in selected) selected - item.stableId else selected + item.stableId }) }
        ListItem(headlineContent = { Text("排除并删除已有记录") }, supportingContent = { Text("保存时删除所有已选会话的已有消息") }, leadingContent = { Checkbox(deleteExisting, { deleteExisting = it }) }, modifier = Modifier.clickable { deleteExisting = !deleteExisting })
    } }, confirmButton = { Button(onClick = { onSave(selected, deleteExisting) }) { Text(if (deleteExisting) "确认并删除" else "保存") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable
private fun CryptoErrorCard(error: HistoryUiError, onClear: () -> Unit) { Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(if (error == HistoryUiError.KEY_UNAVAILABLE) "无法解密本地记录" else "读取本地记录失败", style = MaterialTheme.typography.titleMedium); Text("密钥可能已失效。为保护隐私，不会显示或导出密文。"); Button(onClick = onClear, modifier = Modifier.heightIn(min = 48.dp)) { Text("清除本地记录") } } } }
@Composable private fun EmptyCard(title: String, body: String) { Card { Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(title, style = MaterialTheme.typography.titleLarge); Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
@Composable private fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) { AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(body) }, confirmButton = { Button(onClick = onConfirm) { Text(confirm) } }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }) }
private fun formatBytes(bytes: Long): String = if (bytes < 1024) "$bytes B" else if (bytes < 1024 * 1024) "${bytes / 1024} KiB" else "${bytes / (1024 * 1024)} MiB"

@Composable
private fun ScreenList(title: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) { Scaffold(topBar = { TopAppBar(title = { Text(title) }) }) { inner -> LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, top = inner.calculateTopPadding() + 8.dp, end = 16.dp, bottom = inner.calculateBottomPadding() + 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content) } }

@Preview(name = "History Phone", widthDp = 412, heightDp = 892, showBackground = true)
@Preview(name = "History Tablet", widthDp = 840, heightDp = 900, showBackground = true)
@Composable private fun HistoryPreview() { WeChatNotifyEvoTheme(dynamicColor = false) { HistoryScreen(HistoryUiState(settings = HistorySettingsSnapshot(enabled = true), stats = HistoryStats(12, 2048), conversations = listOf(ConversationHistorySummary("demo", "家人群", 1_700_000_000_000, 12, false)), loading = false), {}, {}, {}, {}) } }
@Preview(name = "Home Preview", widthDp = 412, heightDp = 892, showBackground = true)
@Composable private fun HomePreview() { WeChatNotifyEvoTheme(dynamicColor = false) { HomeScreen(HistoryUiState(settings = HistorySettingsSnapshot(enabled = true), stats = HistoryStats(12, 2048), todayConversations = listOf(ConversationHistorySummary("demo", "产品研发群", 1_700_000_000_000, 8, false)), loading = false), {}, {}, {}, {}, {}) } }
