// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import androidx.compose.ui.res.stringResource

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.activity.compose.BackHandler
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch

data class ChatSessionUi(
    val id: String,
    val title: String,
    val preview: String = "",
    val timeLabel: String = "",
    val unread: Boolean = false,
    val agentName: String = "",
    /** Stable agent identity used only for local sidebar grouping. */
    val agentId: String? = null,
    /** Friendly workspace label only; never a path, URI, or locator. */
    val workspaceLabel: String = "",
    /** Only a confirmed absent binding can omit repeated visual metadata. */
    val workspaceUnbound: Boolean = false,
)

data class ChatMessageUi(
    val id: String,
    val role: String,
    val text: String,
    val timeLabel: String = "",
    val citationIds: List<String> = emptyList(),
    val streaming: Boolean = false,
    /** Real provider-returned reasoning only; blank means no reasoning UI. */
    val reasoning: String = "",
    /** True while the provider is still sending the reasoning part. */
    val reasoningStreaming: Boolean = false,
    /** Optional compact event summary for tool/diff/test rows. */
    val eventSummary: String = "",
    /** Images the user uploaded with this message; originals stay in app storage. */
    val attachedImages: Int = 0,
    val trpgToolCard: ChatTrpgToolCardUi? = null,
    /** Host-recorded identity only. Used for a short label, never to authorize an operation. */
    val toolName: String? = null,
)

/** A display projection only. Durable assistant/tool records keep their protocol order. */
data class ChatTimelineItem(
    val message: ChatMessageUi,
    val toolEvents: List<ChatMessageUi> = emptyList(),
    val sourceIds: Set<String> = setOf(message.id),
    val orderedMessages: List<ChatMessageUi> = listOf(message),
)

fun groupConversationMessages(messages: List<ChatMessageUi>): List<ChatTimelineItem> = buildList {
    // Accumulate a tool loop once. Repeated list + item and string concatenation copied the
    // entire turn on every continuation, including during incremental token delivery.
    val parts = mutableListOf<ChatMessageUi>()
    fun flush() {
        if (parts.isEmpty()) return
        if (parts.size == 1) {
            add(ChatTimelineItem(parts.single()))
        } else {
            val replies = parts.filter { it.role.equals("assistant", true) }
            val last = replies.last()
            val message = if (replies.size == 1) last else replies.first().copy(
                text = replies.map { it.text }.filter(String::isNotBlank).joinToString("\n\n"),
                reasoning = replies.map { it.reasoning }.filter(String::isNotBlank).joinToString("\n\n"),
                reasoningStreaming = last.reasoningStreaming,
                eventSummary = replies.map { it.eventSummary }.filter(String::isNotBlank).distinct().joinToString("\n"),
                citationIds = replies.flatMap { it.citationIds }.distinct(),
                streaming = last.streaming,
                timeLabel = last.timeLabel,
            )
            add(ChatTimelineItem(
                message, toolEvents = parts.filter { isToolEventRow(it.role) },
                sourceIds = parts.mapTo(linkedSetOf()) { it.id }, orderedMessages = parts.toList(),
            ))
        }
        parts.clear()
    }
    messages.forEach { next ->
        when {
            next.role.equals("assistant", true) -> parts.add(next)
            isToolEventRow(next.role) && parts.isNotEmpty() -> parts.add(next)
            else -> {
                flush()
                add(ChatTimelineItem(next))
            }
        }
    }
    flush()
}

data class ChatCitationUi(
    val id: String,
    val title: String,
    val source: String,
    val excerpt: String,
    val location: String = "",
    val verified: Boolean = false,
    /** Validated evidence bytes supplied by the host; the UI never reads a path or secret. */
    val imageBytes: ByteArray? = null,
    /** Host-supplied immutable source identity; never inferred from titles or excerpts. */
    val knowledgeBaseId: String = "",
    val documentVersionId: String = "",
    val chunkId: String = "",
    val assetId: String? = null,
)

/** Every presentation is a separate decision, even if a provider reuses the ID and arguments. */
class ChatToolApprovalUi(
    val id: String,
    val name: String,
    val summary: String,
    val confirmationRequired: Boolean = true,
    val externalEffect: Boolean = false,
    /** Structured details are rendered locally and are never sent back to the model. */
    val command: String? = null,
    val cwd: String? = null,
    val authority: String? = null,
    val dangerousMode: String? = null,
    val highRisk: Boolean = false,
    val phone: PhoneToolApproval? = null,
)

data class ChatPromptLayerUi(val label: String, val text: String, val editable: Boolean = false)

data class ChatRequestPreviewUi(
    val method: String,
    val url: String,
    val headers: String = "",
    val body: String = "",
    val redacted: Boolean = true,
)

data class ChatAgentOptionUi(val id: String, val label: String)

/** A picked image waiting in the composer. The thumbnail is a small, already-decoded preview. */
data class ChatPendingImageUi(
    val id: String,
    val mediaType: String,
    val byteLength: Int,
    val thumbnail: Bitmap? = null,
)

const val CHAT_MAX_PENDING_IMAGES = 8

data class ChatCompactionUi(
    val id: String, val state: String, val sourceMessageIds: List<String>,
    val summaryJson: String?, val modelId: String, val reason: String,
    val beforeUnits: Long, val afterUnits: Long, val inputTokens: Int, val outputTokens: Int,
    val inputHash: String, val createdAt: String,
)

enum class ChatThreadWorkspaceState {
    BOUND,
    UNBOUND_AGENT_DEFAULT_AVAILABLE,
    UNBOUND_NO_AGENT_DEFAULT,
}

/**
 * UI-only summary of the workspace owned by the selected Agent. Workspace
 * grants are configured in Agent settings and are shared by that Agent's
 * sessions; the chat surface never mutates them.
 */
data class ChatWorkspaceAccessUi(
    val agentLabel: String = "",
    val workspaceSummary: String = "",
    val systemAccessLabel: String = "",
    val permissionLabel: String = "",
    val notice: String = "",
    val threadWorkspaceState: ChatThreadWorkspaceState = ChatThreadWorkspaceState.UNBOUND_NO_AGENT_DEFAULT,
    val agentDefaultWorkspaceId: String? = null,
    val agentDefaultWorkspaceLabel: String = "",
    val agentDefaultUnavailable: Boolean = false,
)

/** Fixed copy is resolved at composition time so a language change updates existing sessions. */
fun ChatWorkspaceAccessUi.localizedWorkspaceSummary(zh: Boolean): String = workspaceSummary.ifBlank {
    when (threadWorkspaceState) {
        ChatThreadWorkspaceState.BOUND -> if (zh) "已绑定工作区" else "Bound workspace"
        ChatThreadWorkspaceState.UNBOUND_AGENT_DEFAULT_AVAILABLE -> if (zh) "当前会话无工作区" else "No workspace for this conversation"
        ChatThreadWorkspaceState.UNBOUND_NO_AGENT_DEFAULT -> if (zh) "未配置工作区" else "No workspace"
    }
}

fun ChatWorkspaceAccessUi.localizedPermission(zh: Boolean): String = permissionLabel.ifBlank {
    when {
        threadWorkspaceState == ChatThreadWorkspaceState.BOUND -> if (zh) "已绑定" else "Bound"
        threadWorkspaceState == ChatThreadWorkspaceState.UNBOUND_AGENT_DEFAULT_AVAILABLE ->
            if (zh) "当前会话未绑定；默认值仅用于新会话" else "Unbound conversation; the default applies only to new conversations"
        agentDefaultUnavailable -> if (zh) "默认工作区授权已撤销或不可用" else "Default workspace access was revoked or is unavailable"
        else -> if (zh) "尚未授权此会话" else "This conversation has no workspace access"
    }
}

