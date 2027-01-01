// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.Lifecycle
import runtime.mobileagent.openGuidedEditor
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import runtime.mobileagent.resolveRequestInspectorAvailability
import runtime.mobileagent.requestInspectorEnabled
import runtime.mobileagent.MobileAgentApp
import runtime.mobileagent.ShellViewModel
import runtime.mobileagent.WorkspacePickerTarget
import runtime.mobileagent.WorkspacePickerViewModel
import runtime.mobileagent.domain.WorkspaceIntent
import runtime.mobileagent.domain.WorkspaceTarget
import runtime.mobileagent.domain.isRootAuthority
import androidx.compose.ui.res.stringResource
import runtime.mobileagent.feature.chat.ConversationFindState
import runtime.mobileagent.feature.agents.WorkspacePickerActions
import runtime.mobileagent.feature.agents.WorkspacePickerAttachPhaseUi
import runtime.mobileagent.feature.agents.WorkspacePickerScreen
import runtime.mobileagent.feature.settings.PhoneControlPage
import runtime.mobileagent.feature.settings.R as SettingsR
import runtime.mobileagent.integration.RootWorkspaceUiPort
import runtime.mobileagent.workspace.CanonicalWorkspaceCoordinator
import runtime.mobileagent.workspace.WorkspaceSelectionOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The application shell owns navigation state and long-running ViewModels. Chat,
 * its inspector, and knowledge import staging deliberately share shell-scoped
 * instances so route changes cannot cancel active work or lose its progress.
 */
