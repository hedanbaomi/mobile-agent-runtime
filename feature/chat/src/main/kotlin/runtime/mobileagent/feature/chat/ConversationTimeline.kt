// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

/** Only the trailing assistant/tool run can grow without starting a new turn. */
internal class ConversationTimeline {
    private var history = emptyList<ChatMessageUi>()
    private var rows = emptyList<ChatTimelineItem>()

    fun project(messages: List<ChatMessageUi>): List<ChatTimelineItem> {
        var split = messages.size
        while (split > 0) {
            val role = messages[split - 1].role
            if (!role.equals("assistant", true) && !isToolEventRow(role)) break
            split--
        }
        // A first reply has no completed turn to reuse. Avoid two sublists and a concatenation.
        if (split <= 1) {
            history = emptyList()
            rows = emptyList()
            return groupConversationMessages(messages)
        }
        val prefix = messages.subList(0, split)
        // Compare complete records, not IDs: pagination, edits and status changes can alter old rows.
        if (prefix != history) {
            val grouped = groupConversationMessages(prefix)
            history = prefix.toList()
            rows = grouped
        }
        if (split == messages.size) return rows
        val tail = groupConversationMessages(messages.subList(split, messages.size))
        return rows + tail
    }
}