@Composable
private fun ChatWorkspaceAccessUi.localizedNotice(): String = notice.ifBlank {
    stringResource(when (threadWorkspaceState) {
        ChatThreadWorkspaceState.BOUND -> R.string.chat_workspace_fixed
        ChatThreadWorkspaceState.UNBOUND_AGENT_DEFAULT_AVAILABLE -> R.string.chat_workspace_new_only
        ChatThreadWorkspaceState.UNBOUND_NO_AGENT_DEFAULT -> if (agentDefaultUnavailable)
            R.string.chat_workspace_revoked else R.string.chat_workspace_none
    })
}

/** Resolve every status field at the rendering boundary, preserving real workspace titles. */
@Composable
fun ChatWorkspaceAccessUi.localized(zh: Boolean, currentAgentLabel: String): ChatWorkspaceAccessUi = copy(
    agentLabel = agentLabel.ifBlank { currentAgentLabel },
    workspaceSummary = localizedWorkspaceSummary(zh),
    permissionLabel = localizedPermission(zh),
    systemAccessLabel = systemAccessLabel.ifBlank { if (zh) "未启用系统增强访问" else "System access is not enabled" },
    notice = localizedNotice(),
)

/**
 * The approval callback intentionally has no session/persistent option.  This
 * card grants the current invocation only; capability grants are a separate
 * policy/repository operation and must never be inferred from a button click.
 */
enum class ToolApprovalChoice { APPROVE, REJECT }

/** Safe, host-supplied state for the request inspector. */
enum class ChatRequestInspectorAvailability {
    DISABLED,
    NOT_PREPARED,
    CONTEXT_LOST,
    READY,
}

data class ChatUiState(
    val sessions: List<ChatSessionUi> = emptyList(),
    val archivedSessions: List<ChatSessionUi> = emptyList(),
    val selectedSessionArchived: Boolean = false,
    val sessionActions: List<SessionAction> = listOf(SessionAction.ARCHIVE),
    val selectedSessionId: String? = null,
    val agents: List<ChatAgentOptionUi> = emptyList(),
    val selectedAgentId: String? = null,
    val messages: List<ChatMessageUi> = emptyList(),
    val input: String = "",
    val streaming: Boolean = false,
    val status: String = "",
    val statusKind: String = "",
    val textDegradation: Boolean = false,
    val citations: List<ChatCitationUi> = emptyList(),
    val selectedCitationId: String? = null,
    val pendingTool: ChatToolApprovalUi? = null,
    val promptLayers: List<ChatPromptLayerUi> = emptyList(),
    val requestPreview: ChatRequestPreviewUi? = null,
    /**
     * Nullable for compatibility with hosts that only provide the legacy
     * preview field.  The UI derives READY/NOT_PREPARED in that case; a host
     * can provide DISABLED or CONTEXT_LOST explicitly without exposing data.
     */
    val requestInspectorAvailability: ChatRequestInspectorAvailability? = null,
    val inspectorOpen: Boolean = false,
    val loading: Boolean = false,
    val hasMoreSessions: Boolean = false,
    val hasMoreArchivedSessions: Boolean = false,
    val hasMoreMessages: Boolean = false,
    val loadingEarlierMessages: Boolean = false,
    val error: String? = null,
    /** Optional host supplied empty-state copy; a blank value uses the session-aware default. */
    val emptyMessage: String = "",
    val language: String = "zh-CN",
    val workspaceAccess: ChatWorkspaceAccessUi = ChatWorkspaceAccessUi(),
    /** Safe workspace summaries used by the global drawer; no URI or path. */
    val workspaces: List<ChatWorkspaceUi> = emptyList(),
    val selectedWorkspaceId: String? = null,
    val currentAuthorityLabel: String = "",
    val drawerDestinations: List<ChatDrawerDestinationUi> = emptyList(),
    val modelLabel: String = "",
    val compactions: List<ChatCompactionUi> = emptyList(),
    /** Images picked for the next message; empty when the host does not support uploads. */
    val pendingImages: List<ChatPendingImageUi> = emptyList(),
)

/** Conversation presentation shared by the app shell and chat route. */
@Composable
fun rememberConversationPresentation(source: State<ChatUiState>): State<ChatUiState> = remember(source) {
    // Draft changes are read by the composer. They must not invalidate the
    // drawer, transcript, or markdown layout on every IME edit.
    derivedStateOf { source.value.copy(input = "") }
}

