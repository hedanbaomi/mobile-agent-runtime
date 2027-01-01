// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.test.core.app.ActivityScenario
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.asCoroutineDispatcher
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import runtime.mobileagent.domain.AgentProfile
import runtime.mobileagent.domain.ApiFormat
import runtime.mobileagent.domain.ModelProfile
import runtime.mobileagent.domain.ModelRole
import runtime.mobileagent.domain.ProviderProfile

class AgentsConversationRoutingDeviceTest {
    @Test fun guidedReturnSurvivesARejectedDestinationButNeverReplaysOrTransfersToAnotherEditor() {
        val result = AgentSetupReturn()
        ActivityScenario.launch(ComposeTestHostActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                result.start(1L)
                result.saved(1L, "first")
                host.lifecycleScope.launch {
                    result.deliver(host.lifecycle, "other") { error("stale receipt delivered") }
                    result.deliver(host.lifecycle, "first") { false }
                }
                assertEquals("first", result.pending)
            }
            scenario.recreate()
            var accepted = 0
            scenario.onActivity { host ->
                host.lifecycleScope.launch {
                    repeat(2) { result.deliver(host.lifecycle, "first") { accepted++; true } }
                }
                assertEquals(1, accepted)
                check(result.pending == null)
                result.start(2L)
                result.clear()
                result.saved(2L, "abandoned")
                result.saved(3L, "manual")
                check(result.pending == null)
            }
        }
    }

    private fun setupModel(): Pair<MobileAgentApp, String> {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        val suffix = UUID.randomUUID().toString()
        val providerId = "setup-provider-$suffix"
        val modelId = "setup-model-$suffix"
        container.profiles.createProvider(ProviderProfile(providerId, "Setup fixture", ApiFormat.OPENAI_COMPATIBLE,
            "https://example.invalid/v1", secretRef = "absent-$suffix", revision = 1))
        container.profiles.createModel(ModelProfile(modelId, providerId, ModelRole.CHAT, "local",
            setOf("stream"), contextLimit = 4096, outputLimit = 512, revision = 1))
        return app to modelId
    }

    @Test fun coldRestoreOfExistingAgentKeepsTheEditorUnguided() {
        val (app, modelId) = setupModel()
        val id = "restore-agent-${UUID.randomUUID()}"
        app.container.agents.saveWithPrompt(
            AgentProfile(id = id, name = "Restored", promptRevisionId = "pending", chatProfileId = modelId, revision = 0),
            "Local fixture",
        )
        ActivityScenario.launch(ComposeTestHostActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                val handle = SavedStateHandle(mapOf("agents.editorId" to id))
                val restored = AgentsViewModel(app, handle)
                host.viewModelStore.put("restored", restored)
                restored.openGuidedEditor()
                check(restored.state.value.editorOpen)
                assertEquals(id, restored.state.value.editor?.id)
                restored.setupReturn.saved(restored.editorSessionToken(), id)
                check(restored.setupReturn.pending == null)
                restored.closeEditor()
                check(!handle.contains("agents.editorId"))
            }
        }
    }

    @Test fun slowGuidedSaveAcrossRecreationCreatesOnlyOneAgentAndReturnsOnce() {
        val (app, modelId) = setupModel()
        val container = app.container
        val before = container.agents.listOverviews().map { it.id }.toSet()
        val release = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        worker.execute { check(release.await(30, TimeUnit.SECONDS)) }
        worker.asCoroutineDispatcher().use { delayed ->
            ActivityScenario.launch(ComposeTestHostActivity::class.java).use { scenario ->
                lateinit var vm: AgentsViewModel
                try {
                    scenario.onActivity { host ->
                        vm = AgentsViewModel(app, SavedStateHandle(), delayed)
                        host.viewModelStore.put("guided", vm)
                        vm.openGuidedEditor()
                        vm.edit(checkNotNull(vm.state.value.editor).copy(name = "Guided setup", chatModelId = modelId,
                            prompt = "Local fixture"))
                        vm.save()
                        check(vm.saving.value)
                    }
                    scenario.recreate()
                    scenario.onActivity { host ->
                        check(host.viewModelStore["guided"] === vm)
                        vm.reload()
                        check(vm.saving.value)
                        vm.save()
                    }
                } finally { release.countDown() }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
                var saved: String? = null
                while (saved == null && System.nanoTime() < deadline) {
                    scenario.onActivity { saved = vm.setupReturn.pending }
                    if (saved == null) Thread.sleep(10)
                }
                val id = checkNotNull(saved)
                scenario.onActivity {
                    check(!vm.saving.value && vm.state.value.editor == null)
                    assertEquals(id, vm.state.value.selectedAgentId)
                    check(!vm.setupReturn.discard("stale"))
                }
                // The result is already available before the new destination resumes.
                scenario.moveToState(Lifecycle.State.STARTED)
                val accepted = mutableListOf<String>()
                scenario.onActivity { host ->
                    host.lifecycleScope.launch {
                        vm.setupReturn.deliver(host.lifecycle, id) {
                            accepted += id
                            true
                        }
                    }
                    check(accepted.isEmpty())
                    assertEquals(id, vm.setupReturn.pending)
                }
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity {
                    assertEquals(listOf(id), accepted)
                    check(!vm.setupReturn.discard(id))
                }
                assertEquals(listOf(id), container.agents.listOverviews().map { it.id }.filterNot(before::contains))
            }
        }
    }

    @Test
    fun startConversationFromAgentDetailSelectsTheNewSessionInChat() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        val suffix = UUID.randomUUID().toString()
        val providerId = "route-provider-$suffix"
        val modelId = "route-model-$suffix"
        val firstAgentId = "route-agent-a-$suffix"
        val secondAgentId = "route-agent-b-$suffix"
        container.profiles.createProvider(
            ProviderProfile(
                id = providerId, name = "Route fixture", apiFormat = ApiFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://example.invalid/v1", secretRef = "absent-route-$suffix", revision = 1,
            ),
        )
        container.profiles.createModel(
            ModelProfile(
                id = modelId, providerId = providerId, role = ModelRole.CHAT, modelId = "route-fixture",
                capabilities = setOf("stream"), contextLimit = 4096, outputLimit = 512, revision = 1,
            ),
        )
        container.agents.saveWithPrompt(
            AgentProfile(id = firstAgentId, name = "Route A", promptRevisionId = "pending", chatProfileId = modelId, revision = 0),
            "Agent A",
        )
        container.agents.saveWithPrompt(
            AgentProfile(id = secondAgentId, name = "Route B", promptRevisionId = "pending", chatProfileId = modelId, revision = 0),
            "Agent B",
        )
        lateinit var chat: ChatViewModel
        lateinit var agents: AgentsViewModel
        instrumentation.runOnMainSync {
            chat = ChatViewModel(app, SavedStateHandle())
            agents = AgentsViewModel(app, SavedStateHandle())
            chat.selectAgent(firstAgentId)
        }
        val firstSession = checkNotNull(chat.newSession())
        assertEquals(firstAgentId, chat.state.value.selectedAgentId)
        assertEquals(firstSession, chat.state.value.selectedSessionId)
        instrumentation.runOnMainSync {
            agents.select(secondAgentId)
        }
        val created = checkNotNull(agents.createConversation())
        assertNotEquals(firstSession, created)
        instrumentation.runOnMainSync {
            chat.selectSession(created)
        }
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15)
        var loaded = false
        while (!loaded && System.nanoTime() < deadline) {
            instrumentation.runOnMainSync { loaded = !chat.state.value.loading && chat.state.value.selectedSessionId == created }
            if (!loaded) Thread.sleep(10)
        }
        org.junit.Assert.assertTrue("New conversation projection did not load", loaded)
        assertEquals(created, chat.state.value.selectedSessionId)
        assertEquals(secondAgentId, chat.state.value.selectedAgentId)
        assertEquals(created, container.uiPreferences.getString("selected-conversation", null))
        assertNotNull(container.conversations.get(created))
    }
}
