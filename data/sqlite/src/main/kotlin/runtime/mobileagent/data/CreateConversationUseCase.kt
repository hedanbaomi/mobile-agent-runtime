// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.data

import runtime.mobileagent.domain.AgentSnapshot
import runtime.mobileagent.domain.Conversation

/** All callbacks publish only into [db]; selection and external I/O happen after this unit. */
class CreateConversationUseCase(
    private val db: SqlConnection,
    private val conversations: ConversationRepository,
    private val disambiguateDefaultTitle: Boolean = false,
) {
    fun create(
        title: String,
        snapshot: () -> AgentSnapshot,
        capturePins: (AgentSnapshot) -> Unit = {},
        bindWorkspace: (Conversation) -> Unit = {},
    ): Conversation = db.transaction {
        val frozen = snapshot()
        capturePins(frozen)
        val name = if (disambiguateDefaultTitle) availableTitle(frozen.agentId, title.trim()) else title
        val conversation = conversations.create(frozen.id, name)
        CharacterCardConversation.initialize(db, frozen, conversation)
        bindWorkspace(conversation)
        conversation
    }

    /** Only for host-generated names, inside the creation transaction. Never read the transcript. */
    private fun availableTitle(agentId: String, base: String): String {
        val prefix = "$base ("
        val titles = db.query(
            "SELECT DISTINCT c.title FROM conversations c JOIN agent_snapshots s ON s.id=c.snapshot_id " +
                "WHERE s.agent_id=? AND (c.title=? OR substr(c.title,1,length(?))=?)",
            listOf(agentId, base, prefix, prefix),
        ).mapTo(hashSetOf()) { it.string("title") }
        if (base !in titles) return base
        var number = 2
        while ("$base ($number)" in titles) number++
        return "$base ($number)"
    }
}
