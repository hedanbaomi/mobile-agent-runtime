// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ConversationFindTest {
    private fun messages(vararg rows: ChatMessageUi) = groupConversationMessages(rows.toList())
    private fun List<ChatTimelineItem>.find(query: String) = mapNotNull { it.findBody(query, emptyList()) }

    @Test fun onlyVisibleBodiesMatchAndToolLoopsCountOnce() {
        val timeline = messages(
            ChatMessageUi("s", "system", "private"),
            ChatMessageUi("t", "tool", "private"),
            ChatMessageUi("u", "user", "Exact **MARK**"),
            ChatMessageUi("a", "assistant", "Hello **Mark**", reasoning = "private", eventSummary = "private"),
            ChatMessageUi("b", "tool", "private"),
            ChatMessageUi("c", "assistant", "mark again"),
        )
        assertEquals(listOf("u", "a"), timeline.find("mark").map { it.id })
        assertEquals("a", timeline.find("hello mark").single().id)
        assertEquals("u", timeline.find("**").single().id)
        for (query in listOf("", "  ", "private", "Markmark")) assertTrue(timeline.find(query).isEmpty())
    }

    @Test fun boundCitationIdsAndSourceTailsAreNotSearchable() {
        val row = messages(ChatMessageUi("a", "assistant", "Answer [citation:sourceXYZ]\n\n## Sources\n- [sourceXYZ]",
            citationIds = listOf("sourceXYZ"))).single()
        val citations = listOf(ChatCitationUi("sourceXYZ", "private", "source", "private"))
        assertNotNull(row.findBody("[1]", citations))
        for (q in listOf("sourceXYZ", "Sources", "private")) assertNull(row.findBody(q, citations))
    }

    @Test fun renderedCodeAndTableContentAreSearchableWithoutFenceOrTableSyntax() {
        val timeline = messages(ChatMessageUi("a", "assistant",
            "~~~kotlin\n**literal**\n~~~\n| 城市 | Place |\n| --- | --- |\n| **北京** | Beijing |"))
        for (q in listOf("**literal**", "北京", "beijing")) assertEquals("a", timeline.find(q).single().id)
        for (q in listOf("kotlin", "---", "**北京**")) assertTrue(timeline.find(q).isEmpty())
    }

    @Test fun loadingEarlierToolLoopKeepsTheSelectedContinuationInsteadOfJumpingToNewest() {
        val page = listOf(
            ChatMessageUi("b", "assistant", "needle from a continuation"),
            ChatMessageUi("u", "user", "next turn"),
            ChatMessageUi("c", "assistant", "newer needle"),
        )
        val selected = groupConversationMessages(page).find("needle").first()
        val earlier = listOf(ChatMessageUi("a", "assistant", "opening"),
            ChatMessageUi("t", "tool", "hidden result"))
        val expanded = groupConversationMessages(earlier + page).find("needle")
        assertEquals(listOf("a", "c"), expanded.map { it.id })
        assertEquals("a", expanded[expanded.selectedIndex(selected.id)].id)
        assertEquals("c", expanded[expanded.selectedIndex(null)].id)
    }

    @Test fun selectionSurvivesPrependingAndStreamingWithAStableUnicodeExcerpt() {
        val rows = List(2000) { ChatMessageUi("m$it", "user", "🌱".repeat(35) + "答案" + "😀".repeat(40)) }
        val initial = groupConversationMessages(rows).find("答案")
        assertEquals(1999, initial.selectedIndex(null))
        val selected = initial[54]
        assertEquals("🌱".repeat(16) + "答案" + "😀".repeat(28), selected.excerpt)
        assertEquals("答案", selected.excerpt.substring(selected.start, selected.start + selected.length))
        val later = listOf(ChatMessageUi("older", "user", "答案")) + rows +
            ChatMessageUi("new", "assistant", "答案", streaming = true)
        assertEquals(55, groupConversationMessages(later).find("答案").selectedIndex(selected.id))
        assertEquals(-1, emptyList<ConversationHit>().selectedIndex(selected.id))
    }
}
