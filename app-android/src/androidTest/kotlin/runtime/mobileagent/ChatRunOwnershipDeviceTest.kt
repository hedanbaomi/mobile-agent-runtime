// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.app.Notification
import android.app.NotificationManager
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import runtime.mobileagent.agent.RunState
import runtime.mobileagent.agent.RuntimeEvent
import runtime.mobileagent.domain.*
import runtime.mobileagent.feature.chat.ChatRequestInspectorAvailability
import runtime.mobileagent.provider.ModelEvent
import runtime.mobileagent.skills.ToolCall
import runtime.mobileagent.skills.ToolExecutor
import runtime.mobileagent.skills.ToolResult

/** Real ChatViewModel and SQLite with a controlled runtime/deadline, no provider request. */
class ChatRunOwnershipDeviceTest {
    @Test fun onlyTheCurrentUneditedUnknownPromptCanAcknowledgeAndSend() = fixture { app, a, b ->
        val runs = app.container.runs
        val prior = UUID.randomUUID().toString()
        runs.create(RunRecord(prior, checkNotNull(app.container.conversations.get(a)).snapshotId, a,
            state = RunStatus.UNKNOWN_OUTCOME, createdAt = "2026-10-10T00:00:00Z"))
        val vm = viewModel(app, a, ChatRunExecution(collectEvents = { _, accept ->
            val run = runs.list(a).single { it.runId != prior }
            accept(RuntimeEvent.RunFinished(run.runId, RunState.COMPLETED, null, 1, 0))
        }))
        val image = ChatImageUpload("GIF89a".toByteArray(), "image/gif")
        main {
            vm.attachImages(listOf(image to null))
            vm.input("A")
            vm.send()
            vm.input("B")
        }
        await { !vm.state.value.streaming }
        assertNull(vm.unknownRetry.value)
        assertEquals("B", vm.state.value.input)
        assertEquals(1, vm.state.value.pendingImages.size)

        fun prompt(): ChatUnknownRetry {
            main { vm.input("A"); vm.send() }
            await { vm.unknownRetry.value != null && !vm.state.value.streaming }
            return checkNotNull(vm.unknownRetry.value)
        }
        val cleared = prompt()
        main { vm.input(""); vm.acknowledgeUnknown(cleared) }
        assertEquals("", vm.state.value.input)
        assertEquals(1, vm.state.value.pendingImages.size)
        val removed = prompt()
        main {
            vm.clearImageDraft()
            assertNull(vm.unknownRetry.value)
            vm.acknowledgeUnknown(removed)
        }
        assertTrue(vm.state.value.pendingImages.isEmpty())
        val switched = prompt()
        main { vm.selectSession(b); vm.input("different"); vm.acknowledgeUnknown(switched) }
        await { !vm.state.value.loading }
        assertEquals("different", vm.state.value.input)
        assertTrue(runs.list(b).isEmpty())
        main { vm.selectSession(a) }
        await { !vm.state.value.loading }
        val current = prompt()
        main { vm.acknowledgeUnknown(switched); vm.cancelUnknownRetry(switched) }
        assertSame(current, vm.unknownRetry.value)
        assertNull(runs.list(a).single().retryAcknowledgedAt)
        assertTrue(app.container.conversations.messages(a).isEmpty())
        main { vm.acknowledgeUnknown(current); vm.input("next"); vm.acknowledgeUnknown(current) }
        await { !vm.state.value.streaming && !vm.state.value.loading }
        assertNotNull(runs.list(a).single { it.runId == prior }.retryAcknowledgedAt)
        assertEquals(RunStatus.COMPLETED, runs.list(a).single { it.runId != prior }.state)
        assertEquals("A", app.container.conversations.messages(a).single { it.role == MessageRole.USER }.text)
        assertEquals("next", vm.state.value.input)
    }

