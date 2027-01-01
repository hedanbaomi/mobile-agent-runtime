// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ConversationEfficiencyTest {
    @Test fun streamingRebuildsOnlyTheOpenTurnAcrossOneHundredFrames() {
        val history = buildList {
            repeat(100) { i ->
                add(ChatMessageUi("u$i", "user", "question"))
                add(ChatMessageUi("a$i", "assistant", "first"))
                add(ChatMessageUi("t$i", "tool", "result"))
                add(ChatMessageUi("b$i", "assistant", "second"))
            }
            add(ChatMessageUi("current", "user", "new question"))
        }
        val projection = ConversationTimeline()
        var previous = projection.project(history)
        var rebuilt = 0
        var full = 0
        repeat(100) { frame ->
            val messages = history + ChatMessageUi("live", "assistant", "x".repeat(frame + 1), streaming = true)
            val expected = groupConversationMessages(messages)
            val actual = projection.project(messages)
            assertEquals(expected, actual)
            full += expected.size
            rebuilt += actual.indices.count { actual[it] !== previous.getOrNull(it) }
            previous = actual
        }
        assertEquals(20_200, full)
        assertEquals(100, rebuilt)
    }

    @Test fun projectionMatchesFullGroupingAfterPaginationEditsToolContinuationsAndReset() {
        val projection = ConversationTimeline()
        fun check(messages: List<ChatMessageUi>) {
            assertEquals(groupConversationMessages(messages), projection.project(messages))
        }
        val page = listOf(ChatMessageUi("t", "tool", "result"), ChatMessageUi("a", "ASSISTANT", "reply"))
        val history = listOf(ChatMessageUi("open", "assistant", "start")) + page
        val user = ChatMessageUi("u", "user", "prompt")
        val next = history + user + ChatMessageUi("b", "assistant", "answer", streaming = true)
        check(page)
        check(history)
        check(history + user)
        check(next)
        check(next + ChatMessageUi("t2", "TOOL", "data") + ChatMessageUi("c", "assistant", "continued"))
        check(next.map { if (it.id == "a") it.copy(reasoning = "updated", citationIds = listOf("new")) else it })
        check(next.map { if (it.id == "u") it.copy(role = "tool") else it })
        check(emptyList())
        check(listOf(user.copy(text = "different conversation")))
    }

    @Test fun longIndentedFenceStillRequiresAMatchingClosingRun() {
        val fence = "~".repeat(4096)
        val text = "   ${fence}kotlin\n~~~\ncontent\n$fence\n# End"
        assertEquals(listOf(MarkdownBlock("code", "~~~\ncontent"), MarkdownBlock("heading", "End", 1)),
            markdownBlocks(text))
    }

    @Test fun unboundRepliesPreserveTokensCodeListsAndBlankFragmentsExactly() {
        val raw = listOf("Unbound 【x】", "", "~~~\n[citation:x]\n~~~\n## Sources\n- [x]")
        val expected = ReplyPresentation(raw, emptyMap(), listOf(raw.first(), raw.last()).joinToString("\n\n"))
        val citation = ChatCitationUi("x", "Title", "test", "Excerpt")
        assertEquals(expected, presentReply(raw, emptyList(), listOf(citation)))
        assertEquals(expected, presentReply(raw, listOf("x"), emptyList()))
        assertEquals("", presentReply(listOf("  "), emptyList(), emptyList()).copyText)
    }

    @Test fun ordinaryParagraphsAvoidMarkupWorkWithoutSkippingRecognizedFormatting() {
        for (body in listOf("Hello from the lake", "白堤往西走。", "A/B: v1_pre", "1. ordinary numbered text")) {
            assertTrue(isPlainParagraph(body, false))
            assertEquals(listOf(MarkdownBlock("text", body)), markdownBlocks(body))
            assertEquals(body, markdownInline(body).text)
        }
        for (body in listOf("# Hello", "  - One", "+ More", "  > Quote", "~~~", "line\nline",
            "text **bold**", "__emphasis__", "\u0060code\u0060", "[citation:example]")) {
            assertFalse(isPlainParagraph(body, true), body)
        }
    }

    @Test fun onlyTheRepeatedGroupPrefixOfAnAutomaticDatedTitleIsOmitted() {
        val chat = ChatSessionUi("a", "Trip · 2026-12-20 (12)", agentName = "Trip")
        assertEquals("2026-12-20 (12)", chat.groupedTitle())
        assertEquals("2026-12-20", chat.copy(title = "Trip · 2026-12-20").groupedTitle())
        assertEquals(chat.title, chat.copy(agentName = "Book").groupedTitle())
        for (value in listOf("Trip · 2026-12-20 notes", "Trip · ", "Trip · 2026-12-20 (review)", "Vacation")) {
            assertEquals(value, chat.copy(title = value).groupedTitle())
        }
    }

    @Test fun drawerSearchPreservesRecencyAndFindsTheWholeNamedGroupOrAnOrphan() {
        val agents = listOf(ChatAgentOptionUi("a", "Research"), ChatAgentOptionUi("b", "Travel"))
        val workspace = ChatWorkspaceUi("w", "Notes", "Online")
        val sessions = listOf(
            ChatSessionUi("b1", "新行程", agentId = "b", workspaceLabel = "Notes"),
            ChatSessionUi("old", "已移除智能体", agentId = "removed"),
            ChatSessionUi("a1", "Paper", preview = "Summary", agentId = "a"),
            ChatSessionUi("none", "独立会话"),
            ChatSessionUi("b2", "昨天", agentId = "b"),
        )
        fun results(query: String) = drawerResults(sessions, agents, listOf(workspace), query)
        assertEquals(listOf("b", "a"), results("").agents.map { it.id })
        assertEquals(listOf("old", "none"), results("  ").orphans.map { it.id })
        assertEquals(listOf("b1", "b2"), results(" tRAVel ").sessions["b"]?.map { it.id })
        assertEquals(listOf("b1"), results("notes").sessions["b"]?.map { it.id })
        assertEquals(listOf(workspace), results("ONLine").workspaces)
        assertEquals(listOf(agents.first()), results("summary").agents)
        assertTrue(results("unknown").agents.isEmpty())
        assertEquals("none", results("独立").orphans.single().id)
    }

    @Test fun aLongToolTurnKeepsEveryPartInOrderWithoutMergingTheNextTurn() {
        val messages = buildList {
            add(ChatMessageUi("orphan", "tool", "old"))
            add(ChatMessageUi("u", "user", "Question"))
            repeat(200) { index ->
                add(ChatMessageUi("a$index", "assistant", "answer $index", citationIds = listOf("ref", "other$index"),
                    reasoning = "step $index", eventSummary = if (index < 2) "working" else "",
                    streaming = index == 199, timeLabel = "time$index"))
                add(ChatMessageUi("t$index", "tool", "result $index"))
            }
            add(ChatMessageUi("u2", "user", "Another question"))
            add(ChatMessageUi("a-new", "assistant", ""))
        }
        val items = groupConversationMessages(messages)
        assertEquals(listOf("orphan", "u", "a0", "u2", "a-new"), items.map { it.message.id })
        val turn = items[2]
        assertEquals(messages.subList(2, 402), turn.orderedMessages)
        assertEquals(400, turn.sourceIds.size)
        assertEquals(200, turn.toolEvents.size)
        assertEquals(201, turn.message.citationIds.size)
        assertEquals("working", turn.message.eventSummary)
        assertEquals("time199", turn.message.timeLabel)
        assertTrue(turn.message.streaming)
        assertEquals((0..199).joinToString("\n\n") { "answer $it" }, turn.message.text)
        assertEquals((0..199).joinToString("\n\n") { "step $it" }, turn.message.reasoning)
    }

    @Test fun indentedHeadingsRespectTheThreeSpaceLimit() {
        for (spaces in 0..3) {
            val source = " ".repeat(spaces) + "## 行程"
            assertEquals(listOf(MarkdownBlock("heading", "行程", 2)), markdownBlocks(source))
        }
        val indented = "    ## literal"
        assertEquals(listOf(MarkdownBlock("text", indented)), markdownBlocks(indented))
    }

    @Test fun headingSpacingDoesNotDoubleCountSeparatorLinesOrChangePlainParagraphs() {
        val source = "第一段\n\n第二段\n\n## 行程\n\n- 上午\n- 下午"
        val blocks = markdownBlocks(source)
        assertEquals(listOf(MarkdownBlock("text", "第一段\n\n第二段"),
            MarkdownBlock("heading", "行程", 2), MarkdownBlock("text", "• 上午\n• 下午")), blocks)
        assertEquals(source, presentReply(listOf(source), emptyList(), emptyList()).copyText)
    }

    @Test fun mixedFencesAndUnclosedBlocksDoNotSwallowSurroundingMarkdown() {
        val block = "````kotlin\n```\ntext\n`````  \n# Title\n- One\n~~~\nline\n~~"
        val parsed = markdownBlocks(block)
        assertEquals(listOf("code", "heading", "text", "code"), parsed.map { it.kind })
        assertEquals("```\ntext", parsed.first().text)
        assertEquals("• One", parsed[2].text)
        assertEquals("line\n~~", parsed.last().text)
    }

    @Test fun deletedAgentHistoricalSessionPreservesSnapshotLabelAndMarksAgentUnavailable() {
        val liveAgent = ChatAgentOptionUi("live", "Travel")
        val activeDeleted = ChatSessionUi("s-active", "Old trip", agentName = "Configuration snapshot 12345678", agentId = "deleted")
        val archivedDeleted = ChatSessionUi("s-archived", "Archived trip", agentName = "Configuration snapshot abcdef01", agentId = "deleted")
        val archivedLive = ChatSessionUi("s-live-arch", "Archived live", agentName = "Travel", agentId = "live")

        val activeDeletedState = ChatUiState(
            agents = listOf(liveAgent),
            sessions = listOf(activeDeleted),
            selectedSessionId = "s-active",
            selectedAgentId = "deleted",
        )
        assertEquals(activeDeleted, activeDeletedState.selectedSession())
        assertNull(activeDeletedState.liveSelectedAgent())
        assertEquals("Configuration snapshot 12345678", activeDeletedState.selectedAgentLabel())
        assertFalse(activeDeletedState.canStartNewFromDrawer())
        assertFalse(activeDeletedState.canCreateInCurrentContext())
        assertFalse(activeDeletedState.canRecoverContextToNewSession())

        val archivedDeletedState = ChatUiState(
            agents = listOf(liveAgent),
            archivedSessions = listOf(archivedDeleted),
            selectedSessionId = "s-archived",
            selectedSessionArchived = true,
            selectedAgentId = "deleted",
        )
        assertEquals(archivedDeleted, archivedDeletedState.selectedSession())
        assertNull(archivedDeletedState.liveSelectedAgent())
        assertEquals("Configuration snapshot abcdef01", archivedDeletedState.selectedAgentLabel())
        assertFalse(archivedDeletedState.canStartNewFromDrawer())
        assertFalse(archivedDeletedState.canCreateInCurrentContext())
        assertFalse(archivedDeletedState.canRecoverContextToNewSession())

        val archivedLiveState = ChatUiState(
            agents = listOf(liveAgent),
            archivedSessions = listOf(archivedLive),
            selectedSessionId = "s-live-arch",
            selectedSessionArchived = true,
            selectedAgentId = "live",
        )
        assertEquals(archivedLive, archivedLiveState.selectedSession())
        assertEquals(liveAgent, archivedLiveState.liveSelectedAgent())
        assertEquals("Travel", archivedLiveState.selectedAgentLabel())
        assertTrue(archivedLiveState.canStartNewFromDrawer())
        assertTrue(archivedLiveState.canCreateInCurrentContext())
        assertTrue(archivedLiveState.canRecoverContextToNewSession())

        val emptyState = ChatUiState(agents = listOf(liveAgent))
        assertNull(emptyState.selectedSession())
        assertNull(emptyState.liveSelectedAgent())
        assertNull(emptyState.selectedAgentLabel())
        assertTrue(emptyState.canStartNewFromDrawer())
        assertFalse(emptyState.canCreateInCurrentContext())
        assertTrue(emptyState.canRecoverContextToNewSession())

        val syntheticOverflowFixture = ChatUiState(selectedSessionId = "overflow")
        assertFalse(syntheticOverflowFixture.canStartNewFromDrawer())
        assertFalse(syntheticOverflowFixture.canCreateInCurrentContext())
        assertTrue(syntheticOverflowFixture.canRecoverContextToNewSession())
    }
}