@Composable
internal fun MainApp(onMoveTaskToBack: () -> Unit = {}) {
    val app = LocalContext.current.applicationContext as MobileAgentApp
    val shellVm: ShellViewModel = viewModel()
    val quickStartStep by shellVm.quickStartStep.collectAsState()
    val quickStartCollapsed by shellVm.quickStartCollapsed.collectAsState()
    val quickStartRefreshing by shellVm.quickStartAwaitingRefresh.collectAsState()
    val shellOwner = checkNotNull(LocalViewModelStoreOwner.current) { "MainApp requires a stable shell ViewModelStoreOwner" }
    val chatVm: runtime.mobileagent.ChatViewModel = viewModel(viewModelStoreOwner = shellOwner)
    val knowledgeVm: runtime.mobileagent.KnowledgeViewModel = viewModel(viewModelStoreOwner = shellOwner)
    val worldBooksVm: runtime.mobileagent.WorldBooksViewModel = viewModel(viewModelStoreOwner = shellOwner)
    val navController = rememberNavController()
    val initialRoute = shellVm.route().takeIf { it in allAppRoutes } ?: AppRoutes.CHAT
    var route by rememberSaveable { mutableStateOf(initialRoute) }
    val draftState = rememberShellDraftState()
    val detailState = rememberShellDetailState()
    val pickerState = rememberShellWorkspacePickerState()
    var pendingAgentId by rememberSaveable { mutableStateOf<String?>(null) }
    var setupRoute by rememberSaveable { mutableStateOf<String?>(null) }
    var inspectorReturnRoute by rememberSaveable { mutableStateOf(AppRoutes.CHAT) }
    var settingsRevision by remember { mutableIntStateOf(0) }
    var phoneShortcut by rememberSaveable { mutableStateOf<PhoneControlPage?>(null) }
    var pendingUpdateCheck by rememberSaveable { mutableStateOf(false) }
    var drawerOpen by rememberSaveable { mutableStateOf(false) }

    val workspacePickerFactory = remember(app.container.workspacePickerPort) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(WorkspacePickerViewModel::class.java))
                return WorkspacePickerViewModel(app, app.container.workspacePickerPort) as T
            }
        }
    }
    val workspacePickerVm: WorkspacePickerViewModel = viewModel(
        viewModelStoreOwner = shellOwner,
        factory = workspacePickerFactory,
    )
    val workspacePickerState by workspacePickerVm.state.collectAsState()
    // The chat picker owns the same foreground browser state holder as the Agent editor. It is
    // deliberately not stored in WorkspacePickerViewModel: the host emits only display-safe pages
    // and a late page must not resurrect a picker that was already closed.
    val pickerScope = rememberCoroutineScope()
    val pickerRootUiPort = remember(app.container.rootWorkspaceUiPort) {
        app.container.rootWorkspaceUiPort
    }
    val pickerRootDialogs = remember(pickerRootUiPort) {
        RootWorkspaceDialogState(pickerScope, pickerRootUiPort) { 0L }
    }
    val pickerAuthoritySnapshot = remember(pickerState.isOpen, settingsRevision) {
        runCatching { app.container.authorityQueryPort.snapshot() }.getOrNull()
    }
    val pickerRootAuthority =
        pickerAuthoritySnapshot?.selectedAuthority ?: runtime.mobileagent.domain.Authority.NONE
    val pickerRootShellConsentEnabled =
        pickerAuthoritySnapshot?.providerFor(pickerRootAuthority)?.rootShellConsentEnabled == true
    val rootBrowseFailedMessage =
        stringResource(runtime.mobileagent.feature.agents.R.string.agents_root_browse_failed)
    val rootShellSettingsHint =
        stringResource(runtime.mobileagent.feature.agents.R.string.agents_root_shell_settings_hint)
    val rootSettingsLabel = stringResource(SettingsR.string.sett_title)

    val workspaceSafLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        val uri = data?.data
        if (uri != null) {
            workspacePickerVm.onSafUriSelected(uri, data.flags)
        }
    }

    fun launchWorkspaceSaf() {
        workspaceSafLauncher.launch(
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
                )
            },
        )
    }

    fun closeWorkspacePicker() {
        pickerRootDialogs.invalidate()
        pickerState.close()
        workspacePickerVm.clearResult()
    }

    fun openWorkspacePicker(agentId: String?, threadId: String?, label: String) {
        pickerState.open(
            agentId?.takeIf { it.isNotBlank() },
            threadId?.takeIf { it.isNotBlank() },
            label.trim().ifBlank { "当前智能体" }.take(128),
        )
        drawerOpen = false
    }

    val currentEntry by navController.currentBackStackEntryAsState()
    // The requested route is authoritative. Observing an older back-stack
    // entry must never overwrite it while navigate() is still in progress.
    LaunchedEffect(route, currentEntry?.destination?.route) {
        val currentRoute = currentEntry?.destination?.route ?: return@LaunchedEffect
        if (currentRoute == route) return@LaunchedEffect
        navController.navigate(route) {
            popUpTo(navController.graph.startDestinationId) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun navigate(target: String) {
        if (target !in allAppRoutes || target == route) return
        if (pickerState.isOpen) closeWorkspacePicker()
        if (target != setupRoute) setupRoute = null
        if (target != AppRoutes.SETTINGS) phoneShortcut = null
        if (target == AppRoutes.INSPECTOR) inspectorReturnRoute = route
        detailState.clear()
        route = target
        shellVm.setRoute(target)
    }

    fun requestRoute(target: String) =
        draftState.requestRoute(target, route, ::navigate)

    fun requestEditorClose() =
        draftState.requestClose(route)

    fun openDrawerDestination(target: String) =
        openShellDrawerDestination(
            target = target,
            currentRoute = route,
            draftState = draftState,
            pickerState = pickerState,
            hasPhoneShortcut = phoneShortcut != null,
            onClosePicker = ::closeWorkspacePicker,
            onClearPhoneShortcut = { phoneShortcut = null },
            onNavigate = ::navigate,
        )

    fun registerEditorState(owner: String, dirty: Boolean, discard: (() -> Unit)?) =
        draftState.register(owner, dirty, discard, route)

    fun registerShellDetail(owner: String, title: String?, onBack: (() -> Unit)?) =
        detailState.register(owner, title, onBack, route)

    fun handleBack(compact: Boolean) {
        if (draftState.isEditorActiveFor(route)) {
            requestEditorClose()
            return
        }
        if (route == AppRoutes.INSPECTOR) chatVm.inspector(false)
        val target = appBackTarget(
            compact = compact,
            currentRoute = route,
            inspectorReturnRoute = inspectorReturnRoute,
            hasPreviousEntry = navController.previousBackStackEntry != null,
        )
        if (target != null && target != route) {
            requestRoute(target)
        } else if (route != AppRoutes.CHAT) {
            requestRoute(AppRoutes.CHAT)
        }
    }

    val settings = remember(settingsRevision) { app.container.settings.get() }
    // This is the accepted durable settings record, never a loading/default UI placeholder.
    val localeActivity = androidx.activity.compose.LocalActivity.current as? runtime.mobileagent.MainActivity
    SideEffect { localeActivity?.syncLocalePreference(settings.locale) }
    val deviceLanguage = android.content.res.Resources.getSystem().configuration.locales.get(0)?.language.orEmpty()
    val language = effectiveLanguage(
        when (settings.locale) {
            runtime.mobileagent.domain.LocalePreference.SYSTEM -> "system"
            runtime.mobileagent.domain.LocalePreference.ZH_CN -> "zh-CN"
            runtime.mobileagent.domain.LocalePreference.EN_US -> "en-US"
        },
        deviceLanguage,
    )
    val chinese = language == "zh-CN"
    val themeMode = when (settings.theme) {
        runtime.mobileagent.domain.ThemePreference.LIGHT -> AppThemeMode.LIGHT
        runtime.mobileagent.domain.ThemePreference.DARK -> AppThemeMode.DARK
        runtime.mobileagent.domain.ThemePreference.COLOR_66CCFF -> AppThemeMode.CC66FF
        runtime.mobileagent.domain.ThemePreference.SYSTEM -> AppThemeMode.SYSTEM
    }

    LaunchedEffect(pickerState.isOpen, pickerState.agentId, pickerState.threadId, pickerState.label, pickerRootAuthority) {
        if (pickerState.isOpen) {
            pickerRootDialogs.invalidate()
            workspacePickerVm.setTarget(
                WorkspacePickerTarget(
                    agentId = pickerState.agentId,
                    threadId = pickerState.threadId,
                ),
                pickerState.label,
            )
            workspacePickerVm.refresh()
        }
    }
    LaunchedEffect(pickerState.isOpen, workspacePickerState.attachPhase) {
        if (pickerState.isOpen && workspacePickerState.attachPhase == WorkspacePickerAttachPhaseUi.SUCCESS) {
            chatVm.reload()
            closeWorkspacePicker()
        }
    }

    val drawerDestinations = remember(chinese) { globalDrawerDestinations(chinese) }
    val drawerDestinationUi = remember(drawerDestinations) {
        drawerDestinations.map { destination ->
            runtime.mobileagent.feature.chat.ChatDrawerDestinationUi(destination.route, destination.label, destination.icon)
        }
    }
    val chatPresentation by rememberChatChrome(chatVm.state)
    val chatFind = remember(route, drawerOpen, pickerState.isOpen, chatPresentation.selectedSessionId,
        chatPresentation.selectedAgentId, chatPresentation.loading, chatPresentation.pendingTool == null) {
        ConversationFindState()
    }
    val drawerChatState = chatPresentation.copy(
        language = if (chinese) "zh-CN" else "en-US",
        drawerDestinations = drawerDestinationUi,
    )
    LaunchedEffect(route, drawerChatState.streaming, drawerChatState.selectedSessionId) {
        shellVm.syncQuickStart(drawerChatState.streaming)
    }
    fun acceptDrawerChat(target: DrawerChatRequest) {
        drawerOpen = false
        finishDrawerChatAcceptance(
            showChatRoute = target.open(chatVm, shellVm, chinese, ::openWorkspacePicker),
            pickerState = pickerState,
            onClosePicker = ::closeWorkspacePicker,
            onRequestChatRoute = { requestRoute(AppRoutes.CHAT) },
        )
    }
    fun requestDrawerChat(target: DrawerChatRequest) =
        draftState.requestChat(target, route, ::acceptDrawerChat)

    val drawerActions = runtime.mobileagent.feature.chat.ChatActions(
        onOpenRequestInspector = { chatVm.inspector(true); requestRoute(AppRoutes.INSPECTOR) },
        onToggleDegradation = chatVm::degrade,
        onSessionAction = chatVm::sessionAction,
        onLoadMoreSessions = { chatVm.loadMoreSessions() },
        onLoadMoreArchivedSessions = { chatVm.loadMoreSessions(true) },
        onSelectSession = { requestDrawerChat(DrawerChatRequest.Session(it)) },
        onNewSession = { requestDrawerChat(DrawerChatRequest.New) },
        onNewSessionForAgent = { requestDrawerChat(DrawerChatRequest.NewForAgent(it)) },
        onSelectAgent = { requestDrawerChat(DrawerChatRequest.Agent(it)) },
        onNewSessionForWorkspace = { requestDrawerChat(DrawerChatRequest.NewInWorkspace(it)) },
        onOpenWorkspacePicker = { requestDrawerChat(DrawerChatRequest.Workspaces) },
        onAuthorizeWorkspaceForAgent = { requestDrawerChat(DrawerChatRequest.AgentWorkspaces(it)) },
        onOpenAgentSettings = { agentId ->
            pendingAgentId = agentId
            drawerOpen = false
            openDrawerDestination(AppRoutes.AGENTS)
        },
    )

    BackHandler(enabled = draftState.isEditorActiveFor(route)) { requestEditorClose() }
    MobileAgentTheme(mode = themeMode) {
        AppLocalizedResources(language) {
        if (drawerChatState.pendingTool == null) ChatTitleDialog(chatVm.titleEditor)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxWidth < 600.dp
            val shellDetailOpen = detailState.owner == route && detailState.title != null && detailState.onBack != null
            val navigationAffordance = shellNavigationAffordance(
                route = route,
                childDetailOpen = pickerState.isOpen || shellDetailOpen,
            )
            BackHandler(
                    enabled = !draftState.isEditorActiveFor(route) &&
                        (pickerState.isOpen || shellDetailOpen || route != AppRoutes.CHAT || drawerChatState.streaming),
            ) {
                when {
                    pickerState.isOpen -> closeWorkspacePicker()
                    shellDetailOpen -> detailState.onBack?.invoke()
                    route == AppRoutes.CHAT && drawerChatState.streaming -> onMoveTaskToBack()
                    else -> handleBack(compact)
                }
            }
            val destinations = drawerDestinations
            AppNavigationScaffold(
                destinations = destinations,
                selectedRoute = route,
                title = resolveShellTitle(
                    route = route,
                    chinese = chinese,
                    pickerOpen = pickerState.isOpen,
                    shellDetailOpen = shellDetailOpen,
                    detailTitle = detailState.title,
                ),
                headerContent = if (route == AppRoutes.CHAT && !pickerState.isOpen && !shellDetailOpen) {
                    {
                        ConversationChrome(app.container, drawerChatState, drawerActions, chinese, chatFind) { target ->
                            phoneShortcut = PhoneControlPage.SCREEN.takeIf { target == AppRoutes.SETTINGS }
                            requestRoute(target)
                        }
                    }
                } else null,
                navigationAffordance = navigationAffordance,
                onBack = {
                    when {
                        pickerState.isOpen -> closeWorkspacePicker()
                        shellDetailOpen -> detailState.onBack?.invoke()
                        else -> handleBack(compact)
                    }
                },
                navigationBackLabel = if (chinese) "返回" else "Back",
                drawerOpen = drawerOpen,
                modalDrawerEnabled = !draftState.saving && (route != AppRoutes.CHAT || drawerChatState.pendingTool == null),
                onDrawerOpenChange = { drawerOpen = it },
                // The shell owns the sole leading action. The legacy flag is
                // retained for compatibility but no longer controls a second
                // compact overlay button.
                showCompactMenuButton = false,
                compactMenuButtonLabel = if (chinese) "打开菜单" else "Open menu",
                consumeBottomSystemInsets = route != AppRoutes.CHAT,
                drawerContent = { close ->
                    runtime.mobileagent.feature.chat.GlobalDrawerContent(
                        state = drawerChatState,
                        actions = drawerActions,
                        olderTitles = chatVm.titleSearch,
                        destinations = drawerDestinationUi,
                        selectedRoute = route,
                        permanent = !compact,
                        visible = !compact || drawerOpen,
                        onNavigate = ::openDrawerDestination,
                        onClose = close,
                    )
                },
                onRouteSelected = ::openDrawerDestination,
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    Box(Modifier.weight(1f)) {
                    NavHost(navController = navController, startDestination = initialRoute) {
                        composable(AppRoutes.CHAT) {
                            ChatRoute(
                                chatVm,
                                chinese,
                                ::requestRoute,
                                ::registerEditorState,
                                find = chatFind,
                                quickStart = shellVm.quickStartUiState(route, shellDetailOpen, drawerChatState.streaming,
                                    quickStartStep, quickStartCollapsed, quickStartRefreshing),
                                onSetup = { step ->
                                    shellVm.onQuickStartStepClick(step, { drawerOpen = compact }) { target ->
                                        setupRoute = target
                                        requestRoute(target)
                                    }
                                },
                                onCollapseSetup = shellVm::setQuickStartCollapsed,
                                onOpenDrawer = { drawerOpen = compact },
                                onOpenWorkspacePicker = { agentId, threadId, label ->
                                    openWorkspacePicker(agentId, threadId, label)
                                },
                                onOpenAgentSettings = { agentId ->
                                    pendingAgentId = agentId
                                    requestRoute(AppRoutes.AGENTS)
                                },
                            )
                        }
                        composable(AppRoutes.AGENTS) { agentEntry ->
                            val targetAgentId = pendingAgentId
                            AgentsRoute(
                                agentEntry,
                                draftState,
                                chinese,
                                ::requestRoute,
                                ::requestEditorClose,
                                ::registerEditorState,
                                ::registerShellDetail,
                                compact,
                                targetAgentId,
                                onInitialAgentConsumed = { pendingAgentId = null },
                                startSetup = setupRoute == AppRoutes.AGENTS,
                                consumeSetup = { setupRoute = null },
                                requested = route == AppRoutes.AGENTS,
                                onConfigured = { id ->
                                    if (route == AppRoutes.AGENTS && navController.currentBackStackEntry == agentEntry) {
                                        chatVm.selectAgent(id)
                                        requestRoute(AppRoutes.CHAT)
                                    }
                                    route == AppRoutes.CHAT
                                },
                                onConversationCreated = { conversationId -> chatVm.selectSession(conversationId) },
                            )
                        }
                        composable(AppRoutes.PROVIDERS) {
                            ProvidersRoute(it, chinese, draftState, ::requestEditorClose, ::registerEditorState,
                                ::registerShellDetail,
                                onOpenMcp = { requestRoute(AppRoutes.MCP) },
                                startSetup = setupRoute == AppRoutes.PROVIDERS,
                                consumeSetup = { setupRoute = null },
                                onConfigured = {
                                    if (route == AppRoutes.PROVIDERS) requestRoute(AppRoutes.CHAT)
                                },
                            )
                        }
                        composable(AppRoutes.KNOWLEDGE) { KnowledgeRoute(knowledgeVm, chinese, ::requestRoute) }
                        composable(AppRoutes.WORLD_BOOKS) { WorldBooksRoute(worldBooksVm, chinese, ::requestEditorClose, ::registerEditorState, ::registerShellDetail) }
                        composable(AppRoutes.SKILLS) { SkillsRoute(it, chinese) }
                        composable(AppRoutes.NEWS) {
                            AnnouncementsRoute(
                                it,
                                chinese,
                                navigationAffordance == ShellNavigationAffordance.BACK,
                                { handleBack(compact) },
                            ) { appRoute ->
                                if (appRoute == "app://update") pendingUpdateCheck = true
                                requestRoute(routeFromAnnouncement(appRoute))
                            }
                        }
                        composable(AppRoutes.SETTINGS) {
                            SettingsRoute(it, chinese, ::requestRoute, chatVm,
                                { requestRoute(AppRoutes.MCP) },
                                { settingsRevision++ }, shell = draftState, autoCheckUpdate = pendingUpdateCheck,
                                phoneShortcut = phoneShortcut, onPhoneNavigation = { next ->
                                    if (next == null) requestRoute(AppRoutes.CHAT) else phoneShortcut = next
                                },
                                onPageChanged = { label, close -> registerShellDetail(AppRoutes.SETTINGS, label, close) },
                                onDraftChanged = { dirty, discard -> registerEditorState(AppRoutes.SETTINGS, dirty, discard) },
                                onRequestClose = ::requestEditorClose,
                                onAutoCheckConsumed = { pendingUpdateCheck = false },
                                coveredByOverlay = pickerState.isOpen,
                                showBack = navigationAffordance == ShellNavigationAffordance.BACK,
                                onBack = { handleBack(compact) })
                        }
                        composable(AppRoutes.ABOUT) {
                            SettingsRoute(it, chinese, ::requestRoute, chatVm,
                                { requestRoute(AppRoutes.MCP) },
                                { settingsRevision++ }, aboutOnly = true,
                                coveredByOverlay = pickerState.isOpen,
                                showBack = navigationAffordance == ShellNavigationAffordance.BACK,
                                onBack = { handleBack(compact) })
                        }
                        composable(AppRoutes.MCP) { McpRoute(it, chinese, ::requestRoute) }
                        composable(AppRoutes.INSPECTOR) {
                            InspectorRoute(
                                vm = chatVm,
                                chinese = chinese,
                                showBack = navigationAffordance == ShellNavigationAffordance.BACK,
                                inspectorEnabled = app.container.uiPreferences.requestInspectorEnabled,
                                onBack = { handleBack(compact) },
                            )
                        }
                    }
                    if (pickerState.isOpen) {
                        BackHandler { closeWorkspacePicker() }
                        Surface(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("global.workspace.picker"),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            WorkspacePickerScreen(
                                state = workspacePickerState,
                                actions = WorkspacePickerActions(
                                    onRefresh = workspacePickerVm::refresh,
                                    onOpenLocation = workspacePickerVm::openLocation,
                                    onOpenBreadcrumb = workspacePickerVm::openBreadcrumb,
                                    onOpenEntry = workspacePickerVm::openEntry,
                                    onGoParent = workspacePickerVm::goParent,
                                    onLoadMore = workspacePickerVm::loadMore,
                                    onUseCurrentDirectory = workspacePickerVm::useCurrentDirectory,
                                    onUseSafFallback = {
                                        if (workspacePickerVm.chooseSafFallback()) launchWorkspaceSaf()
                                    },
                                    onOpenRecent = workspacePickerVm::openRecent,
                                    onConfirmRootDirectory = workspacePickerVm::confirmRootDirectory,
                                ),
                                modifier = Modifier.fillMaxSize(),
                                showPageTitle = false,
                                chinese = chinese,
                                rootBrowse = pickerRootDialogs.browse,
                                onBrowseRootDirectory = { path ->
                                    pickerRootDialogs.openPath(pickerRootAuthority, path, rootBrowseFailedMessage)
                                },
                                onBrowseRootEntry = { path ->
                                    pickerRootDialogs.openPath(pickerRootAuthority, path, rootBrowseFailedMessage)
                                },
                                onBrowseRootParent = {
                                    pickerRootDialogs.browseParent(pickerRootAuthority, rootBrowseFailedMessage)
                                },
                                onBrowseRootMore = {
                                    pickerRootDialogs.browseMore(pickerRootAuthority, rootBrowseFailedMessage)
                                },
                                rootShellConsentEnabled = pickerRootShellConsentEnabled,
                                rootShellSettingsHint = rootShellSettingsHint,
                                rootShellSettingsLabel = rootSettingsLabel,
                                onOpenRootShellSettings = {
                                    closeWorkspacePicker()
                                    navigate(AppRoutes.SETTINGS)
                                },
                            )
                        }
                    }
                    }
                }
            }
        }
        workspacePickerState.pendingNewThread?.let { pending ->
            AlertDialog(
                onDismissRequest = workspacePickerVm::clearResult,
                title = { Text(if (chinese) "切换工作区" else "Switch workspace") },
                text = {
                    Text(
                        if (chinese) {
                            if (pending.requiresGrantCommit) {
                                "工作区属于当前会话上下文，切换将创建新会话并授权该智能体访问此工作区。"
                            } else {
                                "工作区属于当前会话上下文，切换将创建新会话。"
                            }
                        } else {
                            if (pending.requiresGrantCommit) {
                                "This workspace belongs to the current conversation. Switching creates a new conversation and authorizes this Agent."
                            } else {
                                "This workspace belongs to the current conversation. Switching creates a new conversation."
                            }
                        },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            workspacePickerVm.confirmNewThread(
                                pending = pending,
                                onConfirmed = { confirmedWorkspaceId ->
                                    chatVm.selectAgent(pending.agentId)
                                    chatVm.newSessionAsync(confirmedWorkspaceId, useAgentDefault = false)
                                    closeWorkspacePicker()
                                    drawerOpen = false
                                    requestRoute(AppRoutes.CHAT)
                                },
                            )
                        },
                    ) { Text(if (chinese) "创建新会话" else "Create conversation") }
                },
                dismissButton = {
                    TextButton(onClick = workspacePickerVm::clearResult) {
                        Text(if (chinese) "取消" else "Cancel")
                    }
                },
            )
        }
        if (draftState.unsavedDialog && draftState.editorDiscard != null) UnsavedChangesDialog(chinese,
            { draftState.discard(::navigate, ::acceptDrawerChat) }, draftState::keepEditing)
        AppUpdateDialog(app.container.appUpdates, chinese)
        }
    }
}