data class ChatActions(
    val onSessionAction: (String, SessionAction) -> Unit = { _, _ -> },
    val onRestoreSession: (String) -> Unit = {},
    val onInput: (String) -> Unit = {},
    val onSend: () -> Unit = {},
    /** Null hides the attach button (host without image upload support). */
    val onPickImages: (() -> Unit)? = null,
    val onRemovePendingImage: (String) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onToggleDegradation: (Boolean) -> Unit = {},
    val onSelectSession: (String) -> Unit = {},
    val onLoadMoreSessions: () -> Unit = {},
    val onLoadMoreArchivedSessions: () -> Unit = {},
    val onLoadEarlierMessages: () -> Unit = {},
    val onNewSession: () -> Unit = {},
    val onNewSessionForAgent: (String) -> Unit = {},
    val onSelectAgent: (String) -> Unit = {},
    val onOpenCitation: (String) -> Unit = {},
    val onCloseCitation: () -> Unit = {},
    val onToolApproval: (ToolApprovalChoice) -> Unit = {},
    val onOpenRequestInspector: () -> Unit = {},
    val onCloseRequestInspector: () -> Unit = {},
    /** Opens Agent settings; workspace grants are changed there only. */
    val onOpenAgentSettings: (String?) -> Unit = {},
    val onSelectWorkspace: (String) -> Unit = {},
    val onNewSessionForWorkspace: (String) -> Unit = {},
    val onOpenWorkspacePicker: () -> Unit = {},
    /** Opens the SAF/workspace picker for a specific Agent without creating a session. */
    val onAuthorizeWorkspaceForAgent: (String) -> Unit = {},
    val onMovePendingImage: ((String, Int) -> Unit)? = null,
    val onPreviewPendingImage: (suspend (String) -> Bitmap?)? = null,
)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun ChatScreen(state: ChatUiState, actions: ChatActions = ChatActions(), modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        var drawerOpen by rememberSaveable { mutableStateOf(false) }
        var workspaceOpen by rememberSaveable { mutableStateOf(false) }
        var workspaceTarget by rememberSaveable { mutableStateOf<String?>(null) }
        var workspaceTargetLabel by rememberSaveable { mutableStateOf("") }
        val drawerState = rememberDrawerState(if (drawerOpen) DrawerValue.Open else DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        val closeDrawer: () -> Unit = {
            drawerOpen = false
            scope.launch { drawerState.close() }
        }
        val openWorkspace: (String?, String) -> Unit = { targetId, targetLabel ->
            workspaceTarget = targetId
            workspaceTargetLabel = targetLabel
            workspaceOpen = true
            closeDrawer()
        }
        BackHandler(enabled = drawerOpen || workspaceOpen) {
            when {
                workspaceOpen -> workspaceOpen = false
                else -> closeDrawer()
            }
        }
        val content: @Composable () -> Unit = {
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    ConversationSidebar(
                        state = state,
                        actions = actions,
                        onOpenWorkspace = openWorkspace,
                        modifier = Modifier.width(280.dp),
                    )
                    HorizontalDivider(modifier = Modifier.fillMaxHeight().width(1.dp))
                    ChatConversationContent(
                        state,
                        actions,
                        onOpenSidebar = {},
                        onOpenWorkspace = { openWorkspace(state.selectedAgentId, state.agents.firstOrNull { it.id == state.selectedAgentId }?.label.orEmpty()) },
                        modifier = Modifier.weight(1f).fillMaxHeight().padding(16.dp),
                    )
                }
            } else {
                Column(Modifier.fillMaxSize().padding(12.dp)) {
                    ChatConversationContent(
                        state,
                        actions,
                        onOpenSidebar = {
                            drawerOpen = true
                            scope.launch { drawerState.open() }
                        },
                        onOpenWorkspace = { openWorkspace(state.selectedAgentId, state.agents.firstOrNull { it.id == state.selectedAgentId }?.label.orEmpty()) },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
        }
        if (wide) {
            content()
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = state.pendingTool == null,
                drawerContent = {
                    ModalDrawerSheet {
                        ConversationSidebar(
                            state = state,
                            actions = actions,
                            onClose = closeDrawer,
                            onOpenWorkspace = openWorkspace,
                            modifier = Modifier.fillMaxWidth(0.9f),
                        )
                    }
                },
            ) { content() }
        }
        if (workspaceOpen) {
            // Sessions only surface the Agent-owned workspace summary. Any
            // grant or backend change belongs to the Agent settings screen.
            val target = if (workspaceTarget == state.selectedAgentId || workspaceTarget == null) {
                state.workspaceAccess.copy(agentLabel = workspaceTargetLabel)
            } else {
                ChatWorkspaceAccessUi(
                    agentLabel = workspaceTargetLabel,
                    notice = if (state.language.equals("zh-CN", true)) {
                        "请进入该智能体设置查看和修改它的工作区。"
                    } else {
                        "Open this Agent's settings to view or change its workspace."
                    },
                )
            }
            ChatWorkspaceAccessSheet(
                state = target,
                zh = state.language.equals("zh-CN", true),
                onDismiss = { workspaceOpen = false },
                onOpenAgentSettings = {
                    workspaceOpen = false
                    actions.onOpenAgentSettings(workspaceTarget?.takeIf { id -> state.agents.any { it.id == id } })
                },
            )
        }
    }
    state.selectedCitationId?.let { id -> state.citations.firstOrNull { it.id == id } }?.let {
        CitationDialog(it, actions.onCloseCitation, state.language.equals("zh-CN", true))
    }
}

/**
 * Canonical conversation surface for the global app shell.  It intentionally
 * owns no drawer or navigation state: the application shell supplies
 * [onOpenDrawer], while this surface keeps only conversation-local UI.
 * [ChatScreen] remains as a compatibility wrapper for older hosts and tests.
 */
