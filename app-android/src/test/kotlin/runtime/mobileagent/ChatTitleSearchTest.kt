// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import runtime.mobileagent.data.ConversationCursor
import runtime.mobileagent.feature.chat.ChatSessionUi

class ChatTitleSearchTest {
    private suspend fun awaitCondition(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!condition() && System.nanoTime() < deadline) delay(20)
        assertTrue(condition(), "Timed out waiting for ChatTitleSearch state to settle")
    }

    @Test fun renameRefreshSkipsFirstPageAndRefreshesOlderOrOverlappingMatches() = runBlocking {
        val c1 = ConversationCursor("2026-12-20T00:00:00Z", "c-50")
        var activeCursor: ConversationCursor? = c1
        var olderRows = listOf(
            ChatSessionUi("older-1", "Trip 1"),
            ChatSessionUi("older-selected", "Trip selected"),
        )
        val calls = mutableListOf<Pair<String, ConversationCursor>>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val search = ChatTitleSearch(scope, { activeCursor }) { query, cursor ->
                calls += query to cursor
                olderRows.filter { it.title.contains(query, ignoreCase = true) } to null
            }
            val titleChanges = ChatTitleChanges()
            var loadedPage = listOf(
                ChatSessionUi("page1-1", "Trip page 1"),
                ChatSessionUi("older-selected", "Trip selected"),
            )
            val editor = ChatTitleEditor(
                scope = scope,
                dispatcher = Dispatchers.Unconfined,
                save = { id, _, next ->
                    olderRows = olderRows.map { if (it.id == id) it.copy(title = next) else it }
                    true
                },
                onRenamed = { id, title ->
                    val inLoadedPage = loadedPage.any { it.id == id }
                    loadedPage = titleChanges.rename(loadedPage, id, title)
                    search.refreshAfterRename(id, inLoadedPage)
                },
            )

            // Activate older-title search.
            search.search("Trip")
            awaitCondition { !search.result.loading && search.result.sessions.size == 2 }
            assertEquals(listOf("Trip" to c1), calls)

            // 1. Renaming a first-page row that is NOT in older matches updates loadedPage without re-querying.
            editor.open(loadedPage.first())
            editor.change("Trip page 1 edited")
            editor.confirm()
            assertNull(editor.draft)
            assertEquals("Trip page 1 edited", loadedPage.first().title)
            assertFalse(search.result.loading)
            delay(260)
            assertEquals(1, calls.size)

            // 2. Renaming an older row not in loadedPage refreshes active search.
            editor.open(olderRows.first())
            editor.change("Vacation 1")
            editor.confirm()
            assertNull(editor.draft)
            assertTrue(search.result.loading)
            awaitCondition { !search.result.loading }
            assertEquals(2, calls.size)
            assertEquals(listOf("older-selected"), search.result.sessions.map { it.id })

            // 3. Renaming a row present in BOTH loadedPage and older matches (older selected session) refreshes too.
            editor.open(loadedPage[1])
            editor.change("Trip selected v2")
            editor.confirm()
            assertNull(editor.draft)
            assertEquals("Trip selected v2", loadedPage[1].title)
            assertTrue(search.result.loading)
            awaitCondition { !search.result.loading }
            assertEquals(3, calls.size)
            assertEquals(listOf("Trip selected v2"), search.result.sessions.map { it.title })

            // 4. Renaming an older row when cursor became null clears immediately without querying storage.
            activeCursor = null
            search.refreshAfterRename("older-1", inLoadedPage = false)
            assertEquals("", search.result.query)
            assertTrue(search.result.sessions.isEmpty())
            assertFalse(search.result.loading)
            delay(260)
            assertEquals(3, calls.size)

            // 5. Subsequent rename while idle stays idle even if cursor returns.
            activeCursor = c1
            search.refreshAfterRename("older-1", inLoadedPage = false)
            assertEquals("", search.result.query)
            assertFalse(search.result.loading)
            delay(260)
            assertEquals(3, calls.size)
        } finally {
            scope.cancel()
        }
    }

    @Test fun paginationRefreshAdvancesCursorAndClearsWhenLastPageIsLoaded() = runBlocking {
        val c1 = ConversationCursor("2026-12-20T00:00:00Z", "c-50")
        val c2 = ConversationCursor("2026-12-19T00:00:00Z", "c-100")
        var activeCursor: ConversationCursor? = c1
        val calls = mutableListOf<Pair<String, ConversationCursor>>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val search = ChatTitleSearch(scope, { activeCursor }) { query, cursor ->
                calls += query to cursor
                when (cursor) {
                    c1 -> listOf(ChatSessionUi("page2-hit", "Trip page 2")) to c2
                    c2 -> listOf(ChatSessionUi("page3-hit", "Trip page 3")) to null
                    else -> emptyList<ChatSessionUi>() to null
                }
            }

            // Initial search from page-1 cursor c1, then paginate older matches through c2.
            search.search("Trip")
            awaitCondition { !search.result.loading && search.result.more }
            assertEquals(listOf("page2-hit"), search.result.sessions.map { it.id })

            search.loadMore()
            awaitCondition { !search.result.loading && !search.result.more }
            assertEquals(listOf("page2-hit", "page3-hit"), search.result.sessions.map { it.id })
            assertEquals(listOf("Trip" to c1, "Trip" to c2), calls)

            // Simulating loadMoreSessions(archived = false) advancing activeSessionCursor from c1 -> c2:
            // refresh restarts from c2 so newly loaded page-2 rows are no longer duplicated in older matches.
            activeCursor = c2
            search.refresh()
            assertTrue(search.result.loading)
            assertTrue(search.result.sessions.isEmpty())
            awaitCondition { !search.result.loading }
            assertEquals(listOf("page3-hit"), search.result.sessions.map { it.id })
            assertFalse(search.result.more)
            assertEquals(listOf("Trip" to c1, "Trip" to c2, "Trip" to c2), calls)

            // Simulating loadMoreSessions(archived = false) exhausting the last page (cursor -> null):
            // refresh clears titleSearch immediately without reading storage.
            activeCursor = null
            search.refresh()
            assertEquals("", search.result.query)
            assertTrue(search.result.sessions.isEmpty())
            assertFalse(search.result.loading)
            assertFalse(search.result.more)
            delay(260)
            assertEquals(3, calls.size)
        } finally {
            scope.cancel()
        }
    }

    @Test fun loadMoreRetriesFailedPageDeduplicatesSuppressesDuplicatesAndCancelsOnFastReload() = runBlocking {
        val c1 = ConversationCursor("2026-12-20T00:00:00Z", "c-50")
        val c2 = ConversationCursor("2026-12-19T00:00:00Z", "c-100")
        val c3 = ConversationCursor("2026-12-18T00:00:00Z", "c-150")
        val c1New = ConversationCursor("2026-12-21T00:00:00Z", "c-51")
        var activeCursor: ConversationCursor? = c1
        var agentLabel = "Initial Agent"
        var failC2Once = true
        var failC1NewOnce = true
        val c2Entered = CompletableDeferred<Unit>()
        val releaseC2 = CompletableDeferred<Unit>()
        val c3Entered = CompletableDeferred<Unit>()
        val releaseC3 = CompletableDeferred<Unit>()
        val calls = mutableListOf<Pair<String, ConversationCursor>>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val search = ChatTitleSearch(scope, { activeCursor }) { query, cursor ->
                calls += query to cursor
                when (cursor) {
                    c1 -> listOf(ChatSessionUi("older-1", "Trip 1", agentName = agentLabel)) to c2
                    c2 -> {
                        if (failC2Once) {
                            failC2Once = false
                            throw IllegalStateException("transient storage failure")
                        }
                        c2Entered.complete(Unit)
                        releaseC2.await()
                        // Deliberately repeat older-1 to verify deduplication.
                        listOf(
                            ChatSessionUi("older-1", "Trip 1 dup", agentName = agentLabel),
                            ChatSessionUi("older-2", "Trip 2", agentName = agentLabel),
                        ) to c3
                    }
                    c3 -> {
                        c3Entered.complete(Unit)
                        withContext(NonCancellable) { releaseC3.await() }
                        listOf(ChatSessionUi("stale-3", "Trip 3", agentName = agentLabel)) to null
                    }
                    c1New -> {
                        if (failC1NewOnce) {
                            failC1NewOnce = false
                            throw IllegalStateException("first reload search failure")
                        }
                        listOf(ChatSessionUi("fresh-1", "Trip fresh", agentName = agentLabel)) to null
                    }
                    else -> emptyList<ChatSessionUi>() to null
                }
            }

            // 1. Page 1 succeeds with more = true.
            search.search("Trip")
            awaitCondition { !search.result.loading && search.result.more }
            assertEquals(listOf("older-1"), search.result.sessions.map { it.id })

            // 2. Page 2 fails once; existing matches and more=true remain so retry is offered.
            search.loadMore()
            awaitCondition { !search.result.loading && search.result.failed }
            assertTrue(search.result.more)
            assertEquals(listOf("older-1"), search.result.sessions.map { it.id })

            // 3. Retry page 2; concurrent loadMore() while loading must be ignored.
            search.loadMore()
            c2Entered.await()
            assertTrue(search.result.loading)
            assertFalse(search.result.failed)
            val callsDuringC2 = calls.size
            search.loadMore()
            assertEquals(callsDuringC2, calls.size)
            releaseC2.complete(Unit)
            awaitCondition { !search.result.loading }
            assertFalse(search.result.failed)
            assertTrue(search.result.more)
            assertEquals(listOf("older-1", "older-2"), search.result.sessions.map { it.id })
            assertEquals("Trip 1", search.result.sessions.first().title)

            // 4. Start page 3, then simulate a fast reload updating activeSessionCursor and agent labels.
            search.loadMore()
            c3Entered.await()
            activeCursor = c1New
            agentLabel = "Renamed Agent"
            search.refresh()
            releaseC3.complete(Unit)
            // First read on c1New fails, verifying stale c3 was dropped and failed state keeps query active.
            awaitCondition { !search.result.loading && search.result.failed }
            assertEquals("Trip", search.result.query)
            assertTrue(search.result.sessions.isEmpty())

            // 5. Subsequent fast reload recovers from failed search against the updated cursor & agent label.
            search.refresh()
            awaitCondition { !search.result.loading && search.result.sessions.isNotEmpty() }
            assertFalse(search.result.failed)
            assertFalse(search.result.more)
            assertEquals(listOf("fresh-1" to "Renamed Agent"), search.result.sessions.map { it.id to it.agentName })
        } finally {
            releaseC2.complete(Unit)
            releaseC3.complete(Unit)
            scope.cancel()
        }
    }
}