internal val allAppRoutes = setOf(
    AppRoutes.CHAT, AppRoutes.AGENTS, AppRoutes.PROVIDERS, AppRoutes.KNOWLEDGE, AppRoutes.WORLD_BOOKS,
    AppRoutes.SKILLS, AppRoutes.NEWS, AppRoutes.SETTINGS,
    AppRoutes.ABOUT, AppRoutes.INSPECTOR, AppRoutes.MCP,
)

/** Regression seam for routes whose active work must outlive a destination entry. */
internal fun isShellScopedLongRunningRoute(route: String): Boolean =
    route == AppRoutes.CHAT || route == AppRoutes.KNOWLEDGE

/**
 * Preserve the host-provided inspector availability across Chat -> Inspector
 * navigation. Legacy hosts without the field retain the old deterministic
 * preview-based fallback.
 */
internal fun requestInspectorAvailability(
    state: runtime.mobileagent.feature.chat.ChatUiState,
    inspectorEnabled: Boolean,
): runtime.mobileagent.feature.chat.ChatRequestInspectorAvailability =
    state.requestInspectorAvailability?.takeIf { inspectorEnabled }
        ?: resolveRequestInspectorAvailability(inspectorEnabled, state.requestPreview != null, persistedPreviewHint = false)

@Composable
private fun ChatRoute(vm: runtime.mobileagent.ChatViewModel, chinese: Boolean, onRoute: (String) -> Unit,
    onEditorState: (String, Boolean, (() -> Unit)?) -> Unit,
    find: ConversationFindState,
    quickStart: QuickStartUiState,
    onSetup: (String) -> Unit,
    onCollapseSetup: (Boolean) -> Unit,
    onOpenDrawer: () -> Unit = {},
    onOpenWorkspacePicker: (String?, String?, String) -> Unit = { _, _, _ -> },
    onOpenAgentSettings: (String?) -> Unit = {}) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.reload() }
    val presentation by runtime.mobileagent.feature.chat.rememberConversationPresentation(vm.state)
    val state = presentation.copy(language = if (chinese) "zh-CN" else "en-US")
    val displayedPrompt = state.pendingTool
    val context = LocalContext.current
    val imageScope = rememberCoroutineScope()
    // Keep only opaque destination IDs if Android recreates the activity inside the picker.
    // Neither the selected content URIs nor image bytes belong in saved instance state.
    var pickedForSession by rememberSaveable { mutableStateOf<String?>(null) }
    var pickedForAgent by rememberSaveable { mutableStateOf<String?>(null) }
    // System photo picker: no storage permission, and only the user-chosen items are readable.
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(runtime.mobileagent.domain.ChatImageUpload.MAX_IMAGES_PER_MESSAGE),
    ) { uris ->
        val resolver = context.contentResolver
        // The page the user picked on, not whichever page is selected when the read completes.
        val pickerSession = pickedForSession
        val pickerAgent = pickedForAgent
        pickedForSession = null
        pickedForAgent = null
        imageScope.launch {
            val picked = withContext(Dispatchers.IO) {
                runtime.mobileagent.ChatImagePicker.read(resolver, uris)
            }
            vm.attachImages(picked.uploads, picked.rejected, pickerSession, pickerAgent)
        }
    }
    val actions = runtime.mobileagent.feature.chat.ChatActions(
        onSessionAction = vm::sessionAction, onRestoreSession = vm::restoreSession,
        onLoadMoreSessions = { vm.loadMoreSessions() },
        onLoadMoreArchivedSessions = { vm.loadMoreSessions(true) },
        onLoadEarlierMessages = vm::loadEarlierMessages,
        onInput = vm::input, onSend = vm::send, onCancel = vm::cancel,
        onPickImages = {
            pickedForSession = vm.state.value.selectedSessionId
            pickedForAgent = vm.state.value.selectedAgentId
            imagePicker.launch(androidx.activity.result.PickVisualMediaRequest(
                ActivityResultContracts.PickVisualMedia.ImageOnly,
            ))
        },
        onRemovePendingImage = vm::removePendingImage,
        onMovePendingImage = vm::movePendingImage,
        onPreviewPendingImage = vm::previewPendingImage,
        onToggleDegradation = vm::degrade, onSelectSession = vm::selectSession,
        onNewSession = { vm.newSessionAsync() }, onSelectAgent = vm::selectAgent,
        onNewSessionForAgent = { agentId -> vm.selectAgent(agentId); vm.newSessionAsync(); Unit },
        onNewSessionForWorkspace = { workspaceId -> vm.newSessionAsync(workspaceId, useAgentDefault = false) },
        onOpenCitation = vm::openCitation, onCloseCitation = vm::closeCitation,
        onToolApproval = { choice ->
            displayedPrompt?.let { vm.answerDisplayedTool(it, choice == runtime.mobileagent.feature.chat.ToolApprovalChoice.APPROVE) }
        },
        onOpenRequestInspector = { vm.inspector(true); onRoute(AppRoutes.INSPECTOR) },
        onCloseRequestInspector = { vm.inspector(false); onRoute(AppRoutes.CHAT) },
        onOpenWorkspacePicker = {
            state.agents.firstOrNull { it.id == state.selectedAgentId }?.let { agent ->
                onOpenWorkspacePicker(agent.id, state.selectedSessionId, agent.label)
            }
        },
        onAuthorizeWorkspaceForAgent = { agentId ->
            state.agents.firstOrNull { it.id == agentId }?.let { agent ->
                onOpenWorkspacePicker(agent.id, null, agent.label)
            }
        },
        onOpenAgentSettings = onOpenAgentSettings,
    )
    val appContainer = (context.applicationContext as MobileAgentApp).container
    Column(Modifier.fillMaxSize()) {
    TrpgChatBar(appContainer, state.selectedSessionId, state.streaming, state.selectedSessionArchived,
        state.messages.size, chinese, onOpenConversation = vm::selectSession) { line -> vm.input(appendTrpgRollToDraft(vm.state.value.input, line)) }
    Box(Modifier.weight(1f)) {
    runtime.mobileagent.feature.chat.ConversationScreen(
        state = state,
        input = { vm.state.value.input },
        actions = actions,
        onOpenDrawer = onOpenDrawer,
        showGlobalMenu = false,
        headerInShell = true,
        find = find,
        canCompose = state.selectedAgentId != null || state.selectedSessionId != null || state.streaming,
        emptyContent = chatLanding(quickStart, state, onSetup, onCollapseSetup, vm::selectAgent),
        onOpenWorkspace = {
            state.agents.firstOrNull { it.id == state.selectedAgentId }?.let { agent ->
                onOpenWorkspacePicker(agent.id, state.selectedSessionId, agent.label)
            }
        },
    )
    }
    }
    vm.unknownRetry.value?.let { prompt ->
        UnknownOutcomeDialog(chinese, { vm.acknowledgeUnknown(prompt) }, { vm.cancelUnknownRetry(prompt) })
    }
    LaunchedEffect(Unit) { onEditorState(AppRoutes.CHAT, false, null) }
}

