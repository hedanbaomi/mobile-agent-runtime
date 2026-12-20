// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

internal data class DrawerResults(
    val agents: List<ChatAgentOptionUi>,
    val sessions: Map<String?, List<ChatSessionUi>>,
    val orphans: List<ChatSessionUi>,
    val workspaces: List<ChatWorkspaceUi>,
)

/** Only the safe, already-loaded summaries participate. Preserve order within each agent. */
internal fun drawerResults(
    sessions: List<ChatSessionUi>,
    agents: List<ChatAgentOptionUi>,
    workspaces: List<ChatWorkspaceUi>,
    query: String,
): DrawerResults {
    val needle = query.trim()
    fun String.matchesSearch() = contains(needle, ignoreCase = true)
    val agentIds = agents.mapTo(hashSetOf()) { it.id }
    val matchingAgents = agents.filter { it.label.matchesSearch() }.mapTo(hashSetOf()) { it.id }
    val visible = if (needle.isEmpty()) sessions else sessions.filter {
        it.agentId in matchingAgents || it.title.matchesSearch() || it.preview.matchesSearch() ||
            it.agentName.matchesSearch() || it.workspaceLabel.matchesSearch()
    }
    val grouped = visible.groupBy { it.agentId }
    val found = agents.filter { it.id in matchingAgents || it.id in grouped }
    val recent = found.associateBy { it.id }
    return DrawerResults(
        agents = grouped.keys.mapNotNull { recent[it] } + found.filterNot { it.id in grouped },
        sessions = grouped,
        orphans = visible.filterNot { it.agentId in agentIds },
        workspaces = workspaces.filter {
            it.label.matchesSearch() || it.statusLabel.matchesSearch() || it.authorityLabel.matchesSearch()
        },
    )
}

private val datedDefaultTitle = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}(?: \([0-9]+\))?""")

/** Keep the disambiguating number visible instead of repeating the current group heading. */
internal fun ChatSessionUi.groupedTitle(): String {
    val prefix = "$agentName · "
    if (agentName.isBlank() || !title.startsWith(prefix)) return title
    val short = title.removePrefix(prefix)
    return if (datedDefaultTitle.matches(short)) short else title
}
