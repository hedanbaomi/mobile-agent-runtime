// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import runtime.mobileagent.data.ChatDraftOwner
import runtime.mobileagent.data.ConversationCursor
import runtime.mobileagent.domain.ContextCompactionRecord
import runtime.mobileagent.domain.Message
import runtime.mobileagent.domain.MessageRole
import runtime.mobileagent.feature.chat.*
import runtime.mobileagent.knowledge.Citation

internal data class ChatReadResult(
    val state: ChatUiState,
    val citations: Map<String, Pair<Citation, String>>,
    val activeCursor: ConversationCursor?,
    val archivedCursor: ConversationCursor?,
    val messageCursor: String?,
)

internal class ChatHistoryCopy(
    val unconfirmedUserMessageSummary: String,
    val configurationSnapshotLabel: (String) -> String,
    val labels: SessionLabels,
)

/** Called on the storage dispatcher. It neither selects a page nor changes mutable UI state. */
internal suspend fun readChatHistory(
    container: AppContainer,
    previous: ChatUiState,
    savedSessionId: String?,
    savedAgentId: String?,
    seedCitations: Map<String, Pair<Citation, String>>,
    copy: ChatHistoryCopy,
    messageUi: (Message) -> ChatMessageUi,
    restoreCitations: (String, MutableMap<String, Pair<Citation, String>>) -> Unit,
    citationUi: (Map<String, Pair<Citation, String>>) -> List<ChatCitationUi>,
    compactionUi: (ContextCompactionRecord) -> ChatCompactionUi,
    workspaceUi: (String?, String?, String?) -> ChatWorkspaceAccessUi,
): ChatReadResult {
    val repository = container.conversations
    val active = repository.page()
    val archived = repository.page(archived = true)
    val selectedConversation = sequenceOf(previous.selectedSessionId, savedSessionId,
        container.uiPreferences.getString("selected-conversation", null))
        .filterNotNull().distinct().firstNotNullOfOrNull(repository::get)
    val selected = selectedConversation?.id
    val conversations = (active.conversations + archived.conversations + listOfNotNull(selectedConversation)).distinctBy { it.id }
    val agents = container.agents.listOverviews()
    val snapshotAgents = container.agents.snapshotAgentIds(conversations.map { it.snapshotId })
    val names = agents.associateBy { it.id }
    // A selected thread keeps its frozen owner. A stale preference cannot select a deleted agent for a new draft.
    val agentId = selectedConversation?.let { snapshotAgents[it.snapshotId] }
        ?: sequenceOf(previous.selectedAgentId, savedAgentId, container.uiPreferences.getString("selected-agent", null))
            .filterNotNull().firstOrNull(names::containsKey)
        ?: agents.firstOrNull()?.id
    val page = selected?.let { repository.messagePage(it) }
    val source = linkedMapOf<String, Pair<Citation, String>>()
    if (previous.selectedSessionId == selected) source.putAll(seedCitations)
    page?.messages.orEmpty().forEach { restoreCitations(it.metadataJson, source) }
    val fresh = page?.messages.orEmpty().mapIndexed { index, message ->
        val ui = messageUi(message)
        if (index == page!!.messages.lastIndex && message.role == MessageRole.USER)
            ui.copy(eventSummary = copy.unconfirmedUserMessageSummary) else ui
    }
    val freshIds = fresh.map { it.id }.toSet()
    val messages = if (previous.selectedSessionId == selected) previous.messages.filterNot { it.id in freshIds } + fresh else fresh
    val moreMessages = if (previous.selectedSessionId == selected && previous.messages.size > fresh.size)
        previous.hasMoreMessages else page?.nextBeforeMessageId != null
    val labels = container.workspaceLabelsForPage(conversations.map { it.id }, copy.labels)
    fun session(conversation: runtime.mobileagent.domain.Conversation): ChatSessionUi {
        val owner = snapshotAgents[conversation.snapshotId]
        return ChatSessionUi(conversation.id, conversation.title, timeLabel = sessionTimeLabel(conversation.updatedAt),
            agentName = owner?.let { names[it]?.name } ?: copy.configurationSnapshotLabel(conversation.snapshotId.take(8)),
            agentId = owner, workspaceLabel = labels.text.getValue(conversation.id),
            workspaceUnbound = conversation.id in labels.unbound)
    }
    val draftOwner = chatDraftOwner(selected, agentId)
    val liveAgentId = agentId?.takeIf(names::containsKey)
    return ChatReadResult(previous.copy(
        sessions = conversations.filterNot { it.archived }.map(::session),
        archivedSessions = conversations.filter { it.archived }.map(::session),
        selectedSessionArchived = selectedConversation?.archived == true,
        selectedSessionId = selected,
        selectedAgentId = agentId,
        agents = agents.map { ChatAgentOptionUi(it.id, it.name) },
        input = container.chatDraftPersistence.load(draftOwner),
        messages = messages,
        citations = citationUi(source),
        compactions = selected?.let { container.contextCompactions.list(it).map(compactionUi) }.orEmpty(),
        workspaceAccess = workspaceUi(selected, liveAgentId, liveAgentId?.let { names[it]?.name }),
        loading = false,
        error = null,
        hasMoreSessions = active.nextCursor != null,
        hasMoreArchivedSessions = archived.nextCursor != null,
        hasMoreMessages = moreMessages,
    ), source, active.nextCursor, archived.nextCursor,
        messages.firstOrNull()?.id?.takeIf { moreMessages })
}

internal fun chatDraftOwner(sessionId: String?, agentId: String?) = when {
    sessionId != null -> ChatDraftOwner("conversation", sessionId)
    agentId != null -> ChatDraftOwner("agent", agentId)
    else -> ChatDraftOwner("unassigned", "composer")
}