@Composable
private fun AgentsRoute(entry: NavBackStackEntry, draftState: ShellDraftState, chinese: Boolean, onRoute: (String) -> Unit,
    onRequestEditorClose: () -> Unit, onEditorState: (String, Boolean, (() -> Unit)?) -> Unit,
    onShellDetail: (String, String?, (() -> Unit)?) -> Unit, compact: Boolean,
    initialAgentId: String? = null, onInitialAgentConsumed: () -> Unit = {},
    startSetup: Boolean, consumeSetup: () -> Unit, requested: Boolean, onConfigured: (String) -> Boolean,
    onConversationCreated: (String) -> Unit = {}) {
    val vm: runtime.mobileagent.AgentsViewModel = viewModel(viewModelStoreOwner = entry)
    EditorSaveFeedback(vm.saving, draftState, runtime.mobileagent.R.string.agent_saving)
    var characterPickerToken by rememberSaveable { mutableStateOf<Long?>(null) }
    val characterPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        vm.characterImports.picked(uri, characterPickerToken)
        characterPickerToken = null
    }
    var detailOpen by rememberSaveable { mutableStateOf(false) }
    val app = LocalContext.current.applicationContext as MobileAgentApp
    val integration = app.container.runtimeIntegration
    val workspacePort = integration.workspaceAccessPort
    // The one canonical write seam for workspace selection.  This screen no
    // longer calls attach/grant/default directly; every selection resolves a
    // WorkspaceIntent + WorkspaceTarget here and the coordinator derives grant,
    // Agent default and (never here) Thread binding from that plan.
    val workspaceCoordinator = remember(integration) { CanonicalWorkspaceCoordinator(integration) }
    val coroutineScope = rememberCoroutineScope()
    var workspaceRevision by remember { mutableIntStateOf(0) }
    var workspaceBusy by remember { mutableStateOf(false) }
    var workspaceStatus by remember { mutableStateOf("") }
    var browserPage by remember { mutableStateOf<runtime.mobileagent.skills.tooling.WorkspaceDirectoryPage?>(null) }
    var browserTrail by remember { mutableStateOf<List<String>>(emptyList()) }
    var browserOpen by remember { mutableStateOf(false) }
    var browserError by remember { mutableStateOf("") }
    var wiredPathOpen by remember { mutableStateOf(false) }
    var wiredPath by remember { mutableStateOf("") }
    // U7 foreground browsing and in-place permission editing are optional host ports. Without a
    // wired port the manual absolute-path flow below stays exactly as before. Both Root dialogs
    // share one state holder, which also owns their request generations and the editor owner token.
    val rootUiPort = remember(integration) { integration as? RootWorkspaceUiPort }
    val rootDialogs = remember(rootUiPort) {
        RootWorkspaceDialogState(coroutineScope, rootUiPort, vm::editorSessionToken)
    }
    val rootBrowseFailedMessage = stringResource(runtime.mobileagent.feature.agents.R.string.agents_root_browse_failed)
    val rootPermissionsFailedMessage =
        stringResource(runtime.mobileagent.feature.agents.R.string.agents_root_permissions_failed)
    val rootShellSettingsHint =
        stringResource(runtime.mobileagent.feature.agents.R.string.agents_root_shell_settings_hint)
    val rootSettingsLabel = stringResource(SettingsR.string.sett_title)
    var confirmFullDevice by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        integration.refresh()
        workspaceRevision++
        vm.reload()
    }
    // A SAF liveness probe can flip a workspace between available and
    // transient-unavailable while this screen is up; the health revision
    // re-runs the listing so the UI tracks it without navigation.
    val workspaceHealthRevision by integration.workspaceHealthRevision.collectAsState()
    LaunchedEffect(workspaceHealthRevision) {
        workspaceRevision++
    }
    LaunchedEffect(initialAgentId) {
        val id = initialAgentId ?: return@LaunchedEffect
        if (id.isNotBlank()) {
            vm.select(id)
            if (vm.state.value.selectedAgentId == id) {
                vm.openEditor(id)
                if (shouldOpenAgentEditorDetail(id, vm.state.value.editorOpen, vm.state.value.editor?.id)) {
                    detailOpen = true
                }
            }
        }
        onInitialAgentConsumed()
    }
    LaunchedEffect(startSetup) {
        if (startSetup) {
            if (initialAgentId == null) vm.openGuidedEditor()
            consumeSetup()
        }
    }
    val configuredId = vm.setupReturn.pending
    LaunchedEffect(entry, configuredId, requested) {
        val id = configuredId ?: return@LaunchedEffect
        if (!requested) {
            // A deliberate departure wins over an automatic return to chat.
            vm.setupReturn.discard(id)
            return@LaunchedEffect
        }
        vm.setupReturn.deliver(entry.lifecycle, id) {
            onEditorState(AppRoutes.AGENTS, false, null)
            onConfigured(id)
        }
    }
    val characterImport = vm.characterImports.state.value
    val baseState = runtime.mobileagent.presentAgentEditor(
        vm.state.value, if (chinese) "zh-CN" else "en-US", characterImport,
    )
    val editorAgentId = baseState.editor?.id
    val authoritySnapshot = remember(editorAgentId, workspaceRevision) { integration.snapshot() }
    val workspaceLoad = remember(editorAgentId, workspaceRevision) {
        runCatching { workspacePort.listWorkspaces(editorAgentId) }
    }
    val workspaceItems = workspaceLoad.getOrDefault(emptyList())
    val selectedWorkspace = baseState.editor?.defaultWorkspaceId?.let { defaultId ->
        workspaceItems.firstOrNull { it.workspaceId == defaultId }
    } ?: selectDurablyAuthorizedWorkspace(
        workspaceItems,
        runtime.mobileagent.domain.WorkspaceScope.SELECTED_DIRECTORY,
    )
    val fullDeviceWorkspace = selectDurablyAuthorizedWorkspace(
        workspaceItems,
        runtime.mobileagent.domain.WorkspaceScope.FULL_DEVICE_FILES,
    )
    val fullDeviceCurrentGrant = fullDeviceWorkspace != null && baseState.editor?.grants.orEmpty().any { grant ->
        grant.grant.workspaceId == fullDeviceWorkspace.workspaceId && grant.enabled
    }
    val selectedAuthority = authoritySnapshot.selectedAuthority
    val rootShellConsentEnabled =
        authoritySnapshot.providerFor(selectedAuthority)?.rootShellConsentEnabled == true
    LaunchedEffect(editorAgentId, selectedAuthority) { rootDialogs.invalidate() }
    val selectedProvider = authoritySnapshot.providerFor(selectedAuthority)
    val authorityReady = selectedProvider?.let { provider ->
        provider.configured &&
            provider.platformGrant == runtime.mobileagent.skills.tooling.PlatformGrant.GRANTED &&
            provider.availability == runtime.mobileagent.skills.tooling.Availability.READY &&
            provider.connection == runtime.mobileagent.skills.tooling.Connection.CONNECTED
    } == true
    val pendingDraft = vm.pendingWorkspaceDraft()
    val selectedPresentation = selectedWorkspace?.let { integration.workspaceUiPresentation(it.workspaceId, chinese) }
    val workspaceAccess = runtime.mobileagent.feature.agents.AgentWorkspaceAccessUi(
        selectedWorkspaceName = pendingDraft?.displayName
            ?: selectedPresentation?.title
            ?: selectedWorkspace?.displayName,
        selectedBackendLabel = selectedWorkspace?.let { workspaceBackendLabel(it.backendType, it.authority, chinese) }
            ?: pendingDraft?.let { if (chinese) "待保存" else "Pending save" },
        availableWorkspaceCount = workspaceItems.count { item ->
            item.status != runtime.mobileagent.integration.WorkspaceAccessStatus.REVOKED &&
                item.status != runtime.mobileagent.integration.WorkspaceAccessStatus.DISABLED
        },
        canChooseSaf = !workspaceBusy && !vm.saving.value,
        canBrowsePrivileged = authorityReady && !workspaceBusy && !vm.saving.value,
        // A Root channel opens the absolute-path attach flow, not a directory browser; the entry
        // card must name what it really does.
        privilegedEntryIsRoot = selectedAuthority.isRootAuthority,
        fullDeviceFilesEnabled = fullDeviceCurrentGrant || vm.hasPendingFullDeviceFiles(),
        fullDeviceFilesEligible = isFullDeviceFilesEligibleForEditor(
            selectedAuthority = selectedAuthority,
            authorityReady = authorityReady,
            dangerousModeBuildAllowed = authoritySnapshot.dangerousModeBuildAllowed,
            dangerousMode = authoritySnapshot.dangerousMode,
            workspaceBusy = workspaceBusy,
        ),
        // The edit entry exists only for an attached Root directory; the dialog re-reads the live
        // permission intent before it is applied.
        rootPermissions = rootDialogs.entry(
            selectedWorkspace?.workspaceId,
            baseState.editor?.workspaces.orEmpty(),
        ),
        status = when {
            vm.saving.value -> if (chinese) "正在保存智能体…" else "Saving agent…"
            workspaceBusy -> if (chinese) "正在更新工作区…" else "Updating workspace…"
            workspaceStatus.isNotBlank() -> workspaceStatus
            vm.hasPendingFullDeviceFiles() -> if (chinese) "已确认完整设备文件；保存智能体后开启。" else "Full-device files confirmed; enabled after saving the agent."
            workspaceLoad.isFailure -> if (chinese) "读取工作区失败。" else "Unable to read workspaces."
            fullDeviceWorkspace != null && authoritySnapshot.dangerousMode == runtime.mobileagent.domain.DangerousMode.DISABLED -> if (chinese) {
                "危险模式已关闭；完整设备文件工具暂停。"
            } else {
                "Dangerous mode is off; full-device file tools are paused."
            }
            fullDeviceWorkspace != null && !fullDeviceCurrentGrant && !authorityReady -> if (chinese) {
                "完整设备文件授权需重新确认；请先恢复所选通道连接。"
            } else {
                "Full-device access needs reconfirmation; reconnect the selected authority first."
            }
            fullDeviceWorkspace != null && !fullDeviceCurrentGrant -> if (chinese) {
                "完整设备文件的能力授权已失效；请在当前策略下重新确认。"
            } else {
                "Full-device capabilities need confirmation under the current policy."
            }
            fullDeviceWorkspace != null && !authorityReady -> if (chinese) {
                "完整设备访问授权已保留；当前连接不可用，连接恢复后继续生效。"
            } else {
                "Full-device access remains authorized; it resumes when the selected connection returns."
            }
            selectedAuthority == runtime.mobileagent.domain.Authority.NONE -> if (chinese) {
                "可直接选择手机文件夹；ADB 级目录需先在设置中选择并连接通道。"
            } else {
                "You can select a phone folder now. Choose and connect an ADB-level channel in Settings for privileged directories."
            }
            !authorityReady -> offlinePrivilegedAuthoritySummary(selectedAuthority, chinese)
            else -> ""
        },
    )
    val state = baseState.copy(
        editor = baseState.editor?.copy(workspaceAccess = workspaceAccess),
        workspaceSelectionBusy = workspaceBusy || vm.saving.value,
    )
    val discard = remember(vm) { { vm.closeEditor() } }
    LaunchedEffect(state.editorDirty) { onEditorState(AppRoutes.AGENTS, state.editorDirty, discard) }
    LaunchedEffect(state.editor != null, state.editor?.id, detailOpen, state.summary != null, compact, chinese) {
        val editor = state.editor
        when {
            editor != null -> onShellDetail(
                AppRoutes.AGENTS,
                if (editor.id == null) {
                    if (chinese) "新建智能体" else "New agent"
                } else {
                    if (chinese) "编辑智能体" else "Edit agent"
                },
                onRequestEditorClose,
            )
            compact && detailOpen && state.summary != null -> onShellDetail(
                AppRoutes.AGENTS,
                if (chinese) "智能体详情" else "Agent details",
                { detailOpen = false },
            )
            else -> onShellDetail(AppRoutes.AGENTS, null, null)
        }
    }

    fun completeWorkspaceOperation(result: runtime.mobileagent.integration.WorkspaceAccessResult) {
        workspaceStatus = workspaceAccessResultMessage(result, chinese)
        workspaceRevision++
        vm.refreshWorkspaceConfiguration()
    }

    fun completeWorkspaceSelection(outcome: WorkspaceSelectionOutcome, expectedEditorSessionToken: Long) {
        when (outcome) {
            is WorkspaceSelectionOutcome.Committed -> {
                workspaceStatus = if (chinese) "已添加工作区并设为默认；新会话将使用该工作区。" else "Workspace added and set as default; new conversations use it."
                workspaceRevision++
                vm.refreshWorkspaceConfiguration()
            }
            is WorkspaceSelectionOutcome.Staged -> {
                // The Agent does not exist yet.  Keep the draft; it is committed
                // atomically when the Agent is saved, and dropped on cancel.
                if (vm.stageWorkspaceDraft(outcome.draft, expectedEditorSessionToken)) {
                    workspaceStatus = if (chinese) "已选择工作区；保存 Agent 后生效。" else "Workspace selected; it takes effect when the Agent is saved."
                    workspaceRevision++
                }
            }
            is WorkspaceSelectionOutcome.Failed -> {
                workspaceStatus = workspaceAccessResultMessage(
                    runtime.mobileagent.integration.WorkspaceAccessResult.Failure(outcome.code),
                    chinese,
                )
                workspaceRevision++
                vm.refreshWorkspaceConfiguration()
            }
        }
    }

    fun launchWorkspaceSelection(
        onCompleted: (WorkspaceSelectionOutcome) -> String? = { null },
        block: suspend () -> WorkspaceSelectionOutcome,
    ) {
        val expectedEditorSessionToken = vm.editorSessionToken()
        coroutineScope.launch {
            workspaceBusy = true
            val outcome = withContext(Dispatchers.IO) {
                runCatching { block() }.getOrElse {
                    WorkspaceSelectionOutcome.Failed(
                        runtime.mobileagent.integration.WorkspaceAccessErrorCode.UNKNOWN_OUTCOME,
                    )
                }
            }
            workspaceBusy = false
            completeWorkspaceSelection(outcome, expectedEditorSessionToken)
            onCompleted(outcome)?.let { workspaceStatus = it }
        }
    }

    fun launchWorkspaceOperation(block: suspend () -> runtime.mobileagent.integration.WorkspaceAccessResult) {
        coroutineScope.launch {
            workspaceBusy = true
            val result = withContext(Dispatchers.IO) {
                runCatching { block() }.getOrElse {
                    runtime.mobileagent.integration.WorkspaceAccessResult.Failure(
                        runtime.mobileagent.integration.WorkspaceAccessErrorCode.UNKNOWN_OUTCOME,
                    )
                }
            }
            workspaceBusy = false
            completeWorkspaceOperation(result)
        }
    }

    val safLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // A draft Agent (no id yet) selects with a bare target so the
            // coordinator stages the selection for commit on save.
            val target = editorAgentId?.let { WorkspaceTarget(agentId = it) } ?: WorkspaceTarget()
            launchWorkspaceSelection {
                workspaceCoordinator.selectSaf(
                    intent = WorkspaceIntent.SET_AGENT_DEFAULT,
                    uri = uri,
                    target = target,
                )
            }
        }
    }

    fun openPrivilegedWorkspace() {
        if (!authorityReady) {
            workspaceStatus = if (chinese) "请先在设置中连接并选定 ADB 级或 Root 通道。" else "Connect and select a privileged or Root authority in Settings first."
            return
        }
        if (selectedAuthority.isRootAuthority) {
            workspaceStatus = ""
            rootDialogs.open(selectedAuthority, rootBrowseFailedMessage)
            return
        }
        if (selectedAuthority == runtime.mobileagent.domain.Authority.WIRED_ADB) {
            wiredPath = ""
            wiredPathOpen = true
            return
        }
        coroutineScope.launch {
            workspaceBusy = true
            when (val result = withContext(Dispatchers.IO) {
                workspacePort.browsePrivilegedRoot(selectedAuthority)
            }) {
                is runtime.mobileagent.skills.tooling.WorkspaceResult.Success -> {
                    browserPage = result.value
                    browserTrail = emptyList()
                    browserOpen = true
                    browserError = ""
                    workspaceStatus = ""
                }
                is runtime.mobileagent.skills.tooling.WorkspaceResult.Failure -> {
                    workspaceStatus = workspaceToolErrorMessage(result.error.code, chinese)
                }
            }
            workspaceBusy = false
        }
    }

    val actions = runtime.mobileagent.feature.agents.AgentsActions(
        onImportCharacter = {
            vm.characterImports.beginPicker(chinese)?.let { token ->
                characterPickerToken = token
                characterPicker.launch(arrayOf("application/json", "text/json", "text/plain", "image/png", "application/octet-stream"))
            }
        },
        onCharacterImportChange = vm.characterImports::change,
        onConfirmCharacterImport = vm.characterImports::confirm,
        onCancelCharacterImport = vm.characterImports::cancel,
        onRetryCharacterCard = vm::retryCharacterCard,
        onQuery = vm::query,
        onSelectAgent = { id -> vm.select(id); detailOpen = vm.state.value.selectedAgentId == id },
        onOpenEditor = { id ->
            vm.openEditor(id)
            detailOpen = shouldOpenAgentEditorDetail(id, vm.state.value.editorOpen, vm.state.value.editor?.id)
        },
        onCloseEditor = onRequestEditorClose, onEditorChange = vm::edit,
        onSave = {
            if (workspaceBusy || vm.saving.value) {
                workspaceStatus = if (chinese) "请等待工作区选择完成。" else "Wait for workspace selection to finish."
            } else {
                vm.save()
            }
        },
        onSavePromptRevision = {
            if (workspaceBusy || vm.saving.value) {
                workspaceStatus = if (chinese) "请等待工作区选择完成。" else "Wait for workspace selection to finish."
            } else {
                vm.save()
            }
        },
        onRestorePrompt = vm::restorePrompt, onToggleResource = vm::toggleResource,
        onSnapshot = {
            vm.createConversationAsync { conversationId ->
                onConversationCreated(conversationId)
                onRoute(AppRoutes.CHAT)
            }
        },
        onSetDefaultWorkspace = { workspaceId ->
            if (workspaceId == null) {
                vm.clearWorkspaceDraft()
                vm.state.value.editor?.let { vm.edit(it.copy(defaultWorkspaceId = null)) }
                workspaceStatus = if (chinese) {
                    "保存后，新会话将明确保持无工作区；已有会话不变。"
                } else {
                    "After saving, new conversations stay explicitly unbound; existing conversations remain unchanged."
                }
            } else {
                val target = editorAgentId?.let { WorkspaceTarget(agentId = it) } ?: WorkspaceTarget()
                launchWorkspaceSelection {
                    workspaceCoordinator.selectRecent(
                        intent = WorkspaceIntent.SET_AGENT_DEFAULT,
                        workspaceId = workspaceId,
                        target = target,
                    )
                }
            }
        },
        onChooseSafWorkspace = { safLauncher.launch(null) },
        onBrowsePrivilegedWorkspace = ::openPrivilegedWorkspace,
        onEditRootWorkspacePermissions = {
            rootDialogs.editPermissions(
                authority = selectedAuthority,
                workspaceId = selectedWorkspace?.workspaceId,
                workspaces = baseState.editor?.workspaces.orEmpty(),
                agentId = editorAgentId,
                failureMessage = rootPermissionsFailedMessage,
            )
        },
        onToggleFullDeviceFiles = { enabled ->
            if (enabled) {
                confirmFullDevice = true
            } else {
                vm.clearFullDeviceFilesDraft()
                workspaceStatus = ""
                val full = fullDeviceWorkspace
                val revision = full?.let { workspacePort.fullDeviceFilesGrantRevision(it.workspaceId) }
                if (full != null && revision != null) {
                    launchWorkspaceOperation {
                        workspacePort.revokeFullDeviceFiles(full.authority ?: selectedAuthority, full.workspaceId, revision)
                    }
                }
            }
        },
    )
    runtime.mobileagent.feature.agents.AgentsScreen(
        state,
        actions,
        showPageTitle = false,
        compactPane = if (compact) {
            if (detailOpen) runtime.mobileagent.feature.agents.AgentCompactPane.DETAIL
            else runtime.mobileagent.feature.agents.AgentCompactPane.LIST
        } else {
            runtime.mobileagent.feature.agents.AgentCompactPane.BOTH
        },
        renderEditorAsPage = true,
    )

    if (browserOpen) {
        PrivilegedWorkspaceBrowserDialog(
            page = browserPage,
            currentLabel = browserTrail.lastOrNull() ?: if (chinese) "设备根目录" else "Device root",
            busy = workspaceBusy,
            error = browserError,
            chinese = chinese,
            onOpenDirectory = { entry ->
                val handle = entry.handle ?: return@PrivilegedWorkspaceBrowserDialog
                coroutineScope.launch {
                    workspaceBusy = true
                    when (val result = withContext(Dispatchers.IO) {
                        workspacePort.browsePrivileged(
                            selectedAuthority,
                            runtime.mobileagent.skills.tooling.WorkspaceBrowseRequest(handle),
                        )
                    }) {
                        is runtime.mobileagent.skills.tooling.WorkspaceResult.Success -> {
                            browserPage = result.value
                            browserTrail = browserTrail + entry.name
                            browserError = ""
                        }
                        is runtime.mobileagent.skills.tooling.WorkspaceResult.Failure -> {
                            browserError = workspaceToolErrorMessage(result.error.code, chinese)
                        }
                    }
                    workspaceBusy = false
                }
            },
            onUp = {
                val parent = browserPage?.parent ?: return@PrivilegedWorkspaceBrowserDialog
                coroutineScope.launch {
                    workspaceBusy = true
                    when (val result = withContext(Dispatchers.IO) {
                        workspacePort.browsePrivileged(
                            selectedAuthority,
                            runtime.mobileagent.skills.tooling.WorkspaceBrowseRequest(parent),
                        )
                    }) {
                        is runtime.mobileagent.skills.tooling.WorkspaceResult.Success -> {
                            browserPage = result.value
                            browserTrail = browserTrail.dropLast(1)
                            browserError = ""
                        }
                        is runtime.mobileagent.skills.tooling.WorkspaceResult.Failure -> {
                            browserError = workspaceToolErrorMessage(result.error.code, chinese)
                        }
                    }
                    workspaceBusy = false
                }
            },
            onLoadMore = {
                val previous = browserPage ?: return@PrivilegedWorkspaceBrowserDialog
                val continuation = previous.continuation ?: return@PrivilegedWorkspaceBrowserDialog
                coroutineScope.launch {
                    workspaceBusy = true
                    val result = withContext(Dispatchers.IO) {
                        workspacePort.browsePrivileged(
                            selectedAuthority,
                            runtime.mobileagent.skills.tooling.WorkspaceBrowseRequest(previous.current, continuation = continuation),
                        )
                    }
                    if (browserOpen && browserPage === previous) {
                        when (result) {
                            is runtime.mobileagent.skills.tooling.WorkspaceResult.Success -> {
                                browserPage = appendPrivilegedBrowserPage(previous, result.value)
                                browserError = ""
                            }
                            is runtime.mobileagent.skills.tooling.WorkspaceResult.Failure -> {
                                browserError = workspaceToolErrorMessage(result.error.code, chinese)
                            }
                        }
                    }
                    workspaceBusy = false
                }
            },
            onAttach = {
                val page = browserPage ?: return@PrivilegedWorkspaceBrowserDialog
                if (browserTrail.isEmpty()) {
                    workspaceStatus = if (chinese) "设备根目录只能通过“完整设备文件”授权。" else "Device root requires Full device files authorization."
                } else {
                    browserOpen = false
                    val workspaceId = newWorkspaceId("device")
                    val target = editorAgentId?.let { WorkspaceTarget(agentId = it) } ?: WorkspaceTarget()
                    launchWorkspaceSelection {
                        workspaceCoordinator.selectPrivileged(
                            intent = WorkspaceIntent.SET_AGENT_DEFAULT,
                            authority = selectedAuthority,
                            request = runtime.mobileagent.skills.tooling.WorkspaceAttachRequest(
                                workspaceId = workspaceId,
                                displayName = "/" + browserTrail.joinToString("/"),
                                directory = page.current,
                            ),
                            target = target,
                        )
                    }
                }
            },
            onClose = { browserOpen = false },
        )
    }

    if (wiredPathOpen) {
        WiredPathDialog(
            value = wiredPath,
            chinese = chinese,
            onValue = { wiredPath = it },
            onConfirm = {
                val path = wiredPath
                wiredPathOpen = false
                val target = editorAgentId?.let { WorkspaceTarget(agentId = it) } ?: WorkspaceTarget()
                launchWorkspaceSelection {
                    workspaceCoordinator.selectPrivilegedPath(
                        intent = WorkspaceIntent.SET_AGENT_DEFAULT,
                        authority = runtime.mobileagent.domain.Authority.WIRED_ADB,
                        workspaceId = newWorkspaceId("wired"),
                        displayName = path,
                        absolutePath = path,
                        target = target,
                    )
                }
            },
            onClose = { wiredPathOpen = false },
        )
    }

    if (rootDialogs.browseOpen) {
        RootAgentWorkspaceDialog(
            enabled = authorityReady && !workspaceBusy && !vm.saving.value,
            chinese = chinese,
            message = workspaceStatus,
            onConfirm = { path, writable, metadata, shell ->
                val target = editorAgentId?.let { WorkspaceTarget(agentId = it) } ?: WorkspaceTarget()
                // Keep the dialog (and therefore the typed path) until the attach really succeeded;
                // the status line still carries the reason of a failed one.
                launchWorkspaceSelection(onCompleted = { outcome -> rootDialogs.attachFinished(outcome); null }) {
                    workspaceCoordinator.selectRootDirectory(
                        intent = WorkspaceIntent.SET_AGENT_DEFAULT,
                        authority = selectedAuthority,
                        absolutePath = path,
                        writable = writable,
                        metadata = metadata,
                        shell = shell,
                        target = target,
                    )
                }
            },
            onClose = { rootDialogs.closeBrowse() },
            browse = rootDialogs.browse,
            onBrowse = { path -> rootDialogs.openPath(selectedAuthority, path, rootBrowseFailedMessage) },
            onBrowseEntry = { path -> rootDialogs.openPath(selectedAuthority, path, rootBrowseFailedMessage) },
            onBrowseParent = { rootDialogs.browseParent(selectedAuthority, rootBrowseFailedMessage) },
            onBrowseMore = { rootDialogs.browseMore(selectedAuthority, rootBrowseFailedMessage) },
            shellConsentEnabled = rootShellConsentEnabled,
            shellSettingsHint = rootShellSettingsHint,
            shellSettingsLabel = rootSettingsLabel,
            onOpenShellSettings = {
                rootDialogs.closeBrowse()
                onRoute(AppRoutes.SETTINGS)
            },
        )
    }

    if (rootDialogs.permissionsOpen) {
        rootDialogs.permissions?.let { permissions ->
            RootWorkspacePermissionDialog(
                state = permissions,
                chinese = chinese,
                onChange = rootDialogs::toggle,
                onApply = {
                    rootDialogs.apply(
                        authority = selectedAuthority,
                        agentId = editorAgentId,
                        failureMessage = rootPermissionsFailedMessage,
                        successMessage = if (chinese) {
                            "Root 目录权限已更新；仅对新会话生效。"
                        } else {
                            "Root directory permissions updated; they apply to new conversations only."
                        },
                        onUpdated = { message ->
                            workspaceStatus = message
                            workspaceRevision++
                            vm.refreshWorkspaceConfiguration()
                        },
                    )
                },
                onClose = { rootDialogs.closePermissions() },
                shellConsentEnabled = rootShellConsentEnabled,
                shellSettingsHint = rootShellSettingsHint,
                shellSettingsLabel = rootSettingsLabel,
                onOpenShellSettings = {
                    rootDialogs.closePermissions()
                    onRoute(AppRoutes.SETTINGS)
                },
            )
        }
    }

    if (confirmFullDevice) {
        FullDeviceFilesConfirmationDialog(
            chinese = chinese,
            onConfirm = {
                confirmFullDevice = false
                val agentId = editorAgentId
                if (agentId == null) {
                    vm.stageFullDeviceFiles()
                    workspaceStatus = ""
                    return@FullDeviceFilesConfirmationDialog
                }
                val workspaceId = runtime.mobileagent.workspace.agentFullDeviceWorkspaceId(agentId, selectedAuthority)
                val currentRevision = workspacePort.fullDeviceFilesGrantRevision(workspaceId)
                // An active confirmation is reused when its capability grants
                // need renewal after a policy change. A revoked tombstone must
                // advance to the next durable revision.
                val nextRevision = if (fullDeviceWorkspace?.workspaceId == workspaceId) {
                    currentRevision ?: 1L
                } else {
                    (currentRevision ?: 0L) + 1L
                }
                var defaultRenewal: runtime.mobileagent.integration.WorkspaceAccessResult? = null
                launchWorkspaceSelection(onCompleted = { outcome ->
                    if (outcome !is WorkspaceSelectionOutcome.Committed) null
                    else when (defaultRenewal) {
                        is runtime.mobileagent.integration.WorkspaceAccessResult.Success -> if (chinese) {
                            "完整设备文件已开启；原默认工作区仅按原有未撤销能力重新授权。"
                        } else {
                            "Full-device files enabled; the default workspace was renewed with its existing capabilities only."
                        }
                        is runtime.mobileagent.integration.WorkspaceAccessResult.Failure -> if (chinese) {
                            "完整设备文件已开启；默认工作区重新授权未成功，请单独确认该工作区。"
                        } else {
                            "Full-device files enabled; renew the default workspace separately."
                        }
                        else -> if (chinese) "完整设备文件已开启。" else "Full-device files enabled."
                    }
                }) {
                    val fullDevice = workspaceCoordinator.openFullDeviceFiles(
                        authority = selectedAuthority,
                        request = runtime.mobileagent.skills.tooling.FullDeviceFilesRequest(
                            workspaceId = workspaceId,
                            displayName = if (chinese) "完整设备文件" else "Full device files",
                            grantRevision = nextRevision,
                            confirmedByUser = true,
                        ),
                        target = WorkspaceTarget(agentId = agentId),
                    )
                    if (fullDevice is WorkspaceSelectionOutcome.Committed) {
                        // This confirmation also renews the existing directory's
                        // *unrevoked* capability set, never the backend's full set.
                        val defaultId = integration.agentWorkspaceDefault(agentId)?.workspaceId
                        if (defaultId != null) {
                            defaultRenewal = workspacePort.renewExistingWorkspaceGrants(agentId, defaultId)
                        }
                    }
                    fullDevice
                }
            },
            onClose = { confirmFullDevice = false },
        )
    }
}

