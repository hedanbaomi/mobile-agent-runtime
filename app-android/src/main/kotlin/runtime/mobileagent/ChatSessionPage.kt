// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import runtime.mobileagent.data.ConversationCursor
import runtime.mobileagent.feature.chat.ChatSessionUi
import runtime.mobileagent.feature.chat.ChatUiState

/** A bounded batch of drawer labels, read on the storage dispatcher. */
internal suspend fun AppContainer.readChatSessionPage(
    archived: Boolean,
    cursor: ConversationCursor,
    names: Map<String, String>,
    copy: SessionLabels,
    configurationSnapshotLabel: (String) -> String,
    titleQuery: String? = null,
): Pair<List<ChatSessionUi>, ConversationCursor?> {
    val page = if (titleQuery == null) conversations.page(archived, cursor) else {
        require(!archived)
        conversations.searchActiveTitles(titleQuery, cursor)
    }
    val owners = agents.snapshotAgentIds(page.conversations.map { it.snapshotId })
    val labels = workspaceLabelsForPage(page.conversations.map { it.id }, copy)
    return projectChatSessionRows(page.conversations, owners, names, labels, configurationSnapshotLabel) to page.nextCursor
}

internal fun projectChatSessionRows(
    conversations: List<runtime.mobileagent.domain.Conversation>,
    owners: Map<String, String>,
    names: Map<String, String>,
    labels: PageWorkspaceLabels,
    configurationSnapshotLabel: (String) -> String,
): List<ChatSessionUi> = conversations.map { conversation ->
    val owner = owners[conversation.snapshotId]
    ChatSessionUi(
        id = conversation.id,
        title = conversation.title,
        timeLabel = sessionTimeLabel(conversation.updatedAt),
        agentId = owner,
        agentName = owner?.let(names::get) ?: configurationSnapshotLabel(conversation.snapshotId.take(8)),
        workspaceLabel = labels.text.getValue(conversation.id),
        workspaceUnbound = conversation.id in labels.unbound,
    )
}

/** A streaming run owns the transcript. Reflect changes to other rows without reloading that run. */
internal fun ChatUiState.moveSessionDuringRun(
    id: String, archive: Boolean, older: List<ChatSessionUi>,
): ChatUiState {
    val from = if (archive) sessions else archivedSessions
    val row = from.firstOrNull { it.id == id } ?: older.firstOrNull { it.id == id } ?: return this
    fun changed(rows: List<ChatSessionUi>, insert: Boolean) = if (insert) (rows + row).distinctBy { it.id }
        else rows.filterNot { it.id == id }
    return copy(sessions = changed(sessions, !archive), archivedSessions = changed(archivedSessions, archive))
}
