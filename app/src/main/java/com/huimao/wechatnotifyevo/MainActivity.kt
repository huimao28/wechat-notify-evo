@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.huimao.wechatnotifyevo

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NotificationFactory.ensureChannels(this)
        ConversationShortcuts.pruneOrphans(this)
        KeepAliveCoordinator.restoreIfEnabled(this)
        // Opening the app is an explicit diagnostic/retry trigger for any active
        // WeChat call already present before the listener process reconnected.
        WeChatListenerService.reconcileActiveCalls()
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContent { WeChatNotifyEvoTheme { AppContent() } }
    }
}

@Composable
private fun AppContent(
    historyViewModel: HistoryViewModel = viewModel(),
    aiViewModel: AiViewModel = viewModel(),
) {
    val historyState by historyViewModel.state.collectAsStateWithLifecycle()
    val aiState by aiViewModel.state.collectAsStateWithLifecycle()
    // One snapshot write per navigation event: NavDisplay can never observe an empty stack.
    val backStackSaver = remember { listSaver<List<AppRoute>, String>(
        save = { stack -> stack.map(AppRouteSavePolicy::encode) },
        restore = { saved -> saved.mapNotNull(AppRouteSavePolicy::decode).ifEmpty { listOf(HomeRoute) } },
    ) }
    var backStack by rememberSaveable(stateSaver = backStackSaver) { mutableStateOf<List<AppRoute>>(listOf(HomeRoute)) }
    var aiFocusSignal by remember { mutableStateOf(0) }
    val current = backStack.lastOrNull() ?: HomeRoute
    val selectedTab = TopLevelNavigationPolicy.tabFor(current)
    val imeVisible = WindowInsets.isImeVisible
    val defaultSuiteType = NavigationSuiteScaffoldDefaults.navigationSuiteType(currentWindowAdaptiveInfo())
    val showNavigationSuite = TopLevelNavigationPolicy.isTopLevel(current) && !imeVisible
    val layoutType = if (showNavigationSuite) defaultSuiteType else NavigationSuiteType.None

    fun switchTab(tab: TopLevelTab) {
        backStack = TopLevelNavigationPolicy.switchStack(backStack, tab)
        historyViewModel.closeConversation()
    }
    fun openDetail(route: AppRoute) {
        backStack = TopLevelNavigationPolicy.openDetail(backStack, route)
    }
    fun navigateBack() {
        if (backStack.size > 1) {
            if (backStack.last() is HistoryDetailRoute) historyViewModel.closeConversation()
            backStack = TopLevelNavigationPolicy.navigateBack(backStack)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        historyViewModel.onResume()
        aiViewModel.loadConversations()
    }

    NavigationSuiteScaffold(
        layoutType = layoutType,
        navigationSuiteItems = {
            TopLevelTab.entries.forEach { tab ->
                item(
                    selected = selectedTab == tab,
                    onClick = { switchTab(tab) },
                    icon = { Icon(tab.icon(), contentDescription = tab.label) },
                    label = { Text(tab.label) },
                )
            }
        },
    ) {
        NavDisplay(
            backStack = backStack,
            onBack = ::navigateBack,
            transitionSpec = {
                val isRootTabSwitch = initialState.previousEntries.isEmpty() && targetState.previousEntries.isEmpty()
                if (isRootTabSwitch) GoogleSettingsTransitions.tabSwitch() else GoogleSettingsTransitions.forward()
            },
            popTransitionSpec = { GoogleSettingsTransitions.backward() },
            predictivePopTransitionSpec = { GoogleSettingsTransitions.backward() },
            entryProvider = entryProvider {
                entry<HomeRoute> {
                    HomeScreen(
                        state = historyState,
                        onToggleRecording = historyViewModel::setRecordingEnabled,
                        onOpenHistory = { openDetail(HistoryRoute) },
                        onOpenConversation = { id ->
                            historyViewModel.openConversation(id)
                            openDetail(HistoryDetailRoute(id))
                        },
                        onOpenAi = {
                            aiFocusSignal++
                            switchTab(TopLevelTab.AI)
                        },
                        onAskPrompt = { prompt ->
                            switchTab(TopLevelTab.AI)
                            aiViewModel.sendQuestion(prompt)
                        },
                        onOpenSettings = { switchTab(TopLevelTab.SETTINGS) },
                    )
                }
                entry<HistoryRoute> {
                    HistoryScreen(
                        state = historyState,
                        onBack = ::navigateBack,
                        onOpen = { id ->
                            historyViewModel.openConversation(id)
                            openDetail(HistoryDetailRoute(id))
                        },
                        onLoadMore = historyViewModel::loadMoreConversations,
                        onClear = historyViewModel::clearAll,
                    )
                }
                entry<HistoryDetailRoute> {
                    HistoryDetailScreen(
                        state = historyState,
                        onBack = ::navigateBack,
                        onLoadMore = historyViewModel::loadMoreMessages,
                        onDelete = historyViewModel::deleteConversation,
                        onClear = historyViewModel::clearAll,
                    )
                }
                entry<AiRoute> {
                    AiSummaryScreen(
                        state = aiState,
                        actions = AiScreenActions(
                            setRange = aiViewModel::setRange,
                            selectProviderAndModel = aiViewModel::selectProviderAndModel,
                            toggleConversation = aiViewModel::toggleConversation,
                            selectAllConversations = aiViewModel::selectAllConversations,
                            clearConversationSelection = aiViewModel::clearConversationSelection,
                            preview = aiViewModel::preview,
                            sendQuestion = aiViewModel::sendQuestion,
                            stop = aiViewModel::cancel,
                            retryLast = aiViewModel::retryLastQuestion,
                            newChat = aiViewModel::newChat,
                            enableHistory = { historyViewModel.setRecordingEnabled(true) },
                            openProviders = { openDetail(ProviderListRoute) },
                        ),
                        focusSignal = aiFocusSignal,
                    )
                }
                entry<SettingsRouteKey> {
                    SettingsRoute(
                        onOpenAbout = { openDetail(AboutRoute) },
                        onOpenDiagnostics = { openDetail(DiagnosticsRouteKey) },
                        privacyContent = {
                            HistoryPrivacySettingsCard(
                                state = historyState,
                                onEnabled = historyViewModel::setRecordingEnabled,
                                onRetention = historyViewModel::setRetention,
                                onMaxRows = historyViewModel::setMaxRows,
                                onExcluded = historyViewModel::saveExcluded,
                                onClear = historyViewModel::clearAll,
                            )
                        },
                        aiContent = { ProviderSettingsSummary(aiState) { openDetail(ProviderListRoute) } },
                    )
                }
                entry<DiagnosticsRouteKey> { DiagnosticsRoute(onBack = ::navigateBack) }
                entry<ProviderListRoute> { ProviderListScreen(aiState, ::navigateBack, { openDetail(AddProviderChooseRoute) }, { openDetail(ProviderEditorRoute(it)) }) }
                entry<AddProviderChooseRoute> { AddProviderChooseScreen(::navigateBack) { openDetail(ProviderEditorRoute(preset = it.name)) } }
                entry<ProviderEditorRoute> { route -> ProviderEditorScreen(aiState, route.id, route.preset, ProviderEditorActions(aiViewModel::saveProvider, aiViewModel::deleteProvider, aiViewModel::clearProviderKey), ::navigateBack, { openDetail(ProviderModelsRoute(it)) }, { openDetail(ProviderQuickTestRoute(it)) }) }
                entry<ProviderModelsRoute> { route -> ProviderModelsScreen(aiState, route.providerId, ::navigateBack, { modelId, alias -> aiViewModel.addProviderModel(route.providerId, modelId, alias) }, aiViewModel::deleteProviderModel, aiViewModel::setDefaultModel, aiViewModel::refreshProviderModels) }
                entry<ProviderQuickTestRoute> { route -> ProviderQuickTestScreen(aiState, route.providerId, route.modelEntryId, ::navigateBack, aiViewModel::quickTest, aiViewModel::cancel) }
                entry<AboutRoute> { AboutScreen(onBack = ::navigateBack) }
            },
        )
    }
}

private fun TopLevelTab.icon(): ImageVector = when (this) {
    TopLevelTab.HOME -> Icons.Default.Home
    TopLevelTab.AI -> Icons.Default.AutoAwesome
    TopLevelTab.SETTINGS -> Icons.Default.Settings
}