/**
 * Selects persisted Agent configuration without conflating it with current
 * transport readiness. Disconnecting Shizuku or Wired ADB must never make a
 * granted workspace disappear from the editor or remove its revoke control.
 */
internal fun selectDurablyAuthorizedWorkspace(
    workspaces: List<runtime.mobileagent.integration.WorkspaceAccessItem>,
    scope: runtime.mobileagent.domain.WorkspaceScope,
): runtime.mobileagent.integration.WorkspaceAccessItem? = workspaces
    .filter { item ->
        item.scope == scope &&
            item.durablyAuthorized &&
            item.grantedCapabilities.isNotEmpty()
    }
    .maxByOrNull { it.grantRevision ?: 0L }

internal fun appendPrivilegedBrowserPage(
    previous: runtime.mobileagent.skills.tooling.WorkspaceDirectoryPage,
    next: runtime.mobileagent.skills.tooling.WorkspaceDirectoryPage,
): runtime.mobileagent.skills.tooling.WorkspaceDirectoryPage {
    val merged = (previous.entries + next.entries).distinctBy { it.type to it.name }
    val limitReached = merged.size >= 100_000
    return next.copy(
        entries = merged.take(100_000),
        continuation = if (limitReached) null else next.continuation,
        truncated = next.truncated || limitReached,
    )
}