    @Test fun nextDraftFollowsTheFirstSendAndSurvivesLaterSends() = fixture { app, a, _ ->
        lateinit var vm: ChatViewModel
        vm = viewModel(app, a, ChatRunExecution(collectEvents = { _, accept ->
            val id = checkNotNull(vm.state.value.selectedSessionId)
            val run = app.container.runs.list(id).single()
            accept(RuntimeEvent.RunFinished(run.runId, RunState.COMPLETED, null, 1, 0))
        }))
        val agent = checkNotNull(vm.state.value.selectedAgentId)
        for (newThread in listOf(false, true)) {
            if (newThread) {
                main { vm.selectAgent(agent) }
                await { !vm.state.value.loading && vm.state.value.selectedSessionId == null }
            }
            val next = if (newThread) "B in new thread" else "B in existing thread"
            main {
                vm.input("A")
                vm.send()
                vm.input(next)
            }
            await { !vm.state.value.streaming && !vm.state.value.loading }
            val id = checkNotNull(vm.state.value.selectedSessionId)
            if (newThread) assertNotEquals(a, id) else assertEquals(a, id)
            assertEquals(RunStatus.COMPLETED, app.container.runs.list(id).single().state)
            assertEquals("A", app.container.conversations.messages(id).single { it.role == MessageRole.USER }.text)
            assertEquals(next, vm.state.value.input)
            kotlinx.coroutines.runBlocking { app.container.chatDraftPersistence.flushAll() }
            assertEquals(next, app.container.chatDrafts.load(chatDraftOwner(id, null)))
            assertEquals("B in existing thread", app.container.chatDrafts.load(chatDraftOwner(a, null)))
            if (newThread) assertEquals("", app.container.chatDrafts.load(chatDraftOwner(null, agent)))
        }
    }

    @Test
    fun anotherViewModelArchivingDuringPreflightDeniesAdmissionAndPreservesDraft() = fixture { app, a, _ ->
        val reachedAdmission = CountDownLatch(1)
        val releaseAdmission = CompletableDeferred<Unit>()
        val sender = viewModel(app, a, ChatRunExecution(beforeRunAdmission = {
            reachedAdmission.countDown()
            releaseAdmission.await()
        }))
        val archiver = viewModel(app, a, ChatRunExecution())
        val draft = "Preserve draft after archive admission denial"
        main { sender.input(draft); sender.send() }
        assertTrue("Run preparation never reached the admission gate", reachedAdmission.await(15, TimeUnit.SECONDS))
        main { archiver.sessionAction(a, runtime.mobileagent.feature.chat.SessionAction.ARCHIVE) }
        assertTrue(app.container.conversations.get(a)!!.archived)
        releaseAdmission.complete(Unit)
        await { !sender.state.value.streaming && !sender.state.value.loading && sender.state.value.selectedSessionArchived }
        assertEquals(draft, sender.state.value.input)
        assertEquals(draft, viewModel(app, a, ChatRunExecution()).state.value.input)
        assertTrue(app.container.runs.list(a).isEmpty())
        val history = app.container.conversations.messages(a)
        assertEquals(1, history.size)
        assertEquals(MessageRole.USER, history.single().role)
        assertEquals(draft, history.single().text)
        assertTrue(app.container.conversations.get(a)!!.archived)
        assertEquals(app.getString(R.string.chat_message_saved_conversation_archived), sender.state.value.status)
    }

