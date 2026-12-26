// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

/** One hit per displayed bubble, even when a tool loop contains several assistant fragments. */
internal data class ConversationHit(
    val id: String,
    val sourceIds: Set<String>,
    val excerpt: String,
    val start: Int,
    val length: Int,
)

internal fun ChatTimelineItem.findBody(query: String, citations: List<ChatCitationUi>): ConversationHit? {
    if (query.isBlank()) return null
    fun match(text: String): ConversationHit? {
        val offset = text.indexOf(query, ignoreCase = true)
        if (offset < 0) return null
        val from = text.offsetByCodePoints(offset, -minOf(16, text.codePointCount(0, offset)))
        val end = offset + query.length
        val to = text.offsetByCodePoints(end, minOf(28, text.codePointCount(end, text.length)))
        return ConversationHit(message.id, sourceIds, text.substring(from, to), offset - from, query.length)
    }
    if (message.role.equals("user", true)) return match(message.text)
    if (!message.role.equals("assistant", true)) return null
    val fragments = orderedMessages.filter { it.role.equals("assistant", true) }.map { it.text }
    val reply = presentReply(fragments, message.citationIds, citations)
    fun inline(value: String) = match(markdownInline(value, reply.markers).text)
    for (text in reply.texts) {
        if (isPlainParagraph(text, reply.markers.isNotEmpty())) {
            match(text)?.let { return it }
            continue
        }
        for (block in markdownBlocks(text)) {
            when (block.kind) {
                "code" -> match(block.text)?.let { return it }
                "table" -> for (row in block.text.lineSequence()) {
                    for (cell in row.trim().removePrefix("|").removeSuffix("|").split('|')) {
                        inline(cell.trim())?.let { return it }
                    }
                }
                else -> inline(block.text)?.let { return it }
            }
        }
    }
    return null
}

// Prepending a page can join a leading assistant continuation to an earlier tool loop.
internal fun List<ConversationHit>.selectedIndex(id: String?): Int {
    if (id == null) return lastIndex
    val current = indexOfFirst { id in it.sourceIds }
    return if (current < 0) lastIndex else current
}