@Composable
private fun KnowledgeRoute(vm: runtime.mobileagent.KnowledgeViewModel, chinese: Boolean, onRoute: (String) -> Unit) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshVisionTargets() }
    val state = vm.state.value.copy(language = if (chinese) "zh-CN" else "en-US")
    val actions = runtime.mobileagent.feature.knowledge.KnowledgeActions(
        onCollectStorage = vm::collectStorage,
        onConfigureStorageQuota = vm::configureStorageQuota,
        onStageImport = vm::stageImport,
        onClearPendingImport = vm::clearPendingImport,
        onSelectPendingVisionTarget = vm::selectPendingVisionTarget,
        onBeginBatchVision = vm::beginBatchVision,
        onDismissBatchVision = vm::dismissBatchVision,
        onSelectBatchVisionTarget = vm::selectBatchVisionTarget,
        onImport = vm::importUris, onImportZip = vm::importZip, onImportFolder = vm::importTree,
        onSelectBase = vm::selectBase, onOpenEvidence = vm::openEvidence, onRebuild = vm::rebuild,
        onGrantVision = vm::grantVision, onRetryVision = vm::retryVision, onTextOnly = vm::textOnly,
        onConfigureVision = { onRoute(AppRoutes.PROVIDERS) }, onKeepWaiting = vm::keepWaiting,
        onDeleteDocument = vm::deleteDocument, onCloseEvidence = vm::closeEvidence,
        onCreateBase = vm::createBase, onDeleteBase = vm::deleteBase, onCancelJob = vm::cancelJob,
        onConfigureEmbedding = vm::configureEmbedding, onGrantEmbedding = vm::grantEmbedding,
        onRetryEmbedding = vm::retryEmbedding,
        onAuthorizeQueryRetry = { spaceId, queryHash -> vm.requestQueryRetry(spaceId, queryHash) },
        onPauseBatch = vm::pauseBatch, onResumeBatch = vm::resumeBatch,
        onConfigurePipeline = vm::configurePipeline,
        onRebuildBatchLocalChunks = vm::rebuildBatchLocalChunks,
        onAuthorizeBatchVision = vm::authorizeBatchVision,
        onToggleBatchDetails = vm::setBatchExpanded,
    )
    runtime.mobileagent.feature.knowledge.KnowledgeScreen(state, actions, showPageTitle = false)
    vm.visionRequest.value?.let { (jobId, retry) ->
        val waiting = state.waiting.firstOrNull { it.jobId == jobId }
        VisionConsentDialog(chinese, waiting?.displayName.orEmpty(), vm.visionTarget.value, retry, vm::confirmVision, vm::dismissVision)
    }
    vm.embeddingRequest.value?.let { request ->
        EmbeddingConsentDialog(chinese, request.target, request.retry, request.rebind, request.documentCount, vm::confirmEmbedding, vm::dismissEmbedding, request.queryRetry)
    }
}

