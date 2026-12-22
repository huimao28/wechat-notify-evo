/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2025-2026 OpenMinis contributors
 * Copyright (C) 2026 WeChat Notify Evo contributors
 */
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.huimao.wechatnotifyevo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class AiScreenActions(
    val setRange: (AiRange) -> Unit,
    val selectProviderAndModel: (String, String?) -> Unit,
    val toggleConversation: (String) -> Unit,
    val selectAllConversations: () -> Unit,
    val clearConversationSelection: () -> Unit,
    val preview: () -> Unit,
    val sendQuestion: (String) -> Unit,
    val stop: () -> Unit,
    val retryLast: () -> Unit,
    val newChat: () -> Unit,
    val enableHistory: () -> Unit,
    val openProviders: () -> Unit,
)

@Composable
fun AiSummaryScreen(
    state: AiUiState,
    actions: AiScreenActions,
    focusSignal: Int = 0,
) {
    val context = LocalContext.current
    var input by rememberSaveable { mutableStateOf("") }
    var showScopeSheet by rememberSaveable { mutableStateOf(false) }
    var showModelSheet by rememberSaveable { mutableStateOf(false) }
    var showRawPreview by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    LaunchedEffect(state.chatTurns.size, state.streamingText.length, state.sending) {
        val totalItems = state.chatTurns.size + if (state.sending) 1 else 0
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    fun submitCurrent() {
        val text = input.trim()
        if (text.isEmpty() || state.sending) return
        if (!state.config.configured) {
            Toast.makeText(context, "请先配置 AI Provider 与模型", Toast.LENGTH_SHORT).show()
            showModelSheet = true
            return
        }
        input = ""
        actions.sendQuestion(text)
    }

    if (showRawPreview) {
        AlertDialog(
            onDismissRequest = { showRawPreview = false },
            title = {
                Text(
                    if (state.prepared.messages.isNotEmpty()) {
                        "范围原文（${state.prepared.conversationCount} 会话 · ${state.prepared.messages.size} 条）"
                    } else "范围原文"
                )
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (state.loading) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("正在解密预览…", style = MaterialTheme.typography.bodyMedium)
                        }
                    } else if (state.prepared.prompt.isBlank()) {
                        Text(
                            text = if (!state.historyEnabled) "本地记录尚未开启。" else "所选范围内暂无可发送消息。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        SelectionContainer {
                            Text(state.prepared.prompt, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRawPreview = false }) { Text("关闭") }
            },
        )
    }

    if (showScopeSheet) {
        ModalBottomSheet(onDismissRequest = { showScopeSheet = false }) {
            ScopeSheetContent(
                state = state,
                onRange = actions.setRange,
                onToggle = actions.toggleConversation,
                onSelectAll = actions.selectAllConversations,
                onClear = actions.clearConversationSelection,
                onPreview = {
                    showScopeSheet = false
                    actions.preview()
                    showRawPreview = true
                },
                onClose = { showScopeSheet = false },
            )
        }
    }

    if (showModelSheet) {
        ModalBottomSheet(onDismissRequest = { showModelSheet = false }) {
            ModelSheetContent(
                state = state,
                onSelect = { providerId, modelEntryId ->
                    actions.selectProviderAndModel(providerId, modelEntryId)
                    showModelSheet = false
                },
                onManageProviders = {
                    showModelSheet = false
                    actions.openProviders()
                },
            )
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                title = {
                    Text(
                        "AI 助手",
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                actions = {
                    TextButton(
                        onClick = {
                            actions.preview()
                            showRawPreview = true
                        },
                    ) {
                        Text("原文")
                    }
                    if (state.chatTurns.isNotEmpty() || state.sending) {
                        IconButton(onClick = actions.newChat) {
                            Icon(Icons.Default.Add, contentDescription = "新对话")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            // Compact transparent scope + model selector bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val scopeLabel = when {
                    !state.historyEnabled -> "本地记录未开启"
                    state.selectedConversationCount == 0 -> "${state.range.label} · 未选会话"
                    else -> "${state.range.label} · ${state.selectedConversationCount} 会话 (${state.selectedMessageCount} 条)"
                }
                AssistChip(
                    onClick = { showScopeSheet = true },
                    label = { Text(scopeLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    trailingIcon = { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp)) },
                )

                val modelLabel = if (state.config.configured) {
                    "${state.config.providerName} · ${state.config.model}"
                } else {
                    "配置 AI 模型"
                }
                AssistChip(
                    onClick = { showModelSheet = true },
                    label = { Text(modelLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    trailingIcon = { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp)) },
                )
            }

            if (state.chatTurns.isEmpty() && !state.sending) {
                EmptyChatStage(
                    modifier = Modifier.weight(1f),
                    state = state,
                    onQuickPrompt = { prompt ->
                        if (!state.config.configured) {
                            Toast.makeText(context, "请先配置 AI Provider 与模型", Toast.LENGTH_SHORT).show()
                            showModelSheet = true
                        } else {
                            actions.sendQuestion(prompt)
                        }
                    },
                    onEnableHistory = actions.enableHistory,
                    onOpenProviders = actions.openProviders,
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(state.chatTurns, key = { it.id }) { turn ->
                        ChatTurnBubble(
                            turn = turn,
                            onCopy = {
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("AI 回复", turn.text))
                                Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
                            },
                            onShare = { shareSummary(context, turn.text) },
                            onRetry = actions.retryLast,
                        )
                    }
                    if (state.sending) {
                        item(key = "streaming") {
                            StreamingAssistantBubble(text = state.streamingText)
                        }
                    }
                }
            }

            // Classing-inspired floating pill input bar
            FloatingChatInputBar(
                value = input,
                onValueChange = { input = it },
                placeholder = if (state.chatTurns.isEmpty()) "问问${state.range.label}的消息…" else "继续追问…",
                sending = state.sending,
                canSend = input.isNotBlank(),
                focusRequester = focusRequester,
                onSend = ::submitCurrent,
                onStop = actions.stop,
            )
        }
    }
}

@Composable
private fun EmptyChatStage(
    modifier: Modifier,
    state: AiUiState,
    onQuickPrompt: (String) -> Unit,
    onEnableHistory: () -> Unit,
    onOpenProviders: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "你想了解哪些微信消息？",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (state.config.configured) {
                    "提问将直接按上方所选范围发送至 ${state.config.providerName}（${state.config.endpointHost}），对话仅保存在内存。"
                } else {
                    "使用你自己的 OpenAI-compatible 模型进行问答与总结，对话不落盘。"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!state.config.configured) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("尚未配置 AI Provider", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "支持 OpenAI、DeepSeek、OpenRouter 或任意 OpenAI-compatible 接口。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onOpenProviders) {
                        Text("前往配置模型")
                    }
                }
            }
        } else if (!state.historyEnabled) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("本地加密记录未开启", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "开启后应用会本地加密保存新捕获的微信通知，AI 才能基于你的消息回答问题。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(onClick = onEnableHistory) {
                        Text("立即开启本地记录")
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "试试这样问",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AiChatPromptPolicy.QUICK_PROMPTS.forEach { prompt ->
                Surface(
                    onClick = { onQuickPrompt(prompt) },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatTurnBubble(
    turn: AiChatTurn,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRetry: () -> Unit,
) {
    if (turn.role == AiChatRole.USER) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 310.dp),
            ) {
                SelectionContainer {
                    Text(
                        text = turn.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp),
                color = if (turn.isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    if (turn.isError) {
                        Text(
                            text = turn.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    } else {
                        SelectionContainer {
                            MarkdownText(
                                markdown = turn.text,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (turn.isError) {
                    TextButton(onClick = onRetry) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重试")
                    }
                } else {
                    IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = "复制回复",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onShare, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Default.Share,
                            contentDescription = "分享回复",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamingAssistantBubble(text: String) {
    Surface(
        shape = RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (text.isBlank()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(
                        text = "正在阅读消息并思考…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                MarkdownText(
                    markdown = "$text▍",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun FloatingChatInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    sending: Boolean,
    canSend: Boolean,
    focusRequester: FocusRequester,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        shape = RoundedCornerShape(30.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shadowElevation = 6.dp,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                )
            }
            if (sending) {
                FilledIconButton(
                    onClick = onStop,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "停止生成", modifier = Modifier.size(20.dp))
                }
            } else {
                FilledIconButton(
                    onClick = onSend,
                    enabled = canSend,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ScopeSheetContent(
    state: AiUiState,
    onRange: (AiRange) -> Unit,
    onToggle: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onPreview: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("消息范围", style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "关闭") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AiRange.entries.forEach { range ->
                FilterChip(
                    selected = state.range == range,
                    onClick = { onRange(range) },
                    label = { Text(range.label) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "已选 ${state.selectedConversationCount} / ${state.conversations.size} 个会话",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row {
                TextButton(onClick = onSelectAll) { Text("全选") }
                TextButton(onClick = onClear) { Text("清空") }
                TextButton(onClick = onPreview) { Text("预览原文") }
            }
        }
        HorizontalDivider()
        if (state.conversations.isEmpty()) {
            Text(
                text = if (!state.historyEnabled) "本地记录未开启。" else "所选时间范围内暂无已捕获会话。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
            ) {
                items(state.conversations, key = { it.stableId }) { conv ->
                    val checked = conv.stableId in state.selectedIds
                    ListItem(
                        headlineContent = { Text(conv.title) },
                        supportingContent = { Text("${conv.messageCount} 条消息") },
                        leadingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                        modifier = Modifier.clickable { onToggle(conv.stableId) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelSheetContent(
    state: AiUiState,
    onSelect: (String, String?) -> Unit,
    onManageProviders: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("选择 AI 模型", style = MaterialTheme.typography.titleLarge)
        val enabledProviders = state.providers.filter { it.enabled }
        if (enabledProviders.isEmpty()) {
            Text(
                "还没有可用的 AI Provider，点击下方按钮添加。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
            ) {
                enabledProviders.forEach { provider ->
                    item(key = "hdr-${provider.id}") {
                        Text(
                            text = "${provider.displayName} · ${provider.endpointHost.orEmpty()}${if (!provider.hasApiKey) "（未配 Key）" else ""}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                        )
                    }
                    val models = provider.models.filter { it.enabled }
                    if (models.isEmpty()) {
                        item(key = "default-${provider.id}") {
                            val selected = state.config.providerId == provider.id
                            ListItem(
                                headlineContent = { Text(provider.modelId.ifBlank { "默认模型" }) },
                                trailingContent = { if (selected) Icon(Icons.Default.Check, contentDescription = "当前选中") },
                                modifier = Modifier.clickable { onSelect(provider.id, null) },
                            )
                        }
                    } else {
                        items(models, key = { it.id }) { model ->
                            val selected = state.config.providerId == provider.id &&
                                (state.config.modelEntryId == model.id || state.config.model == model.modelId)
                            ListItem(
                                headlineContent = { Text(model.alias?.takeIf { it.isNotBlank() } ?: model.modelId) },
                                supportingContent = model.alias?.takeIf { it.isNotBlank() }?.let { { Text(model.modelId) } },
                                trailingContent = { if (selected) Icon(Icons.Default.Check, contentDescription = "当前选中") },
                                modifier = Modifier.clickable { onSelect(provider.id, model.id) },
                            )
                        }
                    }
                }
            }
        }
        OutlinedButton(
            onClick = onManageProviders,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text("管理 Provider 与 API Key")
        }
    }
}

/** Lightweight zero-dependency Markdown renderer for AI replies (headings, bold, inline code, lists, quotes). */
@Composable
internal fun MarkdownText(markdown: String, modifier: Modifier = Modifier) {
    val lines = remember(markdown) { markdown.replace("\r\n", "\n").split('\n') }
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val quoteColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEach { rawLine ->
            val trimmed = rawLine.trim()
            when {
                trimmed.isEmpty() -> Spacer(Modifier.height(2.dp))
                trimmed.startsWith("### ") -> Text(
                    text = parseInlineMarkdown(trimmed.removePrefix("### "), codeBg),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                trimmed.startsWith("## ") -> Text(
                    text = parseInlineMarkdown(trimmed.removePrefix("## "), codeBg),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                trimmed.startsWith("# ") -> Text(
                    text = parseInlineMarkdown(trimmed.removePrefix("# "), codeBg),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("•", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text(
                        text = parseInlineMarkdown(trimmed.drop(2), codeBg),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                }
                trimmed.startsWith("> ") -> Text(
                    text = parseInlineMarkdown(trimmed.removePrefix("> "), codeBg),
                    style = MaterialTheme.typography.bodyMedium,
                    color = quoteColor,
                    modifier = Modifier.padding(start = 10.dp),
                )
                else -> Text(
                    text = parseInlineMarkdown(rawLine, codeBg),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

private fun parseInlineMarkdown(
    text: String,
    codeBackground: androidx.compose.ui.graphics.Color,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(text.substring(i + 2, end))
                    pop()
                    i = end + 2
                } else {
                    append("**")
                    i += 2
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground))
                    append(" ${text.substring(i + 1, end)} ")
                    pop()
                    i = end + 1
                } else {
                    append('`')
                    i++
                }
            }
            else -> {
                append(text[i])
                i++
            }
        }
    }
}

private fun shareSummary(context: Context, summary: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, summary)
    context.startActivity(Intent.createChooser(intent, "分享 AI 回复"))
}
