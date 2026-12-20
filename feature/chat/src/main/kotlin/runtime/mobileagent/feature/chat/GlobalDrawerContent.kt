// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.launch

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected

/**
 * Safe presentation data for a workspace in the global drawer.  The label and
 * status are supplied by the host; this model deliberately has no URI, path,
 * locator, serial, or backend handle field.
 */
@Immutable
data class ChatWorkspaceUi(
    val id: String,
    val label: String,
    val statusLabel: String = "",
    val authorityLabel: String = "",
)

/** A navigation entry rendered in the drawer's lower configuration section. */
@Immutable
data class ChatDrawerDestinationUi(
    val route: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
)

/**
 * The single drawer surface used by the conversation shell.  The app shell
 * owns modal/permanent drawer mechanics; this composable owns only the
 * content projection, so Chat never needs a second private navigation model.
 */
@Composable
fun GlobalDrawerContent(
    state: ChatUiState,
    actions: ChatActions,
    destinations: List<ChatDrawerDestinationUi> = state.drawerDestinations,
    selectedRoute: String? = null,
    onNavigate: (String) -> Unit = {},
    onClose: () -> Unit = {},
    permanent: Boolean = false,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    olderTitles: OlderChatTitles? = null,
) {
    val zh = state.language.equals("zh-CN", ignoreCase = true)
    var query by rememberSaveable { mutableStateOf("") }
    val normalizedQuery = query.trim()
    val search = normalizedQuery.takeIf {
        olderTitles != null && state.hasMoreSessions && !state.loading && (visible || permanent)
    }.orEmpty()
    DisposableEffect(olderTitles, search, state.language) {
        if (search.isNotEmpty()) olderTitles?.search(search)
        onDispose { if (search.isNotEmpty()) olderTitles?.search("") }
    }
    val older = olderTitles?.result?.takeIf { search.isNotEmpty() && it.query == search }
    val querying = search.isNotEmpty() && (older == null || older.loading)
    val results = remember(state.sessions, state.agents, state.workspaces, normalizedQuery, older?.sessions) {
        val rows = if (older?.sessions.isNullOrEmpty()) state.sessions
            else (state.sessions + older.sessions).distinctBy { it.id }
        drawerResults(rows, state.agents, state.workspaces, normalizedQuery)
    }
    val visibleAgents = results.agents
    val visibleWorkspaces = results.workspaces
    val sessionsByAgent = results.sessions
    val settings = destinations.firstOrNull { it.route == "settings" }
    val routes = remember(destinations) {
        destinations.distinctBy { it.route }.filterNot { it.route == "settings" }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var editingSearch by remember { mutableStateOf(false) }
    fun finishSearch() {
        if (!editingSearch) return
        // On a persistent sidebar, clearing focus on old Android can immediately focus
        // the same editor again and reopen its keyboard. Keep the query available there.
        if (!permanent) {
            editingSearch = false
            focus.clearFocus(force = true)
        }
        keyboard?.hide()
    }
    fun dismiss() {
        finishSearch()
        if (!permanent) query = ""
        onClose()
    }
    // A modal drawer can also close by a swipe, Back, an outside tap or a pending approval.
    LaunchedEffect(visible, permanent) {
        if (!visible && !permanent) {
            finishSearch()
            query = ""
        }
    }
    val short = shortKeyboardViewport()
    val palette = MaterialTheme.colorScheme
    val inNavigation by remember(list) {
        derivedStateOf {
            list.canScrollBackward && (!list.canScrollForward ||
                list.layoutInfo.visibleItemsInfo.firstOrNull()?.key.toString().startsWith("destination:") ||
                list.layoutInfo.visibleItemsInfo.any { it.key == "drawer-navigation-title" })
        }
    }
    LaunchedEffect(normalizedQuery) {
        if (normalizedQuery.isNotEmpty()) list.scrollToItem(0)
    }

    Column(modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxWidth().weight(1f).testTag("global.drawer"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (!short) item(key = "drawer-header") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { actions.onNewSession(); dismiss() },
                        enabled = state.canStartNewFromDrawer(),
                        colors = ButtonDefaults.textButtonColors(contentColor = palette.onSurface),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("global.drawer.new"),
                    ) {
                        Icon(painterResource(R.drawable.chat_new), null, Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.ui_new_conversation_9878af0c), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (!permanent) IconButton(onClick = ::dismiss,
                        modifier = Modifier.size(48.dp).testTag("global.drawer.close")) {
                        Icon(Icons.Filled.Close, stringResource(R.string.ui_close_6cf4a777))
                    }
                }
            }
            item(key = "drawer-search") {
                // A closed modal drawer remains composed. Some keyboards restore focus to the
                // first enabled text field even after clearFocus(), leaving an invisible editor.
                DrawerSearch(query, enabled = visible || permanent,
                    onChange = { query = it },
                    onFocus = { focused -> if (permanent || focused) editingSearch = focused },
                    onSearch = { keyboard?.hide() })
            }
            if (!short) item(key = "drawer-sessions-title") {
                Text(
                    stringResource(R.string.ui_recent_conversations_90c40dce),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .padding(top = 8.dp, bottom = 2.dp)
                        .testTag("global.drawer.sessions"),
                )
            }
            if (visibleAgents.isEmpty() && results.orphans.isEmpty() && !querying && older?.failed != true) {
                item(key = "drawer-empty") {
                    Text(
                        stringResource(if (normalizedQuery.isEmpty()) R.string.ui_no_conversations_81fbc382 else R.string.ui_no_matching_conversations_c7c1240d),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            } else {
                visibleAgents.forEach { agent ->
                    val sessions = sessionsByAgent[agent.id].orEmpty()
                    val showGroup = !short || normalizedQuery.isBlank() || sessions.isEmpty()
                    val simple = showGroup && normalizedQuery.isEmpty() && sessions.all { it.workspaceUnbound }
                    if (showGroup) item(key = "agent:${agent.id}") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                agent.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.onSurface,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                                    .clickable { actions.onSelectAgent(agent.id); dismiss() }
                                    .heightIn(min = 48.dp).padding(start = 10.dp, top = 14.dp, bottom = 10.dp)
                                    .testTag("global.drawer.agent.${agent.id}"),
                            )
                            IconButton(onClick = { actions.onAuthorizeWorkspaceForAgent(agent.id); dismiss() },
                                modifier = Modifier.size(48.dp).testTag("global.drawer.agent.workspace.${agent.id}")) {
                                Icon(painterResource(R.drawable.chat_folder), stringResource(R.string.ui_manage_agent_workspace_a54c525c),
                                    Modifier.size(20.dp), tint = palette.onSurfaceVariant)
                            }
                            IconButton(onClick = { actions.onNewSessionForAgent(agent.id); dismiss() },
                                enabled = !state.streaming && !state.loading,
                                modifier = Modifier.size(48.dp).testTag("global.drawer.agent.new.${agent.id}")) {
                                Icon(painterResource(R.drawable.chat_new), stringResource(R.string.ui_new_under_this_agent_39126f72),
                                    Modifier.size(19.dp), tint = palette.onSurfaceVariant)
                            }
                        }
                    }
                    items(sessions, key = { "session:${it.id}" }) { session ->
                        SessionActionItem(
                            sessionId = session.id,
                            actions = state.sessionActions,
                            zh = zh,
                            onClick = { actions.onSelectSession(session.id); dismiss() },
                            onAction = actions.onSessionAction,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { selected = session.id == state.selectedSessionId }
                                .testTag("global.drawer.session.${session.id}"),
                        ) { DrawerSessionSurface(session, session.id == state.selectedSessionId,
                            grouped = showGroup, simple = simple) }
                    }
                }
                val orphanSessions = results.orphans
                if (orphanSessions.isNotEmpty()) {
                    item(key = "orphan-header") {
                        Text(
                            stringResource(R.string.ui_other_conversations_820584af),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    items(orphanSessions.distinctBy { it.id }, key = { "orphan:${it.id}" }) { session ->
                        SessionActionItem(
                            sessionId = session.id,
                            actions = state.sessionActions,
                            zh = zh,
                            onClick = { actions.onSelectSession(session.id); dismiss() },
                            onAction = actions.onSessionAction,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { selected = session.id == state.selectedSessionId }
                                .testTag("global.drawer.session.${session.id}"),
                        ) { DrawerSessionSurface(session, session.id == state.selectedSessionId) }
                    }
                }
            }

            if (search.isNotEmpty()) {
                item(key = "drawer-older-titles") {
                    if (querying) {
                        Text(stringResource(R.string.chat_search_older), style = MaterialTheme.typography.bodySmall,
                            color = palette.onSurfaceVariant, modifier = Modifier.padding(10.dp)
                                .testTag("global.drawer.search.loading"))
                    } else if (older?.failed == true || older?.more == true) {
                        TextButton(onClick = { olderTitles?.loadMore() },
                            modifier = Modifier.fillMaxWidth().testTag("global.drawer.search.more")) {
                            Text(stringResource(if (older.failed) R.string.chat_search_retry else R.string.chat_search_more))
                        }
                    } else {
                        Text(stringResource(R.string.chat_search_scope), style = MaterialTheme.typography.bodySmall,
                            color = palette.onSurfaceVariant, modifier = Modifier.padding(10.dp)
                                .testTag("global.drawer.search.done"))
                    }
                }
            } else if (state.hasMoreSessions) {
                item(key = "drawer-more-sessions") {
                    TextButton(onClick = actions.onLoadMoreSessions,
                        modifier = Modifier.fillMaxWidth().testTag("chat.sessions.loadMore")) {
                        Text(stringResource(R.string.chat_load_more_sessions))
                    }
                }
            }

            if (normalizedQuery.isEmpty() || visibleWorkspaces.isNotEmpty()) {
                item(key = "drawer-workspace-divider") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                if (state.currentAuthorityLabel.isNotBlank()) item(key = "drawer-authority") {
                    Text(state.currentAuthorityLabel, style = MaterialTheme.typography.labelLarge,
                        color = palette.onSurfaceVariant, modifier = Modifier.padding(horizontal = 10.dp).testTag("global.drawer.authority"))
                }
                if (visibleWorkspaces.isNotEmpty()) {
                    item(key = "drawer-workspaces-title") {
                        Text(
                            stringResource(R.string.ui_workspaces_592e0578),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier
                                .padding(top = 8.dp, bottom = 2.dp)
                                .testTag("global.drawer.workspaces"),
                        )
                    }
                    items(visibleWorkspaces, key = { "workspace:${it.id}" }) { workspace ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .testTag("global.drawer.workspace.${workspace.id}"),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            NavigationDrawerItem(
                                selected = workspace.id == state.selectedWorkspaceId,
                                onClick = { actions.onSelectWorkspace(workspace.id); dismiss() },
                                label = {
                                    Column {
                                        Text(workspace.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val detail = listOf(workspace.authorityLabel, workspace.statusLabel)
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · ")
                                        if (detail.isNotBlank()) {
                                            Text(
                                                detail,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                            if (workspace.id == state.selectedWorkspaceId) {
                                TextButton(
                                    onClick = { actions.onNewSessionForWorkspace(workspace.id); dismiss() },
                                    enabled = state.canCreateInCurrentContext(),
                                    modifier = Modifier
                                        .widthIn(min = 48.dp)
                                        .testTag("global.drawer.workspace.new.${workspace.id}"),
                                ) {
                                    Text(stringResource(R.string.ui_new_5a5d1d13), maxLines = 1)
                                }
                            }
                        }
                    }
                }
                item(key = "drawer-open-workspace") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (state.liveSelectedAgent() == null) {
                            IconButton(onClick = {}, enabled = false,
                                modifier = Modifier.size(48.dp).testTag("global.drawer.workspace.open")) {
                                Icon(painterResource(R.drawable.chat_folder), stringResource(R.string.ui_open_workspace_3a7608fa))
                            }
                            Text(
                                stringResource(R.string.chat_workspace_prerequisite),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.onSurfaceVariant,
                                modifier = Modifier.weight(1f).testTag("global.drawer.workspace.requires-agent"),
                            )
                        } else {
                            TextButton(
                                onClick = { actions.onOpenWorkspacePicker(); dismiss() },
                                colors = ButtonDefaults.textButtonColors(contentColor = palette.onSurface),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("global.drawer.workspace.open"),
                            ) {
                                Icon(painterResource(R.drawable.chat_folder), null, Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(stringResource(R.string.ui_open_workspace_3a7608fa), Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            if (routes.isNotEmpty()) {
                item(key = "drawer-navigation-divider") {
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                }
                item(key = "drawer-navigation-title") {
                    Text(
                        stringResource(R.string.ui_manage_1f04c52a),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .padding(top = 8.dp, bottom = 2.dp)
                            .testTag("global.drawer.navigation"),
                    )
                }
                items(routes, key = { "destination:${it.route}" }) { destination ->
                    NavigationDrawerItem(
                        selected = selectedRoute == destination.route,
                        onClick = { onNavigate(destination.route); dismiss() },
                        label = { Text(destination.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        icon = destination.icon?.let { image -> { Icon(image, null, Modifier.size(21.dp)) } },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("global.drawer.navigation.${destination.route}"),
                    )
                }
            }
            item(key = "drawer-bottom-space") { Spacer(Modifier.height(12.dp)) }
        }
        if (!short && (routes.isNotEmpty() || settings != null)) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (routes.isNotEmpty() && (list.canScrollForward || list.canScrollBackward)) TextButton(
                    onClick = {
                        finishSearch()
                        scope.launch {
                            // The navigation heading precedes the routes and the bottom spacer.
                            val heading = (list.layoutInfo.totalItemsCount - routes.size - 2).coerceAtLeast(0)
                            list.scrollToItem(if (inNavigation) 0 else heading)
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = palette.onSurface),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("global.drawer.jump"),
                ) {
                    Icon(painterResource(R.drawable.chat_grid), null, Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (inNavigation) R.string.ui_chats_b73b26c8 else R.string.chat_drawer_tools),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (settings != null) TextButton(
                    onClick = { onNavigate(settings.route); dismiss() },
                    colors = ButtonDefaults.textButtonColors(contentColor = palette.onSurface),
                    modifier = Modifier.heightIn(min = 48.dp).semantics { selected = selectedRoute == settings.route }
                        .testTag("global.drawer.navigation.settings"),
                ) {
                    settings.icon?.let { Icon(it, null, Modifier.size(19.dp)); Spacer(Modifier.width(6.dp)) }
                    Text(settings.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun DrawerSearch(
    query: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
    onFocus: (Boolean) -> Unit,
    onSearch: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value = query,
        enabled = enabled,
        onValueChange = onChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .onFocusChanged { onFocus(it.isFocused) }
            .background(colors.surfaceVariant, RoundedCornerShape(18.dp)).testTag("global.drawer.search"),
        decorationBox = { inner ->
            Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, stringResource(R.string.ui_search_05fdb9c1), Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 10.dp)) {
                    if (query.isEmpty()) Text(stringResource(R.string.chat_search_hint),
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
                if (query.isNotEmpty()) IconButton(onClick = { onChange("") },
                    modifier = Modifier.size(48.dp).testTag("global.drawer.search.clear")) {
                    Icon(Icons.Filled.Close, stringResource(R.string.chat_clear_search), Modifier.size(19.dp))
                }
            }
        },
    )
}

@Composable
private fun DrawerSessionSurface(
    session: ChatSessionUi, selected: Boolean, grouped: Boolean = false, simple: Boolean = false,
) {
    androidx.compose.material3.Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart) {
            // Only collapse the redundant unbound label for homogeneous, grouped rows.
            // Mixed groups, large type, search and unavailable bindings keep their full context.
            if (simple && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.25f) {
                Row(Modifier.fillMaxWidth().semantics { stateDescription = session.workspaceLabel },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(session.groupedTitle(), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge)
                    if (session.timeLabel.isNotBlank()) {
                        Text(session.timeLabel, maxLines = 1, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else DrawerSessionLabel(session, grouped)
        }
    }
}

@Composable
private fun DrawerSessionLabel(session: ChatSessionUi, grouped: Boolean) {
    Column {
        Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        val detail = listOf(session.workspaceLabel, if (grouped) "" else session.agentName, session.timeLabel)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        if (detail.isNotBlank()) {
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