/**
 * The declared scope the real grant confirmation shows for [capability].
 *
 * The detail projection already carries the approved model scope, so the
 * confirmation dialog and the install preview cannot disagree about what the
 * user is about to grant.  Shared here so a device test can assert the exact
 * value the dialog receives.
 */
internal fun skillPermissionScope(detail: runtime.mobileagent.feature.skills.SkillDetailUi?, capability: String): String =
    detail?.permissions?.firstOrNull { it.capability == capability }?.scope.orEmpty()

@Composable
private fun SkillsRoute(entry: NavBackStackEntry, chinese: Boolean) {
    val vm: runtime.mobileagent.SkillsViewModel = viewModel(viewModelStoreOwner = entry)
    val state = vm.state.value.copy(language = if (chinese) "zh-CN" else "en-US")
    val request = vm.permissionRequest.value
    val capability = request?.second.orEmpty()
    val scope = skillPermissionScope(state.detail, capability)
    val knowledgeScope = capability in setOf("knowledge.search", "knowledge.read", "document.read")
    val actions = runtime.mobileagent.feature.skills.SkillsActions(
        onImport = vm::importUris, onQuery = vm::query, onFilter = vm::filter, onOpenDetail = vm::openDetail,
        onCloseDetail = vm::closeDetail, onToggle = vm::toggle, onGrantPermission = vm::beginGrant,
        onRequestUninstall = vm::requestUninstall, onConfirmUninstall = vm::confirmUninstall,
        onCancelUninstall = vm::cancelUninstall,
        onRevokePermission = vm::revokePermission, onConfirmInstall = vm::confirmInstall,
        onCancelInstall = vm::cancelInstall, onOpenSource = vm::openSource, onCloseSource = vm::closeSource,
    )
    runtime.mobileagent.feature.skills.SkillsScreen(state, actions, showPageTitle = false)
    request?.let {
        SkillPermissionScopeDialog(chinese, capability, scope, knowledgeScope,
            if (knowledgeScope) vm.availableKnowledgeBases() else emptyList(), vm::confirmGrant, vm::cancelGrant)
    }
}

@Composable
private fun AnnouncementsRoute(entry: NavBackStackEntry, chinese: Boolean, showBack: Boolean, onBack: () -> Unit,
    onAppRoute: (String) -> Unit) {
    val vm: runtime.mobileagent.AnnouncementsViewModel = viewModel(viewModelStoreOwner = entry)
    val state = runtime.mobileagent.feature.announcements.AnnouncementsUiState(
        items = vm.visible(), status = vm.status.value,
        filter = when (vm.filter.value) {
            runtime.mobileagent.AnnouncementsViewModel.Filter.ALL -> "all"
            runtime.mobileagent.AnnouncementsViewModel.Filter.HISTORY -> "history"
            runtime.mobileagent.AnnouncementsViewModel.Filter.UNREAD -> "unread"
        }, banner = vm.banner(), modal = vm.modal(), selected = vm.selected.value,
        language = if (chinese) "zh-CN" else "en-US",
    )
    val actions = runtime.mobileagent.feature.announcements.AnnouncementsActions(
        onFilter = { filter ->
            vm.filter.value = when (filter) {
                "all" -> runtime.mobileagent.AnnouncementsViewModel.Filter.ALL
                "history" -> runtime.mobileagent.AnnouncementsViewModel.Filter.HISTORY
                else -> runtime.mobileagent.AnnouncementsViewModel.Filter.UNREAD
            }; vm.reload()
        }, onRefresh = { vm.refresh(force = true) }, onOpen = vm::open,
        onCloseDetail = { vm.selected.value = null }, onMarkAllRead = vm::markAllRead,
        onDismiss = vm::dismiss, onAcknowledge = vm::acknowledge,
        onAppRoute = onAppRoute,
    )
    // The shell supplies the only route back affordance.
    runtime.mobileagent.feature.announcements.AnnouncementsScreen(state, actions, showPageTitle = false)
}

@Composable
internal fun WatchSettingsWrite(
    shell: ShellDraftState,
    drafts: runtime.mobileagent.feature.settings.SettingsEditDrafts,
) {
    androidx.compose.runtime.DisposableEffect(shell, drafts) {
        shell.watchWrite(drafts.writing)
        onDispose { shell.releaseWrite(drafts.writing) }
    }
}