    @Test fun watchdogSettlesRealApprovalCallbackWithoutPublishingIntoAnotherConversation() = fixture { app, a, b ->
        val deadline = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val approvalReturned = CountDownLatch(1)
        val decision = AtomicReference<Boolean>()
        lateinit var executor: ToolExecutor
        lateinit var approve: suspend (ToolCall) -> Boolean
        val call = ToolCall("approval-A", "job_start", """{"tool":"calculator","arguments":{"expression":"1+1"}}""")
        val execution = ChatRunExecution(
            awaitWatchdog = { _, _ -> deadline.await() },
            approvalReady = { activeExecutor, callback -> executor = activeExecutor; approve = callback },
            collectEvents = { _, accept -> withContext(NonCancellable) {
                assertEquals(ToolResult.NeedsApproval, withContext(Dispatchers.IO) { executor.invoke(call) })
                accept(RuntimeEvent.ToolApprovalRequested(call.callId, call.name, call.argumentsJson))
                decision.set(withContext(Dispatchers.IO + NonCancellable) { approve(call) })
                approvalReturned.countDown()
                resume.await()
                // Invoke the same real callback after detachment as well.
                assertFalse(withContext(Dispatchers.IO + NonCancellable) {
                    approve(ToolCall("late-approval-A", "calculator", "{}"))
                })
                val run = app.container.runs.list(a).single()
                accept(RuntimeEvent.RunFinished(run.runId, RunState.CANCELLED, "cancelled approval", 0, 0))
            } },
        )
        val vm = viewModel(app, a, execution)
        main { vm.input("Wait for approval"); vm.send() }
        await { vm.state.value.pendingTool?.id == "approval-A" }
        main {
            val original = requireNotNull(vm.state.value.pendingTool)
            val lookalike = with(original) {
                runtime.mobileagent.feature.chat.ChatToolApprovalUi(
                    id, name, summary, confirmationRequired, externalEffect, command,
                    cwd, authority, dangerousMode, highRisk, phone,
                )
            }
            vm.answerDisplayedTool(lookalike, approved = true)
            assertSame("An equal-looking stale prompt cannot answer the live request",
                original, vm.state.value.pendingTool)
        }
        // Optional real notification inspection. The harness must have already enabled
        // notifications on its disposable target. Never grant privileges from the test.
        val checkNotice = InstrumentationRegistry.getArguments().getString("checkTaskNotification") == "true"
        fun currentNotice() = app.getSystemService(NotificationManager::class.java).activeNotifications
            .firstOrNull { it.notification.channelId == "chat-run" }?.notification
        fun noticeText() = currentNotice()?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val confirmationText = app.hostChatText(R.string.task_notifications_waiting)
        val pendingCheck = if (checkNotice) runCatching {
            val began = android.os.SystemClock.elapsedRealtime()
            await { noticeText() == confirmationText }
            InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
                putLong("pendingNotificationMs", android.os.SystemClock.elapsedRealtime() - began)
            })
            val shown = requireNotNull(currentNotice())
            assertEquals("Agent Runtime", shown.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
            assertEquals(Notification.VISIBILITY_PRIVATE, shown.visibility)
            assertTrue(shown.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
            assertTrue(shown.actions.isNullOrEmpty())
            assertNotNull(shown.contentIntent)
        } else null
        deadline.complete(Unit)
        await { !vm.state.value.streaming }
        main { vm.selectSession(b); vm.input("B approval draft") }
        await { !vm.state.value.loading && vm.state.value.selectedSessionId == b }
        val selected = vm.state.value
        assertTrue(approvalReturned.await(15, TimeUnit.SECONDS))
        assertEquals(false, decision.get())
        val resolvedCheck = if (checkNotice) runCatching {
            val runningText = app.hostChatText(R.string.task_notifications_running)
            await { noticeText() == runningText }
        } else null
        resume.complete(Unit)
        await { app.container.runs.list(a).single().finishedAt != null }
        main { }
        assertEquals(selected, vm.state.value)
        assertNull(vm.state.value.pendingTool)
        assertTrue(app.container.runs.list(b).isEmpty())
        val invocation = app.container.runs.invocations(app.container.runs.list(a).single().runId).single()
        assertEquals("CANCELLED", invocation.state)
        assertEquals("DENIED", invocation.permissionDecision)
        pendingCheck?.getOrThrow()
        resolvedCheck?.getOrThrow()
        if (checkNotice) await { currentNotice() == null }
    }

    @Test fun lateRequestErrorApprovalAndCleanupCannotOverwriteSelectedConversation() = fixture { app, a, b ->
        val arrived = CountDownLatch(1)
        val released = CountDownLatch(1)
        val deadline = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val execution = ChatRunExecution(
            awaitWatchdog = { _, _ -> deadline.await() },
            collectEvents = { _, accept ->
                // Simulate a storage/runtime continuation that ignores cancellation until
                // after delivery. The normal runtime uses a cancellable rendezvous flow.
                withContext(NonCancellable) {
                    arrived.countDown()
                    resume.await()
                    accept(RuntimeEvent.RequestPrepared("late-A", "fixture", emptyList(), emptyList(),
                        emptyList(), emptyList(), "A_PRIVATE_PREVIEW"))
                    accept(RuntimeEvent.ModelEvent(ModelEvent.TextDelta("A durable partial answer")))
                    accept(RuntimeEvent.ToolApprovalRequested("late-call-A", "calculator", "{}"))
                    accept(RuntimeEvent.ModelEvent(ModelEvent.Failed("late A failure")))
                    val run = app.container.runs.list(a).single()
                    accept(RuntimeEvent.RunFinished(run.runId, RunState.FAILED, "late A failure", 1, 0))
                    released.countDown()
                }
            },
        )
        val vm = viewModel(app, a, execution)
        main { vm.input("A request"); vm.send() }
        assertTrue("Runtime must reach controlled barrier", arrived.await(15, TimeUnit.SECONDS))
        deadline.complete(Unit)
        await { !vm.state.value.streaming }
        main { vm.selectSession(b); vm.input("B draft") }
        await { !vm.state.value.loading && vm.state.value.selectedSessionId == b }
        val bState = vm.state.value
        // A detached task still owns execution until it finishes; sending does not erase B input.
        main { vm.send() }
        assertEquals("B draft", vm.state.value.input)
        assertTrue(app.container.runs.list(b).isEmpty())
        val pendingBState = vm.state.value
        resume.complete(Unit)
        assertTrue(released.await(15, TimeUnit.SECONDS))
        await { app.container.runs.list(a).single().finishedAt != null }
        main { /* Drain Main including the ownership cleanup. */ }
        assertEquals(pendingBState, vm.state.value)
        assertEquals(bState.selectedSessionId, vm.state.value.selectedSessionId)
        assertEquals(bState.messages, vm.state.value.messages)
        assertNull(vm.state.value.requestPreview)
        assertNull(vm.state.value.pendingTool)
        assertNull(vm.unknownRetry.value)
        val rows = app.container.conversations.messages(a)
        assertTrue(rows.any { it.role == MessageRole.USER && it.text == "A request" })
        assertTrue(rows.any { it.role == MessageRole.ASSISTANT && it.text.contains("A durable partial answer") })
        assertFalse(app.container.conversations.messages(b).any { it.text.contains("A durable") })
        assertEquals(RunStatus.FAILED, app.container.runs.list(a).single().state)
        // A late redacted event has no executor binding and cannot create a durable invocation.
        assertTrue(app.container.runs.invocations(app.container.runs.list(a).single().runId).isEmpty())
    }

