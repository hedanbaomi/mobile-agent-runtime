// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import runtime.mobileagent.data.ConversationCursor
import runtime.mobileagent.feature.chat.ChatSessionUi
import java.time.LocalDate

class ChatTitleEditorTest {
    @Test fun pathAndControlHintsAreEnforcedWithoutRejectingOrdinarySlashes() {
        val blank = ChatTitleDraft("a", "original", "")
        for (input in listOf("//server/share/notes", "/sdcard/notes", "照片/storage/emulated/0/DCIM", "资料：/tmp/example",
                """报告 C:\Users\user\Notes""", """共享 \\server\notes""", "file://local/example",
                "第一行\n第二行", "a".repeat(97))) {
            assertFalse(blank.copy(text = input).canSave)
        }
        for (input in listOf("A/B 测试", "出发 / 返回", "12/20 日程", "a".repeat(96))) {
            assertTrue(blank.copy(text = input).canSave)
        }
        assertFalse(blank.copy(text = "   original ").canSave)
    }

    @Test fun overlengthTitleSeparatesLengthFromPrivacyAndCanBeShortenedWithoutDeadlock() = runBlocking {
        val overlong = "a".repeat(105)
        val draft = ChatTitleDraft("s1", overlong, overlong)
        assertTrue(draft.safe)
        assertTrue(draft.tooLong)
        assertFalse(draft.canSave)

        val sensitiveAndLong = ChatTitleDraft("s1", "orig", "/sdcard/" + "a".repeat(100))
        assertFalse(sensitiveAndLong.safe)
        assertTrue(sensitiveAndLong.tooLong)
        assertFalse(sensitiveAndLong.canSave)

        val saved = mutableListOf<Triple<String, String, String>>()
        val renamed = mutableListOf<Pair<String, String>>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val editor = ChatTitleEditor(
                scope = scope,
                dispatcher = Dispatchers.Unconfined,
                save = { id, expected, next -> saved += Triple(id, expected, next); true },
                onRenamed = { id, title -> renamed += id to title },
            )
            editor.open(ChatSessionUi("s1", overlong))
            // Backspacing one char from 105 -> 104 must NOT be rejected.
            editor.change(overlong.dropLast(1))
            assertEquals(104, editor.draft?.text?.length)
            assertTrue(editor.draft?.tooLong == true)
            assertTrue(editor.draft?.safe == true)
            assertFalse(editor.draft?.canSave == true)

            // IME composition near the 96-char boundary transiently exceeding 96 chars must be accepted.
            val composing = "a".repeat(94) + "nihao"
            editor.change(composing)
            assertEquals(composing, editor.draft?.text)
            assertTrue(editor.draft?.tooLong == true)

            // Committing back to <= 96 chars (even with outer spaces) enables save and trims cleanly.
            val finalTitle = "a".repeat(94) + "你好"
            editor.change("  $finalTitle  ")
            assertFalse(editor.draft?.tooLong == true)
            assertTrue(editor.draft?.canSave == true)

            editor.confirm()
            assertNull(editor.draft)
            assertEquals(listOf(Triple("s1", overlong, finalTitle)), saved)
            assertEquals(listOf("s1" to finalTitle), renamed)
        } finally {
            scope.cancel()
        }
    }

    @Test fun defaultConversationTitleBaseStaysWithinRenameLimitAndPreservesSurrogates() {
        val date = LocalDate.of(2026, 12, 20)
        assertEquals("旅行助手 · 2026-12-20", defaultConversationTitleBase("旅行助手", date))

        val veryLong = defaultConversationTitleBase("a".repeat(120), date)
        assertTrue(veryLong.endsWith(" · 2026-12-20"))
        assertTrue(veryLong.length <= MAX_CHAT_TITLE_LENGTH - 8)
        assertTrue("$veryLong (999)".length <= MAX_CHAT_TITLE_LENGTH)

        // Emoji sitting right on the cut boundary must not leave a lone high surrogate.
        val emojiBoundary = "a".repeat(74) + "\uD83D\uDE00" + "trailing"
        val truncated = defaultConversationTitleBase(emojiBoundary, date)
        assertEquals("a".repeat(74) + " · 2026-12-20", truncated)
        assertTrue(truncated.none { it.isHighSurrogate() || it.isLowSurrogate() })
    }

    @Test fun lateHistoryReadKeepsOnlyRenamesCommittedDuringThatRead() {
        val changes = ChatTitleChanges()
        val a = ChatSessionUi("a", "A")
        val b = ChatSessionUi("b", "B")
        val c = ChatSessionUi("c", "C")
        val rows = listOf(a, b)
        changes.begin()
        assertSame(rows, changes.merge(rows))
        val renamed = changes.rename(rows, "a", "A1")
        assertEquals("A1", renamed[0].title)
        changes.rename(renamed, "a", "A2")
        changes.rename(renamed, "b", "B1")
        val loaded = listOf(c, a.copy(timeLabel = "new time"))
        assertEquals(listOf(c, a.copy(title = "A2", timeLabel = "new time")), changes.merge(loaded))
        changes.clear()
        changes.rename(rows, "a", "older")
        changes.begin()
        assertSame(loaded, changes.merge(loaded))
    }

    @Test fun titleSearchRefreshesOnlyActiveQueriesAndSkipsIdleRefresh() = runBlocking {
        val cursor = runtime.mobileagent.data.ConversationCursor("2026-12-20T00:00:00Z", "c-50")
        val calls = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val search = ChatTitleSearch(scope, { cursor }) { query, _ ->
                calls += query
                listOf(ChatSessionUi("older-1", "Trip notes")) to null
            }
            // Refresh while idle must be a no-op.
            search.refresh()
            assertTrue(calls.isEmpty())

            search.search("Trip")
            kotlinx.coroutines.delay(260)
            assertEquals(listOf("Trip"), calls)
            assertEquals(listOf("older-1"), search.result.sessions.map { it.id })

            // Explicit refresh re-runs active query once.
            search.refresh()
            kotlinx.coroutines.delay(260)
            assertEquals(listOf("Trip", "Trip"), calls)

            // Clearing query cancels/clears and subsequent refresh is a no-op.
            search.search("")
            search.refresh()
            assertTrue(search.result.sessions.isEmpty())
            assertEquals(listOf("Trip", "Trip"), calls)
        } finally {
            scope.cancel()
        }
    }

    @Test fun titleSearchRefreshRequeriesUpdatedCursorAndClearsWhenCursorBecomesNull() = runBlocking {
        val c1 = ConversationCursor("2026-12-20T00:00:00Z", "c-50")
        val c2 = ConversationCursor("2026-12-19T00:00:00Z", "c-40")
        val c3 = ConversationCursor("2026-12-18T00:00:00Z", "c-30")
        var activeCursor: ConversationCursor? = c1
        var agentLabel = "Old Agent"
        val calls = mutableListOf<Pair<String, ConversationCursor>>()
        val blockedEntered = CompletableDeferred<Unit>()
        val releaseBlocked = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        suspend fun awaitCondition(condition: () -> Boolean) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (!condition() && System.nanoTime() < deadline) delay(20)
            assertTrue(condition(), "Timed out waiting for titleSearch state to settle")
        }

        try {
            val search = ChatTitleSearch(scope, { activeCursor }) { query, cursor ->
                calls += query to cursor
                when (cursor) {
                    c1 -> listOf(ChatSessionUi("older-1", "Trip 1", agentName = agentLabel)) to null
                    c2 -> listOf(ChatSessionUi("older-2", "Trip 2", agentName = agentLabel)) to null
                    else -> {
                        blockedEntered.complete(Unit)
                        releaseBlocked.await()
                        listOf(ChatSessionUi("stale-3", "Trip 3", agentName = agentLabel)) to null
                    }
                }
            }

            // 1. Initial active query populates older matches from c1 with old agent label.
            search.search("Trip")
            awaitCondition { !search.result.loading && search.result.sessions.isNotEmpty() }
            assertEquals(listOf("Trip" to c1), calls)
            assertEquals(listOf("older-1" to "Old Agent"), search.result.sessions.map { it.id to it.agentName })

            // 2. Simulating fast reload updating activeSessionCursor and agent labels: refresh re-queries c2.
            activeCursor = c2
            agentLabel = "New Agent"
            search.refresh()
            assertTrue(search.result.loading)
            assertEquals("Trip", search.result.query)
            assertTrue(search.result.sessions.isEmpty())
            awaitCondition { !search.result.loading && search.result.sessions.isNotEmpty() }
            assertEquals(listOf("Trip" to c1, "Trip" to c2), calls)
            assertEquals(listOf("older-2" to "New Agent"), search.result.sessions.map { it.id to it.agentName })

            // 3. Reload reducing cursor to null while an older search is still in-flight cancels and clears immediately.
            activeCursor = c3
            search.refresh()
            blockedEntered.await()
            activeCursor = null
            search.refresh()
            assertEquals("", search.result.query)
            assertTrue(search.result.sessions.isEmpty())
            assertFalse(search.result.loading)
            assertFalse(search.result.more)
            releaseBlocked.complete(Unit)
            delay(50)
            assertEquals("", search.result.query)
            assertTrue(search.result.sessions.isEmpty())
            assertEquals(listOf("Trip" to c1, "Trip" to c2, "Trip" to c3), calls)

            // 4. Reload reducing cursor to null after a settled search clears matches without reading storage.
            activeCursor = c2
            search.search("Trip")
            awaitCondition { !search.result.loading && search.result.sessions.isNotEmpty() }
            val countBeforeClear = calls.size
            activeCursor = null
            search.refresh()
            assertEquals("", search.result.query)
            assertTrue(search.result.sessions.isEmpty())
            assertFalse(search.result.loading)
            delay(260)
            assertEquals(countBeforeClear, calls.size)

            // 5. Subsequent refresh after clearing stays idle.
            activeCursor = c2
            search.refresh()
            assertEquals("", search.result.query)
            assertEquals(countBeforeClear, calls.size)
        } finally {
            releaseBlocked.complete(Unit)
            scope.cancel()
        }
    }
}