@Composable
private fun SettingsRoute(entry: NavBackStackEntry, chinese: Boolean, onRoute: (String) -> Unit,
    chatVm: runtime.mobileagent.ChatViewModel,
    onOpenMcp: () -> Unit, onSettingsChanged: () -> Unit, aboutOnly: Boolean = false,
    shell: ShellDraftState? = null,
    autoCheckUpdate: Boolean = false, onAutoCheckConsumed: () -> Unit = {}, showBack: Boolean = false,
    phoneShortcut: PhoneControlPage? = null, onPhoneNavigation: (PhoneControlPage?) -> Unit = {},
    onPageChanged: ((String?, (() -> Unit)?) -> Unit)? = null,
    onDraftChanged: ((Boolean, (() -> Unit)?) -> Unit)? = null,
    onRequestClose: (() -> Unit)? = null,
    coveredByOverlay: Boolean = false,
    onBack: () -> Unit = {}) {
    val vm: runtime.mobileagent.SettingsViewModel = viewModel(viewModelStoreOwner = entry)
    if (shell != null) WatchSettingsWrite(shell, vm.editDrafts)
    val app = LocalContext.current.applicationContext as MobileAgentApp
    var thirdParty by remember { mutableStateOf(runtime.mobileagent.feature.settings.ThirdPartyNoticesUiState()) }
    var exportChooserOpen by remember { mutableStateOf(false) }
    var archiveOpen by rememberSaveable { mutableStateOf(false) }
    var exportAgents by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { importUri = it }
    // Keep the provider-returned READ/WRITE flags with the URI. Providers are
    // allowed to return a read-only tree even when the chooser was launched
    // with both capabilities requested.
    val safTreeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let { uri -> vm.authorizeSaf(uri, result.data?.flags ?: 0) }
    }
    val launchSafTree = {
        safTreeLauncher.launch(
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            ),
        )
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { vm.exportTo(it) }
    val diagnosticsExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { vm.exportDiagnosticsTo(it) }
    // Settings facts that need database/asset/diagnostics reads are loaded off the main thread and
    // cached in the ViewModel; composition only projects that cached state.
    val raw = vm.uiState(vm.noticeCount.value)
    val update by app.container.appUpdates.state.collectAsState()
    val state = raw.copy(language = if (chinese) "zh-CN" else "en-US",
        languagePreference = raw.language,
        mcpEntryEnabled = true, thirdPartyNotices = thirdParty,
        updateState = update.message,
    )
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.refreshAuthorities(); vm.refreshStatsEnabled(); vm.refreshRuntimeFacts()
    }
    // Pairing tokens are foreground-only. Leaving, backgrounding, or covering
    // this route clears the ViewModel's ephemeral token and asks the adapter to cancel.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.cancelWiredAdbPairing() }
    LaunchedEffect(coveredByOverlay, state.wiredPairing.hasToken) {
        if (shouldCancelWiredPairingOnOverlay(coveredByOverlay, state.wiredPairing.hasToken)) {
            vm.cancelWiredAdbPairing()
        }
    }
    LaunchedEffect(autoCheckUpdate) {
        if (autoCheckUpdate) {
            onAutoCheckConsumed()
            vm.checkUpdates()
        }
    }
    LaunchedEffect(thirdParty.opened, thirdParty.selectedComponentId, thirdParty.components.size, thirdParty.error) {
        if (!thirdParty.opened || thirdParty.loading || thirdParty.error != null) return@LaunchedEffect
        if (thirdParty.components.isEmpty() && thirdParty.overview.isBlank()) {
            thirdParty = thirdParty.copy(loading = true)
            thirdParty = runtime.mobileagent.feature.settings.ThirdPartyNoticeAssets.loadCatalog(context).copy(opened = true)
        } else {
            val selected = thirdParty.components.firstOrNull { it.id == thirdParty.selectedComponentId }
            if (selected != null && thirdParty.selectedLicenseText == null) {
                thirdParty = thirdParty.copy(loading = true)
                thirdParty = runtime.mobileagent.feature.settings.ThirdPartyNoticeAssets.loadComponentText(context, selected).fold(
                    onSuccess = { text -> thirdParty.copy(loading = false, selectedLicenseText = text, error = null) },
                    onFailure = { failure -> thirdParty.copy(loading = false, error = thirdPartyNoticeError(failure, chinese)) },
                )
            }
        }
    }
    val actions = runtime.mobileagent.feature.settings.SettingsActions(
        onScreenObservationEnabled = vm::setScreenObservationEnabled,
        onScreenActionsEnabled = vm::setScreenActionsEnabled,
        onOpenAccessibilitySettings = vm::openAccessibilitySettings,
        onOpenArchivedConversations = { chatVm.reload(); archiveOpen = true },
        onLanguage = { vm.language(it); onSettingsChanged() }, onTheme = { vm.theme(it); onSettingsChanged() },
        onStats = vm::setStatsEnabled, onRequestInspection = vm::inspector,
        onOpenAbout = { onRoute(AppRoutes.ABOUT) },
        onOpenSource = {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse(runtime.mobileagent.feature.settings.SOURCE_REPOSITORY_URL))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure {
                vm.error.value = if (chinese) "无法打开 GitHub 源码仓库。" else "Could not open the GitHub source repository."
            }
        },
        onDiagnosticsEnabled = vm::setDiagnosticsEnabled,
        onDiagnosticsLogLevel = vm::setDiagnosticsLogLevel,
        onExportDiagnostics = { diagnosticsExportLauncher.launch("mobile-agent-diagnostics.zip") },
        onClearDiagnostics = vm::clearDiagnostics,
        onExport = { exportAgents = vm.exportAgents(); exportChooserOpen = true },
        onImport = { importLauncher.launch(arrayOf("application/json", "application/zip", "*/*")) },
        onCheckUpdates = vm::checkUpdates, onOpenProviders = { onRoute(AppRoutes.PROVIDERS) },
        onOpenKnowledge = { onRoute(AppRoutes.KNOWLEDGE) }, onOpenSkills = { onRoute(AppRoutes.SKILLS) },
        onOpenAnnouncements = { onRoute(AppRoutes.NEWS) }, onOpenMcpSettings = onOpenMcp,
        onOpenThirdPartyNotices = { thirdParty = thirdParty.copy(opened = true, error = null) },
        onCloseThirdPartyNotices = { thirdParty = thirdParty.copy(opened = false) },
        onSelectThirdPartyNotice = { id -> thirdParty = thirdParty.copy(opened = true, selectedComponentId = id, selectedLicenseText = null, error = null) },
        onUnlockRootPrompt = vm::unlockRootPrompt, onSaveRootPrompt = vm::saveRootPrompt, onRestoreRootPrompt = vm::restoreRootPrompt,
        onSaveWebSearch = vm::saveWebSearch, onWebSearchEnabled = vm::setWebSearchEnabled,
        onClearWebSearch = vm::clearWebSearch,
        onWebSearchProvider = vm::selectWebSearchProvider,
        onSelectAuthority = vm::selectAuthority,
        onAuthorityIntent = vm::setAuthorityIntent,
        onRefreshAuthority = { vm.refreshAuthorities() },
        onRequestShizukuPermission = vm::requestShizukuPermission,
        onEnableShizukuRoot = vm::enableShizukuRoot,
        onOpenRootManager = vm::openRootManager,
        onEnableShizuku = vm::enableShizuku,
        onOpenShizuku = { vm.openShizuku() },
        onRequestWiredPairing = vm::requestWiredAdbPairing,
        onCompleteWiredPairing = vm::completeWiredAdbPairing,
        onCancelWiredPairing = vm::cancelWiredAdbPairing,
        onWiredPairingToken = vm::wiredPairingToken,
        onForgetWiredAdb = vm::forgetWiredAdb,
        onSelectSafTree = launchSafTree,
        onReauthorizeSaf = launchSafTree,
        onRevokeSaf = vm::revokeSaf,
        onOpenAgents = { onRoute(AppRoutes.AGENTS) },
        onSetDangerousMode = vm::setDangerousMode,
        onDisableDangerousMode = vm::disableDangerousMode,
        onSetRootShellConsent = vm::setRootShellConsent,
        onAcknowledgeRootRecovery = vm::acknowledgeRootRecovery,
    )
    if (aboutOnly) {
        runtime.mobileagent.feature.settings.AboutScreen(state, actions, showPageTitle = false)
    } else {
        runtime.mobileagent.feature.settings.SettingsScreen(state, actions, showPageTitle = false,
            notificationSettings = { TaskNotifications() },
            onPageChanged = onPageChanged, onDraftChanged = onDraftChanged, onRequestClose = onRequestClose,
            phoneShortcut = phoneShortcut, onPhoneNavigation = onPhoneNavigation, drafts = vm.editDrafts)
    }
    if (archiveOpen) ArchivedConversationsDialog(chatVm.state.value, chinese,
        onClose = { archiveOpen = false },
        onSelect = { id ->
            chatVm.selectSession(id)
            if (chatVm.state.value.selectedSessionId == id) { archiveOpen = false; onRoute(AppRoutes.CHAT) }
        }, onRestore = chatVm::restoreSession, onLoadMore = { chatVm.loadMoreSessions(true) })
    if (exportChooserOpen) ExportAgentDialog(chinese, exportAgents,
        onConfirm = { agentId, includeSkillPackages, includeKnowledgeContent, includeConversations, includeWorldBookContent ->
            exportChooserOpen = false
            vm.prepareExport(agentId, includeSkillPackages, includeKnowledgeContent, includeConversations, includeWorldBookContent) { exportLauncher.launch("mobile-agent-$agentId.zip") }
        }, onCancel = { exportChooserOpen = false })
    importUri?.let { uri ->
        ImportConflictDialog(
            chinese = chinese,
            onConfirm = { policy -> importUri = null; vm.importFrom(uri, policy) },
            onCancel = { importUri = null },
        )
    }
}

@Composable
private fun McpRoute(entry: NavBackStackEntry, chinese: Boolean, onRoute: (String) -> Unit) {
    val vm: runtime.mobileagent.McpViewModel = viewModel(viewModelStoreOwner = entry)
    val actions = runtime.mobileagent.ui.McpActions(
        onSaveEndpoint = { endpoint, namespace, password -> vm.saveEndpoint(endpoint, namespace, password) },
        onRequestDiscovery = vm::requestDiscovery, onConfirmDiscovery = vm::confirmDiscovery,
        onCancelDiscovery = vm::cancelDiscovery, onSelectAgent = vm::selectAgent, onToggleTool = vm::toggleTool,
        onRequestGrant = vm::requestGrant, onConfirmGrant = vm::confirmGrant, onCancelGrant = vm::cancelGrant,
        onRevokeGrant = { vm.revokeGrant() }, onClearConfig = vm::clearConfig,
    )
    // The app shell owns the route title and back affordance for this child.
    McpSettingsScreen(vm.state.value, actions, showPageTitle = false, chinese = chinese)
}

@Composable
private fun InspectorRoute(
    vm: runtime.mobileagent.ChatViewModel,
    chinese: Boolean,
    showBack: Boolean,
    inspectorEnabled: Boolean,
    onBack: () -> Unit,
) {
    val state = vm.state.value.copy(language = if (chinese) "zh-CN" else "en-US")
    val preview = state.requestPreview
    val inspectorAvailability = requestInspectorAvailability(state, inspectorEnabled)
    val close = {
        vm.inspector(false)
        onBack()
    }
    @Composable
    fun InspectorContent(modifier: Modifier = Modifier) {
        // Keep the ChatViewModel's shell-scoped availability as the single
        // source of truth. RequestInspectorScreen owns the stable disabled,
        // not-prepared, context-lost, and ready rendering for nullable data.
        runtime.mobileagent.feature.chat.RequestInspectorScreen(
            request = preview,
            layers = state.promptLayers,
            onClose = close,
            zh = chinese,
            modifier = modifier,
            showPageTitle = false,
            availability = inspectorAvailability,
        )
    }
    // The app shell owns the route title and back affordance for this child.
    InspectorContent()
}

private fun routeFromAnnouncement(appRoute: String): String = when (appRoute) {
    "app://settings/providers" -> AppRoutes.PROVIDERS
    "app://settings/knowledge" -> AppRoutes.KNOWLEDGE
    "app://about" -> AppRoutes.ABOUT
    "app://update" -> AppRoutes.SETTINGS
    "app://announcements" -> AppRoutes.NEWS
    else -> AppRoutes.NEWS
}

private fun effectiveLanguage(preference: String, deviceLanguage: String): String = when {
    preference.startsWith("en", true) -> "en-US"
    preference.startsWith("zh", true) -> "zh-CN"
    preference.equals("system", true) && deviceLanguage.startsWith("en", true) -> "en-US"
    preference.equals("system", true) && deviceLanguage.startsWith("zh", true) -> "zh-CN"
    else -> "zh-CN"
}

private fun thirdPartyNoticeError(failure: Throwable, chinese: Boolean): String {
    val fallback = if (chinese) "第三方声明文件读取失败。" else "The third-party notice could not be read."
    return failure.message?.replace(Regex("[\\r\\n\\t]+"), " ")?.take(256)?.ifBlank { fallback } ?: fallback
}