    @Test fun returningToTimedOutConversationDoesNotReattachOldPreviewOrStatus() = fixture { app, a, b ->
        val arrived = CountDownLatch(1)
        val deadline = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val execution = ChatRunExecution(
            awaitWatchdog = { _, _ -> deadline.await() },
            collectEvents = { _, accept -> withContext(NonCancellable) {
                arrived.countDown()
                resume.await()
                accept(RuntimeEvent.RequestPrepared("late-same", "fixture", emptyList(), emptyList(),
                    emptyList(), emptyList(), "OLD_A_PREVIEW"))
                val run = app.container.runs.list(a).single()
                accept(RuntimeEvent.RunFinished(run.runId, RunState.COMPLETED, null, 1, 0))
            } },
        )
        val vm = viewModel(app, a, execution)
        main { vm.input("A request"); vm.send() }
        assertTrue(arrived.await(15, TimeUnit.SECONDS))
        deadline.complete(Unit)
        await { !vm.state.value.streaming }
        main { vm.selectSession(b); vm.selectSession(a) }
        await { !vm.state.value.loading && vm.state.value.selectedSessionId == a }
        val selected = vm.state.value
        resume.complete(Unit)
        await { app.container.runs.list(a).single().finishedAt != null }
        main { }
        assertEquals(selected, vm.state.value)
        assertNull(vm.state.value.requestPreview)
        assertEquals(RunStatus.COMPLETED, app.container.runs.list(a).single().state)
    }

    @Test fun cancellationAfterCompletedRejectedVisualAttemptIsCancelledNotUnknown() = fixture { app, a, _ ->
        val rejected = CountDownLatch(1)
        val vm = viewModel(app, a, ChatRunExecution(collectEvents = { _, accept ->
            accept(RuntimeEvent.VisualBatchStarted("parent", 8, 100))
            accept(RuntimeEvent.VisualBatchRejected("parent", runtime.mobileagent.agent.VisualEvidenceRejectionReason.OVERSIZED))
            rejected.countDown()
            awaitCancellation()
        }))
        main { vm.input("Read eight images"); vm.send() }
        assertTrue(rejected.await(15, TimeUnit.SECONDS))
        main { vm.cancel() }
        await { app.container.runs.list(a).single().finishedAt != null }
        assertEquals(RunStatus.CANCELLED, app.container.runs.list(a).single().state)
        assertFalse(app.container.conversations.messages(a).any { it.metadataJson.contains("\"visualBatchAnalysis\":true") })
    }