@Composable
fun ConversationScreen(
    state: ChatUiState,
    actions: ChatActions = ChatActions(),
    onOpenDrawer: () -> Unit = {},
    onOpenWorkspace: () -> Unit = {},
    showGlobalMenu: Boolean = true,
    modifier: Modifier = Modifier,
    input: () -> String = { state.input },
    headerInShell: Boolean = false,
    emptyContent: (@Composable () -> Unit)? = null,
    canCompose: Boolean = true,
    find: ConversationFindState = remember(state.selectedSessionId, state.selectedAgentId,
        state.loading, state.pendingTool == null) { ConversationFindState() },
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        ChatConversationContent(
            state = state,
            actions = actions,
            onOpenSidebar = onOpenDrawer,
            onOpenWorkspace = onOpenWorkspace,
            modifier = Modifier.fillMaxSize(),
            minimalHeader = true,
            headerInShell = headerInShell,
            find = find,
            emptyContent = emptyContent,
            canCompose = canCompose,
            showGlobalMenu = showGlobalMenu,
            input = input,
        )
    }
    state.selectedCitationId?.let { id -> state.citations.firstOrNull { it.id == id } }?.let {
        CitationDialog(it, actions.onCloseCitation, state.language.equals("zh-CN", true))
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun ChatConversationContent(
    state: ChatUiState,
    actions: ChatActions,
    onOpenSidebar: () -> Unit,
    onOpenWorkspace: () -> Unit,
    modifier: Modifier,
    find: ConversationFindState? = null,
    minimalHeader: Boolean = false,
    headerInShell: Boolean = false,
    emptyContent: (@Composable () -> Unit)? = null,
    canCompose: Boolean = true,
    showGlobalMenu: Boolean = true,
    input: () -> String = { state.input },
) {
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        // Pad the transcript only. A modal scrim must cover the gutters as well as the text.
        val transcript = if (minimalHeader) Modifier.widthIn(max = 800.dp).fillMaxSize().padding(horizontal = 16.dp)
            else Modifier.fillMaxSize()
        Column(if (state.pendingTool == null) transcript else transcript.semantics { invisibleToUser() }) {
            val activeFind = find?.takeIf { it.activeIn(state) }
            val finding = activeFind != null
            val shortViewport = shortTranscriptViewport(finding)
            // Measure the composer (including the IME) before banners. A long status, a
            // default workspace notice or a recovery action cannot take away the input row.
            Column(Modifier.weight(1f).fillMaxWidth()) {
                if (!headerInShell && !finding) ChatHeader(
                    state,
                    actions,
                    onOpenSidebar,
                    onOpenWorkspace,
                    minimal = minimalHeader,
                    find = find,
                    showGlobalMenu = showGlobalMenu,
                )
                val timeline = remember(state.messages) { groupConversationMessages(state.messages) }
                // The optional earlier-history button occupies the first lazy-list item.
                val rowOffset = if (state.hasMoreMessages) 1 else 0
                // Wait for the first page before creating the saved list. Measure from the newest
                // row immediately instead of laying out the oldest rows and jumping on the next frame.
                val listState = if (timeline.isEmpty()) remember(state.selectedSessionId) { LazyListState() }
                else rememberSaveable(state.selectedSessionId, saver = LazyListState.Saver) {
                    LazyListState(timeline.lastIndex + rowOffset)
                }
                var followLatest by rememberSaveable(state.selectedSessionId) { mutableStateOf(true) }
                val hit = if (activeFind != null) key(activeFind, state.selectedSessionId) {
                    ConversationFindBar(timeline, state.citations, onClose = { activeFind.open = false }) { index ->
                        followLatest = false
                        listState.scrollToItem(index + rowOffset)
                    }
                } else null
                UnboundWorkspaceDefaultCard(state, actions)
                if (state.selectedSessionArchived) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (state.language.equals("zh-CN", true)) "已归档的对话 · 只读" else "Archived conversation · Read only", Modifier.weight(1f))
                        TextButton(onClick = { state.selectedSessionId?.let(actions.onRestoreSession) }, modifier = Modifier.testTag("conversation.archive.restore")) {
                            Text(if (state.language.equals("zh-CN", true)) "恢复" else "Restore")
                        }
                    }
                }
                if (state.status.isNotBlank() && state.status != state.error) {
                    StatusLine(state.status, state.statusKind, state.pendingTool == null)
                }
                if (state.textDegradation) {
                    Text(if (shortViewport) stringResource(R.string.chat_text_only_short)
                        else if (state.language.equals("zh-CN", true)) "纯文本模式：原始图片不会发送给模型，视觉证据可能不完整。"
                        else "Text-only mode: original images are not sent to the model; visual evidence may be incomplete.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.testTag("conversation.visualDegradation"))
                }
                if (!shortViewport && !state.streaming && (state.status.contains("压缩失败") || state.status.contains("预算不足") ||
                        hasContextOverflowCode(state.status, state.error, state.messages.lastOrNull()?.eventSummary) ||
                        state.error?.contains("预算不足") == true ||
                        state.messages.lastOrNull()?.eventSummary?.let { it.contains("压缩失败") || it.contains("预算不足") } == true)) {
                    Text(if (state.language.equals("zh-CN", true)) "原始历史保留。可在智能体设置调整配置后新建会话；新会话不会自动复制历史或重做工具。"
                        else "Original history is retained. Adjust the Agent settings and start a new conversation; history and tool actions are not replayed.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(
                        onClick = actions.onNewSession,
                        enabled = state.canRecoverContextToNewSession(),
                        modifier = Modifier.testTag("conversation.contextRecovery.new"),
                    ) {
                        Text(if (state.language.equals("zh-CN", true)) "保留历史并新建会话" else "Keep history and start a new conversation")
                    }
                }
                val scrollScope = rememberCoroutineScope()
                val coveredIds = remember(state.compactions) {
                    state.compactions.lastOrNull { it.state == "SUCCEEDED" }?.sourceMessageIds.orEmpty().toSet()
                }
                val atBottom by remember(listState) {
                    derivedStateOf {
                        val info = listState.layoutInfo
                        val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
                        val viewportEnd = info.viewportEndOffset - info.afterContentPadding
                        // The last index alone is not "at bottom": a message taller than the viewport
                        // counts as followed only while its bottom edge is still inside the viewport.
                        last.index >= info.totalItemsCount - 1 && last.offset + last.size <= viewportEnd + 1
                    }
                }
                var autoScrolling by remember(listState) { mutableStateOf(false) }
                suspend fun scrollToNewest(forceJump: Boolean) {
                    if (timeline.isEmpty()) return
                    autoScrolling = true
                    try {
                        val target = timeline.lastIndex + rowOffset
                        val before = listState.layoutInfo
                        val visible = before.visibleItemsInfo.lastOrNull()
                        if (forceJump || visible == null || visible.index < target) {
                            // Animate a nearby jump, but never compose pages of historical
                            // answers just to skip past them.
                            if (forceJump && visible != null && target - visible.index <= 8)
                                listState.animateScrollToItem(target)
                            else listState.scrollToItem(target)
                        }
                        val after = listState.layoutInfo
                        val newest = after.visibleItemsInfo.lastOrNull()
                        if (newest != null) {
                            val end = after.viewportEndOffset - after.afterContentPadding
                            val overflow = newest.offset + newest.size - end
                            if (overflow > 0) listState.scrollBy(overflow.toFloat())
                        }
                    } finally {
                        autoScrolling = false
                    }
                }
                // Only user-initiated scrolling disables following; programmatic follow and
                // content-driven layout changes must not be mistaken for the user leaving the bottom.
                LaunchedEffect(listState) {
                    var readerScrolling = false
                    snapshotFlow { Triple(listState.isScrollInProgress, atBottom, autoScrolling) }.collect { (scrolling, bottom, automatic) ->
                        when {
                            automatic -> readerScrolling = false
                            scrolling -> {
                                readerScrolling = true
                                followLatest = false
                            }
                            readerScrolling -> {
                                // The keyboard going away can also expose the bottom. Only an
                                // actual scroll ending there should resume automatic following.
                                readerScrolling = false
                                if (bottom && listState.layoutInfo.visibleItemsInfo.isNotEmpty()) followLatest = true
                            }
                        }
                    }
                }
                val lastItem = timeline.lastOrNull()
                val followKey = lastItem?.let { item ->
                    listOf(
                        item.message.id,
                        item.message.text.length,
                        item.message.reasoning.length,
                        item.orderedMessages.sumOf { it.text.length },
                        item.sourceIds.size,
                        state.streaming,
                    )
                }
                LaunchedEffect(listState, followKey, state.loading, state.hasMoreMessages, finding) {
                    if (finding || state.loading || timeline.isEmpty()) return@LaunchedEffect
                    // IME animation, a multiline draft and split-screen resizing all change the
                    // viewport without producing a new message. Don't pull a reader out of history.
                    snapshotFlow { listState.layoutInfo.viewportSize }.collect { size ->
                        // An inset or editor change may emit during layout. scrollToItem forces
                        // a remeasure, which must not re-enter that same layout pass.
                        withFrameNanos { }
                        if (size.height > 0 && followLatest && !autoScrolling && !listState.isScrollInProgress) {
                            scrollToNewest(forceJump = false)
                        }
                    }
                }
                if (!shortViewport && !finding) ContextCompactionHistory(state.compactions, state.messages, state.language.equals("zh-CN", true)) { id ->
                    val index = timeline.indexOfFirst { id in it.sourceIds }
                    if (index >= 0) {
                        followLatest = false
                        autoScrolling = true
                        scrollScope.launch {
                            try { listState.scrollToItem(index + rowOffset) }
                            finally { autoScrolling = false }
                        }
                    }
                }
                if (state.loading) {
                    CenterState(if (state.language.equals("zh-CN", true)) "正在加载会话…" else "Loading conversations…", true, Modifier.weight(1f))
                } else if (state.messages.isEmpty()) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            state.error?.let { StatusLine(it, "error", state.pendingTool == null) }
                            if (emptyContent != null) emptyContent()
                            else if (state.error == null && !state.streaming && !shortViewport) {
                                Text(
                                    state.emptyMessage.ifBlank { stringResource(R.string.chat_welcome) },
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.testTag("conversation.welcome"),
                                )
                            }
                        }
                    }
                } else {
                    state.error?.let { StatusLine(it, "error", state.pendingTool == null) }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().testTag("conversation.list"),
                            contentPadding = PaddingValues(vertical = if (shortViewport) 2.dp else 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (state.hasMoreMessages) item(key = "earlier-history") {
                                TextButton(onClick = {
                                    // Prepending must not be overridden by the follow animation.
                                    followLatest = false
                                    actions.onLoadEarlierMessages()
                                }, enabled = !state.loadingEarlierMessages,
                                    modifier = Modifier.fillMaxWidth().testTag("conversation.history.loadEarlier")) {
                                    Text(stringResource(R.string.chat_load_earlier_messages))
                                }
                            }
                            items(timeline, key = { it.message.id }, contentType = { it.message.role }) { row ->
                                // Keep references stable for visible, unchanged rows as the last reply grows.
                                val item = remember(row) { row }
                                if (hit?.id == item.message.id) FindExcerpt(hit)
                                if (coveredIds.isNotEmpty()) item.sourceIds.filter { it in coveredIds }.forEach { sourceId ->
                                    Text(if (state.language.equals("zh-CN", true)) "已纳入上下文摘要 · 原文保留" else "Included in a context summary · original retained",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.testTag("conversation.summarized.$sourceId"))
                                }
                                MessageBubble(
                                    item = item,
                                    citations = state.citations,
                                    onCitation = actions.onOpenCitation,
                                    zh = state.language.equals("zh-CN", true),
                                    shortViewport = shortViewport,
                                    working = item == timeline.lastOrNull() && (state.streaming || state.pendingTool != null),
                                )
                            }
                        }
                        if (!atBottom) {
                            androidx.compose.material3.FilledTonalIconButton(
                                onClick = {
                                    followLatest = true
                                    scrollScope.launch { scrollToNewest(forceJump = true) }
                                },
                                modifier = Modifier.align(if (shortViewport) Alignment.BottomEnd else Alignment.BottomCenter)
                                    .padding(bottom = if (shortViewport) 0.dp else 6.dp)
                                    .size(48.dp).testTag("conversation.scroll.latest"),
                            ) {
                                Icon(androidx.compose.ui.res.painterResource(R.drawable.chat_arrow_down),
                                    contentDescription = stringResource(R.string.chat_jump_to_latest))
                            }
                        }
                    }
                }
            }
            // Keep Stop reachable during a run. In a short IME viewport the find field needs
            // the room otherwise occupied by a second editor.
            if (finding && shortViewport && !state.streaming) {
                Spacer(Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)))
            } else if (canCompose) Composer(state, actions, input)
        }
        state.pendingTool?.let { pending -> ToolApprovalSheet(pending, actions.onToolApproval) }
    }
}

