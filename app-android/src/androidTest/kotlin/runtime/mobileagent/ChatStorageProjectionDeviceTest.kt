// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.os.Parcel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import runtime.mobileagent.domain.*
import runtime.mobileagent.feature.chat.ChatPromptLayerUi
import runtime.mobileagent.feature.chat.ChatRequestPreviewUi

/** Synthetic local persistence only; no real provider, secret, or device authority is used. */
class ChatStorageProjectionDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun fixture(): Pair<MobileAgentApp, List<String>> {
        val app = instrumentation.targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val c = app.container
        val id = "storage-${UUID.randomUUID()}"
        c.profiles.createProvider(ProviderProfile(id, "Synthetic provider", ApiFormat.OPENAI_COMPATIBLE,
            "https://example.invalid/v1", secretRef = "absent-$id", revision = 1))
        c.profiles.createModel(ModelProfile("model-$id", id, ModelRole.CHAT, "synthetic", setOf("stream"),
            contextLimit = 32768, outputLimit = 256, revision = 1))
        c.agents.saveWithPrompt(AgentProfile("agent-$id", "Synthetic", "pending", "model-$id", revision = 0), "Synthetic")
        val snapshot = c.agents.createSnapshot("agent-$id")
        return app to List(4) { c.conversations.create(snapshot.id, "Synthetic $it").id }
    }
    private fun await(condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (System.nanoTime() < until) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            Thread.sleep(10)
        }
        fail("Local projection did not settle before the bounded timeout")
    }
    private fun withVm(app: MobileAgentApp, handle: SavedStateHandle, block: (ChatViewModel) -> Unit) {
        val store = ViewModelStore()
        lateinit var vm: ChatViewModel
        instrumentation.runOnMainSync { vm = ChatViewModel(app, handle); store.put("chat", vm) }
        try { block(vm) } finally { instrumentation.runOnMainSync { store.clear() } }
    }

    @Test fun contextReadsTheFrozenModelWithoutFallingBackToEditedSettings() {
        val (app, ids) = fixture()
        val c = app.container
        val snapshot = c.agents.resolveSnapshot(requireNotNull(c.conversations.get(ids.first())).snapshotId)
        val agent = snapshot.snapshot.agentId
        val before = "synthetic · Synthetic provider"
        assertEquals(before, c.readChatContextModel(ids.first(), agent))
        val model = snapshot.chatModel
        c.profiles.updateModel(model.copy(modelId = "new-model", revision = model.revision + 1))
        assertEquals(before, c.readChatContextModel(ids.first(), agent))
        assertEquals("new-model · Synthetic provider", c.readChatContextModel(null, agent))
        assertNull(c.readChatContextModel(ids.first(), "other"))
        assertNull(c.readChatContextModel("missing-session", agent))
        assertNull(c.readChatContextModel(null, null))
    }

    @Test fun creatingTwoChatsForAnAgentOnTheSameDayDistinguishesTheirDefaultTitles() {
        val (app, ids) = fixture()
        val container = app.container
        val agent = requireNotNull(container.agents.getSnapshot(requireNotNull(container.conversations.get(ids[0])).snapshotId))
        val first = container.createChatConversation(agent.agentId)
        val second = container.createChatConversation(agent.agentId)
        assertNotEquals(first.title, second.title)
        assertEquals(first.title, container.conversations.get(first.id)?.title)
        assertEquals(agent.agentId, container.agents.getSnapshot(second.snapshotId)?.agentId)
        assertTrue(container.conversations.messages(first.id).isEmpty())
    }

    @Test fun olderTitleMatchesHaveTheirOwnCursorAndCanBeRenamedAndOpenedWithoutLosingDrafts() {
        val (app, ids) = fixture()
        val c = app.container
        val snapshot = requireNotNull(c.conversations.get(ids[0])).snapshotId
        val prefix = "older-${UUID.randomUUID()}"
        val query = "周末%_ $prefix"
        val last = c.db.transaction {
            List(117) { index ->
                val id = "$prefix-${index.toString().padStart(3, '0')}"
                c.conversations.create(snapshot, if (index < 61) "Synthetic" else "$query $index",
                    id, "2001-02-03T04:05:06Z").id
            }
        }
        assertTrue(c.conversations.setArchived(last.last(), true))
        withVm(app, SavedStateHandle(mapOf("chat.selectedSessionId" to ids.first()))) { vm ->
            await { !vm.state.value.loading && vm.state.value.hasMoreSessions }
            val firstPage = vm.state.value.sessions
            assertTrue(firstPage.none { it.title.contains(query) })
            instrumentation.runOnMainSync {
                vm.input("draft before search")
                vm.titleSearch.search("not the final term")
                vm.titleSearch.search(query)
            }
            await { !vm.titleSearch.result.loading && vm.titleSearch.result.more }
            assertEquals(last.subList(61, 111), vm.titleSearch.result.sessions.map { it.id })
            instrumentation.runOnMainSync { vm.titleSearch.loadMore(); vm.titleSearch.loadMore() }
            await { !vm.titleSearch.result.loading && !vm.titleSearch.result.more }
            assertEquals(last.subList(61, 116), vm.titleSearch.result.sessions.map { it.id })
            assertEquals(firstPage, vm.state.value.sessions)
            assertTrue(vm.titleSearch.result.sessions.all { it.workspaceUnbound })
            val archived = last[64]
            instrumentation.runOnMainSync {
                // Simulate a live stream that must not be torn down to reload a different row.
                vm.state.value = vm.state.value.copy(streaming = true)
                vm.sessionAction(archived, runtime.mobileagent.feature.chat.SessionAction.ARCHIVE)
                assertTrue(vm.state.value.streaming)
                assertTrue(vm.state.value.archivedSessions.any { it.id == archived })
                assertTrue(vm.titleSearch.result.loading)
            }
            await { !vm.titleSearch.result.loading && vm.titleSearch.result.more }
            instrumentation.runOnMainSync { vm.titleSearch.loadMore() }
            await { !vm.titleSearch.result.loading && !vm.titleSearch.result.more }
            assertEquals(last.subList(61, 116) - archived, vm.titleSearch.result.sessions.map { it.id })
            instrumentation.runOnMainSync { vm.state.value = vm.state.value.copy(streaming = false) }
            val found = last[115]
            instrumentation.runOnMainSync {
                vm.sessionAction(found, runtime.mobileagent.feature.chat.SessionAction.RENAME)
                assertEquals(found, vm.titleEditor.draft?.sessionId)
                vm.titleEditor.change("Renamed $prefix")
                vm.titleEditor.confirm()
            }
            await { vm.titleEditor.draft == null && !vm.titleSearch.result.loading }
            assertEquals("Renamed $prefix", c.conversations.get(found)?.title)
            assertEquals(ids.first(), vm.state.value.selectedSessionId)
            assertEquals("draft before search", vm.state.value.input)
            instrumentation.runOnMainSync { vm.titleSearch.search("Renamed $prefix") }
            await { vm.titleSearch.result.sessions.singleOrNull()?.id == found }
            instrumentation.runOnMainSync { vm.selectSession(found); vm.titleSearch.search("") }
            await { !vm.state.value.loading && vm.state.value.selectedSessionId == found }
            assertTrue(vm.titleSearch.result.sessions.isEmpty())
            assertEquals(c.agents.getSnapshot(snapshot)?.agentId, vm.state.value.selectedAgentId)
            instrumentation.runOnMainSync { vm.selectSession(ids.first()) }
            await { !vm.state.value.loading && vm.state.value.input == "draft before search" }
        }
    }

    @Test fun reloadRefreshesActiveOlderTitleSearchAndClearsWhenNoMorePages() {
        val (app, ids) = fixture()
        val c = app.container
        val firstConv = requireNotNull(c.conversations.get(ids[0]))
        val snapshot = firstConv.snapshotId
        val agentId = requireNotNull(c.agents.getSnapshot(snapshot)).agentId
        val prefix = "reload-search-${UUID.randomUUID()}"
        val query = "ReloadMatch $prefix"
        val createdIds = c.db.transaction {
            List(58) { index ->
                val id = "$prefix-${index.toString().padStart(3, '0')}"
                c.conversations.create(
                    snapshot,
                    if (index < 53) "Filler $prefix $index" else "$query $index",
                    id,
                    "2001-02-03T04:05:06Z",
                ).id
            }
        }
        val archivedPreExisting = mutableListOf<String>()
        val store = ViewModelStore()
        lateinit var vm: ChatViewModel
        try {
            instrumentation.runOnMainSync {
                vm = ChatViewModel(
                    app,
                    SavedStateHandle(mapOf("chat.selectedSessionId" to ids.first())),
                    ChatRunExecution(),
                    Dispatchers.Unconfined,
                )
                store.put("chat", vm)
            }
            await { !vm.state.value.loading && vm.state.value.hasMoreSessions }
            val expectedBefore = createdIds.subList(53, 58)
            instrumentation.runOnMainSync { vm.titleSearch.search(query) }
            await { !vm.titleSearch.result.loading && vm.titleSearch.result.sessions.map { it.id } == expectedBefore }
            assertTrue(vm.titleSearch.result.sessions.all { it.agentName == "Synthetic" })

            // Rename agent and archive one older match, then fast-reload without any Compose effect.
            val currentAgent = requireNotNull(c.agents.get(agentId))
            c.agents.saveWithPrompt(currentAgent.copy(name = "Updated Agent"), "Synthetic")
            val archivedMatch = expectedBefore.first()
            assertTrue(c.conversations.setArchived(archivedMatch, true))
            instrumentation.runOnMainSync { vm.reload() }
            val expectedAfter = expectedBefore.drop(1)
            await {
                !vm.state.value.loading &&
                    !vm.titleSearch.result.loading &&
                    vm.titleSearch.result.sessions.map { it.id } == expectedAfter &&
                    vm.titleSearch.result.sessions.all { it.agentName == "Updated Agent" }
            }

            // Archive enough active rows so activeSessionCursor becomes null; reload must clear titleSearch.
            val keep = setOf(ids.first())
            c.conversations.listActive().forEach { row ->
                if (row.id !in keep) {
                    if (c.conversations.setArchived(row.id, true) && row.id !in createdIds && row.id !in ids) {
                        archivedPreExisting += row.id
                    }
                }
            }
            instrumentation.runOnMainSync { vm.reload() }
            await { !vm.state.value.loading && !vm.state.value.hasMoreSessions }
            instrumentation.runOnMainSync {
                assertEquals("", vm.titleSearch.result.query)
                assertTrue(vm.titleSearch.result.sessions.isEmpty())
                assertFalse(vm.titleSearch.result.loading)
            }
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            archivedPreExisting.forEach { c.conversations.setArchived(it, false) }
            (createdIds + ids).forEach { c.conversations.delete(it) }
        }
    }

    @Test fun slowReadCannotBlockMainOrReplaceANewerConversationAndEdit() {
        val (app, ids) = fixture()
        app.container.conversations.append(ids[0], MessageRole.USER, "from A")
        app.container.conversations.append(ids[1], MessageRole.USER, "from B")
        val pool = Executors.newFixedThreadPool(2)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val first = AtomicBoolean(true)
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                pool.execute {
                    val hold = first.compareAndSet(true, false)
                    try { if (hold) { entered.countDown(); check(release.await(15, TimeUnit.SECONDS)) }; block.run() }
                    finally { if (hold) finished.countDown() }
                }
            }
        }
        val store = ViewModelStore()
        lateinit var vm: ChatViewModel
        try {
            instrumentation.runOnMainSync {
                vm = ChatViewModel(app, SavedStateHandle(mapOf("chat.selectedSessionId" to ids[0])), ChatRunExecution(), dispatcher)
                store.put("chat", vm)
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            instrumentation.runOnMainSync { vm.selectSession(ids[1]); vm.input("newer typed text") }
            await { !vm.state.value.loading && vm.state.value.messages.any { it.text == "from B" } }
            release.countDown(); assertTrue(finished.await(10, TimeUnit.SECONDS)); instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertEquals(ids[1], vm.state.value.selectedSessionId)
                assertEquals("newer typed text", vm.state.value.input)
                assertTrue(vm.state.value.messages.none { it.text == "from A" })
            }
        } finally { release.countDown(); instrumentation.runOnMainSync { store.clear() }; pool.shutdownNow() }
    }

    @Test fun newDraftDoesNotRestoreADeletedAgentPreference() {
        val (app, _) = fixture()
        val prefs = app.container.uiPreferences
        val oldSession = prefs.getString("selected-conversation", null)
        val oldAgent = prefs.getString("selected-agent", null)
        try {
            prefs.edit().remove("selected-conversation").putString("selected-agent", "deleted-owner").apply()
            withVm(app, SavedStateHandle(mapOf("chat.selectedAgentId" to "deleted-owner"))) { vm ->
                await { !vm.state.value.loading && vm.state.value.agents.isNotEmpty() }
                instrumentation.runOnMainSync {
                    val state = vm.state.value
                    assertNull(state.selectedSessionId)
                    assertTrue(state.agents.any { it.id == state.selectedAgentId })
                }
            }
        } finally {
            prefs.edit().putString("selected-conversation", oldSession).putString("selected-agent", oldAgent).apply()
        }
    }

    @Test fun fallbackDuringHistoryReloadNeverProjectsTheMissingConversationsRequest() {
        val (app, ids) = fixture()
        val saved = ids.first()
        withVm(app, SavedStateHandle(mapOf("chat.selectedSessionId" to saved))) { vm ->
            await { !vm.state.value.loading && vm.state.value.selectedSessionId == saved }
            instrumentation.runOnMainSync {
                vm.state.value = vm.state.value.copy(
                    selectedSessionId = "missing-${UUID.randomUUID()}",
                    requestPreview = ChatRequestPreviewUi("POST", "https://example.invalid", body = "old conversation body"),
                    promptLayers = listOf(ChatPromptLayerUi("SYSTEM", "old conversation prompt")),
                )
                vm.reload()
            }
            await { !vm.state.value.loading && vm.state.value.selectedSessionId == saved }
            assertNull(vm.state.value.requestPreview)
            assertTrue(vm.state.value.promptLayers.isEmpty())
        }
    }

    @Test fun uiPagesRecoverAllMessagesWithoutTruncatingDurableExecutionHistory() {
        val (app, ids) = fixture()
        // Reverse insertion and variable precision must still produce chronological UI pages.
        val base = java.time.Instant.parse("2026-10-13T00:00:00.100Z")
        (120 downTo 0).forEach { app.container.conversations.append(ids[0], MessageRole.USER, "message $it", createdAt = base.plusNanos(it.toLong()).toString()) }
        withVm(app, SavedStateHandle(mapOf("chat.selectedSessionId" to ids[0]))) { vm ->
            await { !vm.state.value.loading }
            instrumentation.runOnMainSync { assertEquals(50, vm.state.value.messages.size); assertTrue(vm.state.value.hasMoreMessages) }
            repeat(2) {
                instrumentation.runOnMainSync { vm.loadEarlierMessages() }
                await { !vm.state.value.loadingEarlierMessages }
            }
            instrumentation.runOnMainSync {
                assertEquals((0..120).map { "message $it" }, vm.state.value.messages.map { it.text })
                assertFalse(vm.state.value.hasMoreMessages)
            }
            assertEquals(121, app.container.conversations.messages(ids[0]).size)
        }
    }

    @Test fun equalInstantPagesUseBothIndexedCursorTermsOnAndroidSqlite() {
        val (app, ids) = fixture()
        val times = listOf("2026-10-13T00:00:00.100Z", "2026-10-13T08:00:00.1+08:00")
        val inserted = (0..120).map { i -> app.container.conversations.append(ids[0], MessageRole.USER,
            "tied $i", createdAt = times[i % 2]) }
        val first = app.container.conversations.messagePage(ids[0])
        assertEquals(inserted.takeLast(50), first.messages)
        val second = app.container.conversations.messagePage(ids[0], first.nextBeforeMessageId)
        assertEquals(inserted.subList(21, 71), second.messages)
        val anchor = app.container.db.query("SELECT chronology_key,chronology_ordinal FROM messages WHERE id=?", listOf(inserted[71].id)).single()
        val sql = "SELECT * FROM messages WHERE conversation_id=? AND (chronology_key,chronology_ordinal)<(?,?) ORDER BY chronology_key DESC,chronology_ordinal DESC LIMIT ?"
        val args = listOf(ids[0], anchor.string("chronology_key"), anchor.long("chronology_ordinal"), 51)
        val plan = app.container.db.query("EXPLAIN QUERY PLAN $sql", args).map { it.string("detail") }
        assertTrue(plan.toString(), plan.any { it.contains("messages_chronology") && it.contains("chronology_ordinal") })
        assertFalse(plan.toString(), plan.any { it.contains("TEMP B-TREE") })
        val seeks = app.container.db.query("EXPLAIN $sql", args).filter { it.string("opcode") in listOf("SeekLT", "SeekLE") }
        assertTrue(seeks.toString(), seeks.any { it.string("p4") == "3" })
        val repair = app.container.db.query("EXPLAIN QUERY PLAN SELECT id,created_at FROM messages INDEXED BY messages_missing_chronology WHERE (chronology_key='' OR chronology_ordinal IS NULL) AND conversation_id=? ORDER BY conversation_id,id LIMIT 128", listOf(ids[0]))
            .map { it.string("detail") }
        assertTrue(repair.toString(), repair.any { it.contains("messages_missing_chronology") })
        assertFalse(repair.toString(), repair.any { it.contains("TEMP B-TREE") })
        println("MESSAGE_CHRONOLOGY_PLAN $plan repair=$repair seeks=$seeks")
    }

    @Test fun creatingBeforeHistoryLoadsUsesTheSelectedConversationAgentAndExplicitWorkspace() {
        val (app, ids) = fixture()
        val (_, otherIds) = fixture()
        val container = app.container
        val selected = requireNotNull(container.conversations.get(ids[0]))
        val selectedAgent = requireNotNull(container.agents.getSnapshot(selected.snapshotId)).agentId
        val other = requireNotNull(container.conversations.get(otherIds[0]))
        val otherAgent = requireNotNull(container.agents.getSnapshot(other.snapshotId)).agentId
        container.agentGrantPort.saveGrant(runtime.mobileagent.domain.CapabilityGrant(
            grantId = "projection-default-${UUID.randomUUID()}",
            agentId = selectedAgent,
            capability = runtime.mobileagent.domain.CapabilityId(runtime.mobileagent.domain.CapabilityId.FILE_READ_TEXT),
            workspaceId = runtime.mobileagent.integration.RuntimeIntegration.INTERNAL_WORKSPACE_ID,
            lifetime = runtime.mobileagent.domain.GrantLifetime.PERSISTENT,
            policyVersion = container.agentGrantPort.currentPolicyVersion(),
            createdAt = Utc.nowIso(),
        ))
        container.threadWorkspacePort.saveAgentWorkspaceDefault(
            AgentWorkspaceDefault(selectedAgent, runtime.mobileagent.integration.RuntimeIntegration.INTERNAL_WORKSPACE_ID, updatedAt = Utc.nowIso()),
        )
        val pool = Executors.newFixedThreadPool(2)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val first = AtomicBoolean(true)
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = pool.execute {
                val hold = first.compareAndSet(true, false)
                try {
                    if (hold) { entered.countDown(); check(release.await(15, TimeUnit.SECONDS)) }
                    block.run()
                } finally { if (hold) finished.countDown() }
            }
        }
        val store = ViewModelStore()
        lateinit var vm: ChatViewModel
        try {
            instrumentation.runOnMainSync {
                vm = ChatViewModel(app, SavedStateHandle(), ChatRunExecution(), dispatcher)
                store.put("chat", vm)
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                vm.selectAgent(otherAgent)
                vm.selectSession(selected.id)
                assertTrue(vm.state.value.loading)
                assertTrue(vm.state.value.sessions.none { it.id == selected.id })
                vm.newSessionAsync(workspaceId = null, useAgentDefault = false)
            }
            await { !vm.state.value.loading && vm.state.value.selectedSessionId != selected.id && vm.state.value.selectedSessionId != null }
            val createdId = requireNotNull(vm.state.value.selectedSessionId)
            val created = requireNotNull(container.conversations.get(createdId))
            assertEquals(selectedAgent, requireNotNull(container.agents.getSnapshot(created.snapshotId)).agentId)
            assertNull(container.threadWorkspacePort.conversationWorkspaceBinding(createdId))
            assertNull(container.threadWorkspacePort.conversationWorkspaceBinding(selected.id))
            release.countDown()
            assertTrue(finished.await(10, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { assertEquals(createdId, vm.state.value.selectedSessionId) }
        } finally {
            release.countDown()
            instrumentation.runOnMainSync { store.clear() }
            pool.shutdownNow()
        }
    }

    @Test fun multipleLargeDraftsKeepSavedStateSmallAndRestoreFromSqlite() = runBlocking {
        val (app, ids) = fixture()
        val handle = SavedStateHandle(mapOf("chat.selectedSessionId" to ids[0]))
        val body = "中文a\n".repeat(150_000)
        withVm(app, handle) { vm ->
            ids.forEachIndexed { index, id ->
                instrumentation.runOnMainSync { vm.selectSession(id) }
                await { !vm.state.value.loading }
                instrumentation.runOnMainSync { vm.input(body + index) }
            }
            instrumentation.runOnMainSync {
                assertTrue(handle.keys().none { it.startsWith("chat.draft.") })
                val parcel = Parcel.obtain()
                try { parcel.writeBundle(handle.savedStateProvider().saveState()); assertTrue(parcel.dataSize() < 8192) }
                finally { parcel.recycle() }
            }
        }
        app.container.chatDraftPersistence.flushAll()
        ids.forEachIndexed { index, id -> assertEquals(body + index, app.container.chatDrafts.load(chatDraftOwner(id, null))) }
        withVm(app, SavedStateHandle(mapOf("chat.selectedSessionId" to ids[0]))) { vm ->
            await { !vm.state.value.loading }
            instrumentation.runOnMainSync { assertEquals(body + 0, vm.state.value.input) }
        }
    }
}