    @Test fun privacyToggleDiscardsPromptAndLateRequestsUntilTheNextRun() = fixture { app, a, b ->
        val preferences = app.container.uiPreferences
        val original = preferences.all[REQUEST_INSPECTOR_PREFERENCE] as? Boolean
        val resume = CompletableDeferred<Unit>()
        try {
            main { preferences.edit().putBoolean(REQUEST_INSPECTOR_PREFERENCE, true).apply() }
            val vm = viewModel(app, a, ChatRunExecution(collectEvents = { _, accept ->
                accept(RuntimeEvent.RequestPrepared("round-one", "fixture", emptyList(), emptyList(),
                    emptyList(), listOf("Authorization"), "synthetic first body"))
                resume.await()
                accept(RuntimeEvent.RequestPrepared("round-two", "fixture", emptyList(), emptyList(),
                    emptyList(), emptyList(), "synthetic late body"))
                accept(RuntimeEvent.VisualBatchStarted("late-visual", 1, 100, requestPreview = "synthetic late visual"))
                val run = app.container.runs.list(a).single()
                accept(RuntimeEvent.RunFinished(run.runId, RunState.COMPLETED, "fixture complete", 2, 0))
            }))
            main { vm.input("Test inspector capture"); vm.send() }
            await { vm.state.value.requestPreview?.body == "synthetic first body" }
            assertTrue(vm.state.value.promptLayers.isNotEmpty())
            main {
                preferences.edit().putBoolean(REQUEST_INSPECTOR_PREFERENCE, false).apply()
                assertEquals(ChatRequestInspectorAvailability.DISABLED, vm.state.value.requestInspectorAvailability)
                assertNull(vm.state.value.requestPreview)
                assertTrue(vm.state.value.promptLayers.isEmpty())
                preferences.edit().putBoolean(REQUEST_INSPECTOR_PREFERENCE, true).apply()
            }
            resume.complete(Unit)
            await { !vm.state.value.streaming && !vm.state.value.loading }
            assertEquals(ChatRequestInspectorAvailability.CONTEXT_LOST, vm.state.value.requestInspectorAvailability)
            assertNull(vm.state.value.requestPreview)
            main { vm.selectSession(b) }
            await { !vm.state.value.loading }
            assertEquals(ChatRequestInspectorAvailability.NOT_PREPARED, vm.state.value.requestInspectorAvailability)
            main { vm.selectSession(a); vm.inspector(true) }
            await { !vm.state.value.loading }
            assertNull(vm.state.value.requestPreview)
            assertTrue(vm.state.value.promptLayers.isEmpty())
            assertEquals(ChatRequestInspectorAvailability.CONTEXT_LOST, viewModel(app, a, ChatRunExecution()).state.value.requestInspectorAvailability)
        } finally {
            resume.complete(Unit)
            main {
                val edit = preferences.edit()
                if (original == null) edit.remove(REQUEST_INSPECTOR_PREFERENCE) else edit.putBoolean(REQUEST_INSPECTOR_PREFERENCE, original)
                edit.apply()
            }
        }
    }

    private fun viewModel(app: MobileAgentApp, id: String, execution: ChatRunExecution): ChatViewModel {
        lateinit var vm: ChatViewModel
        main { vm = ChatViewModel(app, SavedStateHandle(), execution); vm.selectSession(id) }
        await { !vm.state.value.loading && vm.state.value.selectedSessionId == id }
        return vm
    }

    private fun fixture(body: (MobileAgentApp, String, String) -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        val id = UUID.randomUUID().toString()
        val ref = "ownership-fixture-$id"
        container.secrets.put(ref, "synthetic-ownership-test-only".toCharArray())
        val provider = ProviderProfile("owner-provider-$id", "Ownership fixture", ApiFormat.OPENAI_COMPATIBLE,
            "https://example.invalid/v1", secretRef = ref, revision = 1)
        val model = ModelProfile("owner-model-$id", provider.id, ModelRole.CHAT, "fixture",
            setOf("stream", "tools"), contextLimit = 64_000, outputLimit = 1024, revision = 1)
        container.profiles.createProvider(provider)
        container.profiles.createModel(model)
        container.agents.saveWithPrompt(AgentProfile("owner-agent-$id", "Ownership fixture", "pending", model.id,
            revision = 0, contextPolicyJson = "{\"autoCompact\":false}"), "Answer briefly.")
        val snapshot = container.agents.createSnapshot("owner-agent-$id")
        val a = container.conversations.create(snapshot.id, "A ownership fixture").id
        val b = container.conversations.create(snapshot.id, "B ownership fixture").id
        container.conversations.append(b, MessageRole.USER, "B stored message")
        try { body(app, a, b) }
        finally { container.db.execute("DELETE FROM secrets WHERE ref=?", listOf(ref)) }
    }

    private fun main(body: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(body)

    private fun await(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue("Controlled continuation did not settle", condition())
    }
}