@Composable
private fun UnboundWorkspaceDefaultCard(state: ChatUiState, actions: ChatActions) {
    if (state.workspaceAccess.threadWorkspaceState != ChatThreadWorkspaceState.UNBOUND_AGENT_DEFAULT_AVAILABLE) return
    // Once reading or writing, the header and its context sheet carry this information.
    // Offer the inline shortcut on a roomy, idle empty chat only.
    if (state.messages.isNotEmpty() || state.streaming || state.selectedSessionArchived || state.loading) return
    if (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 400 || chatKeyboardVisible()) return
    val workspaceId = state.workspaceAccess.agentDefaultWorkspaceId ?: return
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .testTag("conversation.unbound.defaultAvailable"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                state.workspaceAccess.localizedNotice(),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                stringResource(R.string.ui_agent_default_workspace_s_0ec344e3, (state.workspaceAccess.agentDefaultWorkspaceLabel)),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
            )
            OutlinedButton(
                onClick = { actions.onNewSessionForWorkspace(workspaceId) },
                enabled = state.canCreateInCurrentContext(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("conversation.unbound.newAtDefault"),
            ) {
                Text(
                    stringResource(R.string.ui_new_conversation_in_this_workspace_532596f7),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ChatHeader(
    state: ChatUiState,
    actions: ChatActions,
    onOpenSidebar: () -> Unit,
    onOpenWorkspace: () -> Unit,
    find: ConversationFindState?,
    minimal: Boolean = false,
    showGlobalMenu: Boolean = true,
) {
    if (minimal) {
        ConversationTopBar(
            state,
            actions,
            onOpenSidebar,
            onOpenWorkspace,
            find = find,
            showGlobalMenu = showGlobalMenu,
        )
        return
    }
    val zh = state.language.equals("zh-CN", true)
    val session = state.selectedSession()
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    session?.title?.takeIf { it.isNotBlank() } ?: if (zh) "对话" else "Chat",
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!session?.agentName.isNullOrBlank()) {
                    Text(
                        session?.agentName.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!session?.preview.isNullOrBlank()) {
                    Text(
                        session?.preview.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TextButton(
                onClick = onOpenSidebar,
                modifier = Modifier.testTag("chat.sidebar.open"),
            ) {
                Text(stringResource(R.string.ui_chats_b73b26c8), maxLines = 1)
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(
                onClick = actions.onNewSession,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            ) {
                Text(stringResource(R.string.ui_new_chat_6f463698), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            AgentChooser(state, actions.onSelectAgent)
            OutlinedButton(
                onClick = onOpenWorkspace,
                modifier = Modifier.testTag("chat.workspace.open"),
            ) {
                Text(stringResource(R.string.ui_files_5c80b454), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilterChip(
                selected = state.textDegradation,
                onClick = { actions.onToggleDegradation(!state.textDegradation) },
                label = { Text(stringResource(R.string.ui_text_only_78afb413), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
            TextButton(
                onClick = actions.onOpenRequestInspector,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.testTag("chat.requestInspector.open"),
            ) {
                Text(stringResource(R.string.ui_view_request_e63fbc35), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Context details are transient UI only; actions remain delegated to the host. */
@Composable
fun ConversationContextSheet(
    state: ChatUiState,
    onDismiss: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenAgentSettings: () -> Unit,
    onNewSession: () -> Unit,
    onNewSessionAtDefault: (String) -> Unit,
    onSwitchAgent: ((String) -> Unit)? = null,
) {
    val zh = state.language.equals("zh-CN", true)
    val hasLiveAgent = state.liveSelectedAgent() != null
    val agent = state.selectedAgentLabel() ?: stringResource(R.string.chat_no_agent_selected)
    val workspace = state.workspaceAccess.localizedWorkspaceSummary(zh)
    ChatDetailsSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .testTag("conversation.context.sheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.ui_current_context_349f8670), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.ui_agent_252fc75c), style = MaterialTheme.typography.labelLarge)
            Text(agent, style = MaterialTheme.typography.bodyLarge)
            if (state.selectedSessionId != null || state.selectedAgentId != null) {
                Text(stringResource(if (state.selectedSessionId != null) R.string.chat_context_snapshot
                    else R.string.chat_new_session_snapshot), style = MaterialTheme.typography.bodySmall)
            }
            if (state.modelLabel.isNotBlank()) {
                Text(stringResource(R.string.ui_model_44c0cd42), style = MaterialTheme.typography.labelLarge)
                Text(state.modelLabel, style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag("conversation.context.model"))
            }
            if (onSwitchAgent != null && !state.streaming && state.agents.any { it.id != state.selectedAgentId }) {
                var switching by rememberSaveable { mutableStateOf(false) }
                TextButton(onClick = { switching = !switching }, modifier = Modifier.testTag("conversation.context.switch")) {
                    Text(stringResource(R.string.chat_switch_agent))
                }
                if (switching) state.agents.filterNot { it.id == state.selectedAgentId }.forEach { option ->
                    TextButton(onClick = { onSwitchAgent(option.id) },
                        modifier = Modifier.fillMaxWidth().testTag("conversation.context.switch.${option.id}")) {
                        Text(option.label)
                    }
                }
            }
            Text(stringResource(R.string.ui_workspace_58a2bde1), style = MaterialTheme.typography.labelLarge)
            Text(workspace, style = MaterialTheme.typography.bodyLarge)
            if (state.workspaceAccess.threadWorkspaceState == ChatThreadWorkspaceState.UNBOUND_AGENT_DEFAULT_AVAILABLE &&
                state.workspaceAccess.agentDefaultWorkspaceId != null
            ) {
                Text(stringResource(R.string.ui_agent_default_workspace_e459a394), style = MaterialTheme.typography.labelLarge)
                Text(state.workspaceAccess.agentDefaultWorkspaceLabel, style = MaterialTheme.typography.bodyLarge)
                Button(
                    onClick = { onNewSessionAtDefault(requireNotNull(state.workspaceAccess.agentDefaultWorkspaceId)) },
                    enabled = state.canCreateInCurrentContext(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("conversation.context.newAtDefault"),
                ) {
                    Text(stringResource(R.string.ui_new_conversation_in_this_workspace_532596f7))
                }
            }
            if (state.workspaceAccess.systemAccessLabel.isNotBlank()) {
                Text(state.workspaceAccess.systemAccessLabel, style = MaterialTheme.typography.bodySmall)
            }
            if (state.workspaceAccess.localizedPermission(zh).isNotBlank()) {
                Text(
                    stringResource(R.string.ui_permission_s_76ae437c, (state.workspaceAccess.localizedPermission(zh))),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(
                onClick = onOpenWorkspace,
                enabled = hasLiveAgent,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("conversation.context.workspace"),
            ) {
                Text(stringResource(R.string.ui_view_workspace_b7713d6d))
            }
            OutlinedButton(
                onClick = onOpenAgentSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("conversation.context.agentSettings"),
            ) {
                Text(stringResource(R.string.ui_manage_agent_fbcf94f0))
            }
            Button(
                onClick = onNewSession,
                enabled = state.canCreateInCurrentContext(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("conversation.context.new"),
            ) {
                Text(stringResource(R.string.ui_new_conversation_843829cd))
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun AgentChooser(state: ChatUiState, onSelect: (String) -> Unit) {
    val zh = state.language.equals("zh-CN", true)
    var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val selected = state.agents.firstOrNull { it.id == state.selectedAgentId }
    if (state.agents.isEmpty()) {
        OutlinedButton(
            onClick = {},
            enabled = false,
            modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 112.dp, max = 180.dp),
        ) {
            Text(stringResource(R.string.ui_no_agent_222531b8), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.widthIn(max = 180.dp),
            ) {
                Text(
                    selected?.label ?: if (zh) "选择智能体" else "Choose agent",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                state.agents.forEach { agent ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                agent.label,
                                modifier = Modifier.widthIn(max = 180.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = { expanded = false; onSelect(agent.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ContextCompactionHistory(records: List<ChatCompactionUi>, messages: List<ChatMessageUi>, zh: Boolean, onSource: (String) -> Unit) {
    if (records.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.testTag("conversation.compaction.open")) {
        Text(if (zh) "上下文摘要 · ${records.count { it.state == "SUCCEEDED" }} 次完成" else
            "Context summaries · ${records.count { it.state == "SUCCEEDED" }} completed")
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.ui_context_compaction_history_3a8b9983)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()).testTag("conversation.compaction.history"),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.ui_summaries_use_this_session_s_model_df6e6f50))
                records.asReversed().forEach { record ->
                    val label = when (record.state) {
                        "PREPARED" -> if (zh) "已准备" else "Prepared"
                        "DISPATCHED" -> if (zh) "正在压缩" else "Compressing"
                        "SUCCEEDED" -> if (zh) "已完成" else "Completed"
                        "UNKNOWN_OUTCOME" -> if (zh) "结果未知，不自动重试" else "Outcome unknown; no automatic retry"
                        "CANCELLED" -> if (zh) "已取消" else "Cancelled"
                        else -> if (zh) "未完成，原始上下文保留" else "Failed; original context retained"
                    }
                    Text("$label · ${record.createdAt.take(19)}", style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.ui_model_s_covers_s_original_messages_8990b847, (record.modelId), (record.sourceMessageIds.size)))
                    Text(stringResource(R.string.ui_conservative_input_estimate_s_s_units_baea5d49, (record.beforeUnits), (record.afterUnits), (record.inputTokens), (record.outputTokens)))
                    record.summaryJson?.let { Text(it, modifier = Modifier.testTag("conversation.compaction.summary.${record.id}")) }
                    var sourcesOpen by remember(record.id) { mutableStateOf(false) }
                    var sourceLimit by remember(record.id) { mutableStateOf(50) }
                    TextButton(onClick = { sourcesOpen = !sourcesOpen }) { Text(stringResource(R.string.ui_inspect_covered_originals_0fb5f0e7)) }
                    if (sourcesOpen) {
                        val byId = messages.associateBy { it.id }
                        record.sourceMessageIds.take(sourceLimit).forEach { id ->
                            TextButton(onClick = { open = false; onSource(id) },
                                modifier = Modifier.testTag("conversation.compaction.source.$id")) {
                                Text(byId[id]?.let { "${it.role}: ${it.text.take(160)}" } ?: id,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (sourceLimit < record.sourceMessageIds.size) TextButton(onClick = { sourceLimit += 50 }) {
                            Text(stringResource(R.string.ui_more_originals_8d54d6be))
                        }
                        Text("SHA-256: ${record.inputHash}", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.ui_close_6cf4a777)) } },
    )
}

/**
 * Whether a message renders as a compact tool event row.  Only a tool message does: an
 * assistant message always keeps its answer bubble even when it carries a summary
 * (R3 QA P3 — a retrieval-coverage notice used to REPLACE the answer text through the
 * row's `eventSummary.ifBlank { text }`, capped at two lines).
 */
fun isToolEventRow(role: String): Boolean = role.equals("tool", ignoreCase = true)

/**
 * The supplementary disclosure to show under a message, or null when it adds nothing:
 * blank, or already contained in the visible answer text (a terminal error message is
 * part of both and must not be printed twice).
 */
fun secondaryNoticeOf(message: ChatMessageUi): String? =
    message.eventSummary.takeIf { it.isNotBlank() && !message.text.contains(it) }

@Composable
private fun MessageBubble(
    item: ChatTimelineItem,
    citations: List<ChatCitationUi>,
    onCitation: (String) -> Unit,
    zh: Boolean,
    working: Boolean = false,
    shortViewport: Boolean,
) {
    val message = item.message
    val orderedMessages = item.orderedMessages
    val user = message.role.equals("user", ignoreCase = true)
    val assistant = message.role.equals("assistant", ignoreCase = true)
    val tool = isToolEventRow(message.role)
    val tools = if (tool) orderedMessages else item.toolEvents
    val presentation = if (assistant) remember(orderedMessages, message.citationIds, citations) {
        presentReply(orderedMessages.filter { it.role.equals("assistant", true) }.map { it.text },
            message.citationIds, citations)
    } else null
    var toolsOpen by rememberSaveable(message.id, working) { mutableStateOf(false) }
    val aqua = MaterialTheme.colorScheme.background == Color(0xFFF2F9FD)
    val userInk = if (aqua) Color(0xFF003B52) else MaterialTheme.colorScheme.onSurface
    // Only a tool message becomes a compact event row.  An assistant message keeps
    // its answer bubble even when it carries an event summary: R3 QA P3 showed a
    // retrieval-coverage notice REPLACING the answer text (the row renders
    // `eventSummary.ifBlank { text }`, capped at two lines), so a real reply looked
    // like a bare notice card.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        if (tool) {
            if (working) ToolEventRow(message = message, zh = zh, modifier = Modifier.fillMaxWidth())
            else ToolDetailsButton(message.id, tools.size, zh) { toolsOpen = true }
        } else {
            val bubbleModifier = Modifier
                .then(if (user) Modifier.fillMaxWidth(0.86f).wrapContentWidth(Alignment.End) else Modifier.fillMaxWidth())
                .testTag("conversation.message.${message.id}")
            // Draw the outgoing shape directly. A clipping layer can reject hits on tall replies.
            val decorated = if (user) bubbleModifier
                .background(if (aqua) Color(0xFF66CCFF) else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(22.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp) else bubbleModifier
            Column(decorated) {
                if (!user && !assistant) {
                    Text(message.role, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }
                if (message.reasoning.isNotBlank()) {
                    ReasoningDisclosure(
                        messageId = message.id,
                        text = message.reasoning,
                        streaming = message.reasoningStreaming,
                        zh = zh,
                    )
                }
                if (user && message.attachedImages > 0) Text(
                    stringResource(R.string.chat_images_attached, message.attachedImages),
                    style = MaterialTheme.typography.labelSmall,
                    color = userInk,
                    modifier = Modifier.padding(top = 4.dp).testTag("conversation.attachedImages.${message.id}"),
                )
                var replyIndex = 0
                orderedMessages.forEach { part ->
                    val displayedText = if (presentation != null && part.role.equals("assistant", true)) presentation.texts[replyIndex++] else part.text
                    if (isToolEventRow(part.role)) {
                        if (working) ToolEventRow(part, zh, Modifier.padding(top = 4.dp))
                        else TrpgInlineToolCard(part)
                    }
                    else if (part.text.isNotBlank()) SelectableMessageText(
                        role = part.role, text = displayedText, userInk = userInk,
                        markers = presentation?.markers.orEmpty(), onCitation = onCitation,
                    )
                }
                if (working && !message.streaming && orderedMessages.none { it.text.isNotBlank() || it.reasoning.isNotBlank() || isToolEventRow(it.role) }) {
                    Text(stringResource(R.string.chat_waiting_for_reply), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (!working && !user && orderedMessages.none { it.text.isNotBlank() || it.reasoning.isNotBlank() || isToolEventRow(it.role) }) {
                    Text(stringResource(R.string.ui_no_visible_output_yet_check_the_66aa196b),
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("conversation.emptyAnswer.${message.id}"))
                }
                // Supplementary disclosure, never a substitute for the answer:
                // shown only when it adds information the answer text does not
                // already carry (an error message is already part of the text).
                val notice = secondaryNoticeOf(message)
                if (notice != null) {
                    Text(
                        notice,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (user) userInk else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp).testTag("conversation.notice.${message.id}"),
                    )
                }
                if (message.streaming) Text(stringResource(R.string.ui_streaming_96edaa09),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
                // In a short landscape IME viewport the 48 dp copy row would hide the reply.
                // Keep text selection and tool details available. Copy returns with the keyboard down.
                if (!working && (tools.isNotEmpty() || (!shortViewport && !presentation?.copyText.isNullOrBlank()))) {
                    ReplyActions(tools.size, message.id, zh, presentation?.copyText.orEmpty()) { toolsOpen = true }
                }
            }
        }
    }
    if (toolsOpen && !working) ToolDetailsPage(tools, zh) { toolsOpen = false }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ReplyActions(toolCount: Int, id: String, zh: Boolean, text: String, onTools: () -> Unit) {
    if (toolCount == 0) {
        CopyReplyButton(id, zh, text)
    } else FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (text.isNotBlank()) CopyReplyButton(id, zh, text)
        ToolDetailsButton(id, toolCount, zh, onTools)
    }
}

@Composable
private fun CopyReplyButton(id: String, zh: Boolean, text: String) {
    var copied by remember(id, text) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val copy = { clipboard.setText(AnnotatedString(text)); copied = true }
    val tag = Modifier.testTag("conversation.copy.$id")
    if (copied) {
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(2_000); copied = false }
        TextButton(onClick = copy, modifier = tag) {
            Text(if (zh) "已复制" else "Copied")
        }
    } else {
        IconButton(onClick = copy, modifier = tag.size(48.dp)) {
            Icon(androidx.compose.ui.res.painterResource(R.drawable.chat_copy),
                stringResource(R.string.chat_copy), Modifier.size(19.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ToolDetailsButton(messageId: String, count: Int, zh: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag("conversation.tools.open.$messageId")) {
        Text(stringResource(R.string.ui_tool_records_s_42bfa81f, (count)))
    }
}

@Composable
private fun ToolDetailsPage(tools: List<ChatMessageUi>, zh: Boolean, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars),
            color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(16.dp).testTag("conversation.tools.detail")) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.ui_tool_records_a37123a8), style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.testTag("conversation.tools.close")) {
                        Text(stringResource(R.string.ui_back_to_reply_ed5e8395))
                    }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tools, key = { it.id }) { ToolEventRow(it, zh, Modifier.fillMaxWidth()) }
                }
            }
        }
    }
}

@Composable
private fun toolLabel(name: String?): String? = when (name) {
    "device_observe" -> stringResource(R.string.chat_observe_screen)
    "device_wait_for" -> stringResource(R.string.chat_wait_screen)
    "device_act" -> stringResource(R.string.chat_act_screen)
    else -> name?.takeIf(String::isNotBlank)
}

@Composable
private fun ToolEventRow(message: ChatMessageUi, zh: Boolean, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(message.id) { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.testTag("conversation.tool.${message.id}"),
    ) {
        Column {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.ui_tool_cc2baf94),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                message.eventSummary.ifBlank { toolLabel(message.toolName) ?: message.text.take(240) },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("conversation.tool.toggle.${message.id}")) { Text(if (expanded) { if (zh) "收起" else "Collapse" } else { if (zh) "查看并复制工具结果" else "View and copy tool result" }) }
        TrpgInlineToolCard(message, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        if (expanded) SelectionContainer { Text(message.text, modifier = Modifier.padding(12.dp)) }
        }
    }
}

@Composable
private fun ReasoningDisclosure(
    messageId: String,
    text: String,
    streaming: Boolean,
    zh: Boolean,
) {
    var expanded by rememberSaveable(messageId) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .testTag("conversation.reasoning.$messageId"),
    ) {
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("conversation.reasoning.toggle.$messageId"),
        ) {
            Text(
                when {
                    streaming && !expanded -> if (zh) "思考中…" else "Thinking…"
                    expanded -> if (zh) "收起思考" else "Hide reasoning"
                    else -> if (zh) "显示思考" else "Show reasoning"
                },
                maxLines = 1,
            )
        }
        if (expanded) {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("conversation.reasoning.body.$messageId"),
            )
        }
    }
}

@Composable
internal fun PendingImageStrip(
    images: List<ChatPendingImageUi>,
    removable: Boolean,
    onRemove: (String) -> Unit,
    inline: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = if (inline) 0.dp else 8.dp)
            .testTag("conversation.composer.pendingImages"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        images.forEachIndexed { index, image ->
            key(image.id) {
            val label = stringResource(R.string.chat_pending_image, index + 1)
            Box(Modifier.size(64.dp).testTag("conversation.composer.pendingImage.${image.id}")) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    val thumbnail = image.thumbnail
                    if (thumbnail != null) Image(
                        bitmap = remember(thumbnail) { thumbnail.asImageBitmap() },
                        contentDescription = label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    ) else Box(Modifier.fillMaxSize().semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                        Text(image.mediaType.substringAfter('/').uppercase(), style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (removable) IconButton(
                    onClick = { onRemove(image.id) },
                    modifier = Modifier.align(Alignment.TopEnd).size(48.dp)
                        .testTag("conversation.composer.removeImage.${image.id}"),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
                        Box(Modifier.size(24.dp).background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f), CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.chat_remove_pending_image, label),
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
            }
        }
        trailing?.invoke()
    }
}

@Composable
private fun CenterState(label: String, loading: Boolean, modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (loading) CircularProgressIndicator()
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun CitationDialog(citation: ChatCitationUi, onClose: () -> Unit, zh: Boolean) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(citation.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (citation.location.isNotBlank()) Text(citation.location, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
                CitationImagePreview(citation, zh)
                SelectionContainer { Text(citation.excerpt, modifier = Modifier.padding(top = 12.dp).testTag("conversation.citation.excerpt")) }
                Text(if (citation.verified) { if (zh) "证据已验证" else "Verified evidence" } else { if (zh) "证据状态不可用" else "Evidence status unavailable" }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
            }
        },
        confirmButton = { Button(onClick = onClose) { Text(stringResource(R.string.ui_close_6cf4a777)) } },
    )
}

private const val MAX_CITATION_IMAGE_BYTES = 16 * 1024 * 1024
private const val MAX_CITATION_IMAGE_SOURCE_DIMENSION = 32_768
private const val MAX_CITATION_IMAGE_SOURCE_AREA = 268_435_456L
private const val MAX_CITATION_IMAGE_DIMENSION = 2_048

/**
 * Displays only bounded evidence supplied by the host. Bounds are inspected
 * before allocating pixels, and malformed or oversized data stays text-only.
 */
@Composable
private fun CitationImagePreview(citation: ChatCitationUi, zh: Boolean) {
    val bytes = citation.imageBytes ?: return
    if (bytes.isEmpty()) {
        Text(
            stringResource(R.string.ui_the_citation_image_is_empty_metadata_5e639676),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 10.dp),
        )
        return
    }
    if (bytes.size > MAX_CITATION_IMAGE_BYTES) {
        Text(
            stringResource(R.string.ui_the_citation_image_is_too_large_d59c4e23),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 10.dp),
        )
        return
    }

    val bounds = remember(bytes) {
        runCatching {
            BitmapFactory.Options().also { options ->
                options.inJustDecodeBounds = true
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            }
        }.getOrNull()
    }
    val width = bounds?.outWidth ?: -1
    val height = bounds?.outHeight ?: -1
    val boundsAccepted = width > 0 && height > 0 &&
        width <= MAX_CITATION_IMAGE_SOURCE_DIMENSION &&
        height <= MAX_CITATION_IMAGE_SOURCE_DIMENSION &&
        width.toLong() * height.toLong() <= MAX_CITATION_IMAGE_SOURCE_AREA
    if (!boundsAccepted) {
        Text(
            stringResource(R.string.ui_the_citation_image_dimensions_are_invalid_52f6d487),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 10.dp),
        )
        return
    }

    val sample = remember(width, height) { citationImageSample(width, height) }
    val bitmap = remember(bytes, sample) {
        runCatching {
            BitmapFactory.Options().also { options ->
                options.inSampleSize = sample
                options.inPreferredConfig = Bitmap.Config.ARGB_8888
            }.let { options -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }
        }.getOrNull()?.takeIf {
            it.width in 1..MAX_CITATION_IMAGE_DIMENSION && it.height in 1..MAX_CITATION_IMAGE_DIMENSION
        }
    }
    if (bitmap == null) {
        Text(
            stringResource(R.string.ui_the_citation_image_could_not_be_e9fd2779),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 10.dp),
        )
    } else {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = if (zh) "引用图片：${citation.title}" else "Citation image: ${citation.title}",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .padding(top = 10.dp),
        )
    }
}

private fun citationImageSample(width: Int, height: Int): Int {
    var sample = 1
    while ((width + sample - 1) / sample > MAX_CITATION_IMAGE_DIMENSION ||
        (height + sample - 1) / sample > MAX_CITATION_IMAGE_DIMENSION
    ) {
        if (sample >= MAX_CITATION_IMAGE_DIMENSION) return MAX_CITATION_IMAGE_DIMENSION
        sample = (sample shl 1).coerceAtMost(MAX_CITATION_IMAGE_DIMENSION)
    }
    return sample
}

@Composable
fun RequestInspectorScreen(
    request: ChatRequestPreviewUi?,
    layers: List<ChatPromptLayerUi>,
    onClose: () -> Unit,
    zh: Boolean,
    modifier: Modifier = Modifier,
    showPageTitle: Boolean = true,
    availability: ChatRequestInspectorAvailability = request?.let { ChatRequestInspectorAvailability.READY }
        ?: ChatRequestInspectorAvailability.NOT_PREPARED,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (showPageTitle) {
                Text(stringResource(R.string.ui_request_inspector_4337f973), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            Button(onClick = onClose) { Text(stringResource(R.string.ui_close_6cf4a777)) }
        }
        // An explicit DISABLED state is authoritative even when a caller still
        // holds an older in-memory preview.  Keep this guard at the rendering
        // boundary so stale URL, headers, body, and prompt layers cannot leak.
        val effectiveAvailability = when {
            availability == ChatRequestInspectorAvailability.DISABLED -> ChatRequestInspectorAvailability.DISABLED
            request != null -> ChatRequestInspectorAvailability.READY
            availability == ChatRequestInspectorAvailability.READY -> ChatRequestInspectorAvailability.CONTEXT_LOST
            else -> availability
        }
        val effectiveRequest = request.takeIf { effectiveAvailability == ChatRequestInspectorAvailability.READY }
        if (effectiveRequest == null) {
            val message = when (effectiveAvailability) {
                ChatRequestInspectorAvailability.DISABLED -> if (zh) "请求检查器已关闭，请到设置开启。" else "Request inspection is disabled. Enable it in Settings."
                ChatRequestInspectorAvailability.NOT_PREPARED -> if (zh) "请求尚未准备。发送消息并完成请求准备后，这里会显示脱敏请求。" else "The request is not prepared yet. A redacted request will appear after a message is prepared."
                ChatRequestInspectorAvailability.CONTEXT_LOST -> if (zh) "此前的请求预览未保留。请求内容仅保存在本次进程内；确认运行状态后主动发送新消息，才能查看新的脱敏请求。不会为检查器自动重发旧请求。" else "The earlier request preview is no longer available. Request contents are kept only in this process. Check the run status before explicitly sending a new message to inspect a new redacted request. Old requests are not resent for inspection."
                ChatRequestInspectorAvailability.READY -> error("READY without a request is normalized above")
            }
            Text(message, modifier = Modifier.padding(top = 16.dp).testTag("chat.requestInspector.state"))
        } else {
            Text("${effectiveRequest.method} ${effectiveRequest.url}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
            if (effectiveRequest.redacted) {
                Text(
                    stringResource(R.string.ui_sensitive_headers_and_keys_are_redacted_09373fcc),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (effectiveRequest.headers.isNotBlank()) Text(effectiveRequest.headers, modifier = Modifier.padding(top = 10.dp))
            if (effectiveRequest.body.isNotBlank()) Text(effectiveRequest.body, modifier = Modifier.padding(top = 10.dp))
            if (layers.isNotEmpty()) {
                Text(stringResource(R.string.ui_prompt_layers_17c857e1), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 14.dp))
                layers.forEach { layer ->
                    Text(layer.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    Text(layer.text, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
