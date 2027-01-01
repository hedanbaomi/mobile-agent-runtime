// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent

import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelStore
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import runtime.mobileagent.feature.settings.SearchSaveFeedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import runtime.mobileagent.domain.AgentProfile
import runtime.mobileagent.domain.AgentSearchPermission
import runtime.mobileagent.domain.ApiFormat
import runtime.mobileagent.domain.ModelProfile
import runtime.mobileagent.domain.ModelRole
import runtime.mobileagent.domain.ProviderProfile
import runtime.mobileagent.domain.SecretStatus
import runtime.mobileagent.domain.WebSearchProvider
import runtime.mobileagent.skills.ToolCall
import runtime.mobileagent.skills.ToolResult

/** Tests host authorization against real SQLite/Keystore without dispatching a search request. */
class WebSearchPermissionDeviceTest {
    @Test fun searchSaveIsSingleFlightAndStaleRevisionsCannotRestoreARevokedKey() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        val settings = container.settings
        val provider = WebSearchProvider.EXA
        val previous = settings.webSearchProvider() ?: WebSearchProvider.BRAVE
        org.junit.Assume.assumeTrue(settings.webSearchSecretRef(provider) == null)
        val owner = ViewModelStore()
        try {
            settings.selectWebSearchProvider(provider)
            val revision = settings.webSearchRevision()
            val vm = withContext(Dispatchers.Main) {
                SettingsViewModel(app).also { owner.put("settings", it); it.refreshRuntimeFacts() }
            }
            withTimeout(15_000) {
                withContext(Dispatchers.Main) {
                    while (!vm.uiState(0).searchReady) delay(20)
                    vm.saveWebSearch(provider.id, "test-only-search-value")
                    assertEquals(SearchSaveFeedback.SAVING, vm.uiState(0).searchSaveFeedback)
                    vm.saveWebSearch(provider.id, "another-test-only-value")
                    while (vm.uiState(0).searchSaveFeedback == SearchSaveFeedback.SAVING ||
                        !vm.uiState(0).searchReady) delay(20)
                    assertEquals(SearchSaveFeedback.SAVED, vm.uiState(0).searchSaveFeedback)
                    assertTrue(vm.uiState(0).webSearchEnabled)
                }
            }
            assertEquals(revision + 1, settings.webSearchRevision())
            val beforeRevocation = settings.webSearchRevision()
            val ref = checkNotNull(settings.webSearchSecretRef(provider))
            settings.setWebSearch(null, false, provider)
            container.secrets.inventory().retireIfUnreferenced(ref)
            assertEquals(SearchSaveFeedback.CHANGED,
                saveSearchKey(container, provider, beforeRevocation, "ignored-test-only-value"))
            assertTrue(settings.webSearchSecretRef(provider) == null)
        } finally {
            withContext(Dispatchers.Main) { owner.clear() }
            val ref = settings.webSearchSecretRef(provider)
            settings.setWebSearch(null, false, provider)
            if (ref != null) container.secrets.inventory().retireIfUnreferenced(ref)
            settings.selectWebSearchProvider(previous)
        }
    }

    @Test fun staleToggleCannotRestoreOrDisableAReplacementKey() = verifyStaleBindingAction(clear = false)

    @Test fun staleClearCannotRemoveAReplacementKey() = verifyStaleBindingAction(clear = true)

    private fun verifyStaleBindingAction(clear: Boolean) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        val settings = container.settings
        val provider = WebSearchProvider.EXA
        val previous = settings.webSearchProvider() ?: WebSearchProvider.BRAVE
        org.junit.Assume.assumeTrue(settings.webSearchSecretRef(provider) == null)
        val owner = ViewModelStore()
        try {
            settings.selectWebSearchProvider(provider)
            assertEquals(SearchSaveFeedback.SAVED,
                saveSearchKey(container, provider, settings.webSearchRevision(), "first-test-only"))
            val old = checkNotNull(settings.webSearchSecretRef(provider))
            val revision = settings.webSearchRevision()
            withTimeout(15_000) {
                withContext(Dispatchers.Main) {
                    fun screen(name: String) = SettingsViewModel(app).also {
                        owner.put(name, it)
                        it.refreshRuntimeFacts()
                    }
                    val stale = screen("stale")
                    val writer = screen("writer")
                    while (!stale.uiState(0).searchReady || !writer.uiState(0).searchReady) delay(20)
                    assertTrue(stale.uiState(0).webSearchEnabled)
                    writer.saveWebSearch(provider.id, "replacement-test-only")
                    while (writer.editDrafts.writing.value) delay(20)
                    assertEquals(SearchSaveFeedback.SAVED, writer.uiState(0).searchSaveFeedback)
                    val replacement = checkNotNull(settings.webSearchSecretRef(provider))
                    assertTrue(old != replacement)
                    assertTrue(container.secrets.inventory().status(old) != SecretStatus.ACTIVE)

                    if (clear) stale.clearWebSearch(provider.id) else stale.setWebSearchEnabled(provider.id, false)
                    while (stale.editDrafts.writing.value) delay(20)
                    assertEquals(SearchSaveFeedback.CHANGED, stale.uiState(0).searchSaveFeedback)
                    assertEquals(revision + 1, settings.webSearchRevision())
                    assertTrue(settings.webSearchSecretRef(provider) == replacement)
                    assertTrue(container.secrets.inventory().status(replacement) == SecretStatus.ACTIVE)
                    assertTrue(settings.webSearchEnabled(provider))

                    // A fresh, deliberate action against the replacement must still work.
                    if (clear) writer.clearWebSearch(provider.id) else writer.setWebSearchEnabled(provider.id, false)
                    while (writer.editDrafts.writing.value) delay(20)
                    assertTrue(writer.error.value == null)
                    assertEquals(
                        if (clear) SearchSaveFeedback.REMOVED else SearchSaveFeedback.DISABLED,
                        writer.uiState(0).searchSaveFeedback,
                    )
                    assertEquals(revision + 2, settings.webSearchRevision())
                    assertTrue(!settings.webSearchEnabled(provider))
                    assertTrue(settings.webSearchSecretRef(provider) == (if (clear) null else replacement))
                    assertEquals(!clear, container.secrets.inventory().status(replacement) == SecretStatus.ACTIVE)
                }
            }
        } finally {
            withContext(Dispatchers.Main) { owner.clear() }
            settings.webSearchSecretRef(provider)?.let { ref ->
                settings.setWebSearch(null, false, provider)
                container.secrets.inventory().retireIfUnreferenced(ref)
            }
            settings.selectWebSearchProvider(previous)
        }
    }

    @Test fun rejectedBindingRollsBackTheNewEncryptedRow() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val store = app.container.secrets
        val ref = "search:exa:rollback:${UUID.randomUUID()}"
        val input = "test-only-value".toCharArray()
        val rejection = IllegalStateException("changed selection")
        val failure = runCatching { store.putAndBind(ref, input) { throw rejection } }.exceptionOrNull()
        assertTrue(failure === rejection)
        assertTrue(input.all { it.code == 0 })
        assertTrue(store.inventory().status(ref) == null)
    }

    @Test fun staleProviderCallbacksCannotSaveDisableOrDeleteAnotherServicesKey() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        val oldProvider = container.settings.webSearchProvider() ?: WebSearchProvider.BRAVE
        val oldRef = container.settings.webSearchSecretRef(WebSearchProvider.TAVILY)
        val oldEnabled = container.settings.webSearchEnabled(WebSearchProvider.TAVILY)
        val ref = "search:tavily:device:${UUID.randomUUID()}"
        val owner = ViewModelStore()
        try {
            container.secrets.put(ref, "fixture-not-a-real-api-key".toCharArray())
            container.settings.setWebSearch(ref, true, WebSearchProvider.TAVILY)
            instrumentation.runOnMainSync {
                val vm = SettingsViewModel(app)
                owner.put("settings", vm)
                vm.selectWebSearchProvider("tavily")
                // Label changes synchronously, before the IO-backed facts refresh can complete.
                assertEquals("tavily", vm.uiState(0).webSearchProviderId)
                vm.saveWebSearch("brave", "must-not-be-stored-under-tavily")
                vm.setWebSearchEnabled("brave", false)
                vm.clearWebSearch("brave")
                assertEquals(ref, container.settings.webSearchSecretRef(WebSearchProvider.TAVILY))
                assertTrue(container.settings.webSearchEnabled(WebSearchProvider.TAVILY))
                assertEquals(SearchSaveFeedback.CHANGED, vm.uiState(0).searchSaveFeedback)
            }
        } finally {
            instrumentation.runOnMainSync { owner.clear() }
            container.settings.setWebSearch(oldRef, oldEnabled, WebSearchProvider.TAVILY)
            container.settings.selectWebSearchProvider(oldProvider)
            container.secrets.inventory().retireIfUnreferenced(ref)
        }
    }

    @Test fun frozenOptInAndLiveRevocationGateTheActualHostExecutor() = runBlocking {
        for (provider in listOf(WebSearchProvider.BRAVE, WebSearchProvider.DEEPSEEK)) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        val oldProvider = container.settings.webSearchProvider() ?: WebSearchProvider.BRAVE
        val oldRef = container.settings.webSearchSecretRef(provider)
        val oldEnabled = container.settings.webSearchEnabled(provider)
        val id = UUID.randomUUID().toString()
        val ref = "search:${provider.id}:device:$id"
        try {
            container.secrets.put(ref, "fixture-not-a-real-api-key".toCharArray())
            container.settings.selectWebSearchProvider(provider)
            container.settings.setWebSearch(ref, true)
            container.profiles.createProvider(ProviderProfile(
                id = "provider.$id", name = "Search fixture", apiFormat = ApiFormat.OPENAI_COMPATIBLE,
                baseUrl = "https://example.invalid/v1", secretRef = "fixture:$id", revision = 1,
            ))
            container.profiles.createModel(ModelProfile(
                id = "model.$id", providerId = "provider.$id", role = ModelRole.CHAT,
                modelId = "fixture", capabilities = setOf("tools"), contextLimit = 4096,
                outputLimit = 512, revision = 1,
            ))
            var agent = container.agents.saveWithPrompt(AgentProfile(
                id = "agent.$id", name = "Search fixture", promptRevisionId = "pending",
                chatProfileId = "model.$id", revision = 0,
            ), "Fixture")
            val offSnapshot = container.agents.createSnapshot(agent.id)
            assertTrue(webSearchTools(container, offSnapshot).specs.isEmpty())
            agent = container.agents.saveWithPrompt(agent.copy(
                permissionSettingsJson = AgentSearchPermission.update(agent.permissionSettingsJson, true),
            ), "Fixture")
            // Enabling never broadens an old frozen snapshot.
            assertTrue(webSearchTools(container, offSnapshot).specs.isEmpty())
            val onSnapshot = container.agents.createSnapshot(agent.id)
            val executor = webSearchTools(container, onSnapshot)
            val expectedTools = if (provider == WebSearchProvider.DEEPSEEK) listOf("web_search", "web_fetch") else listOf("web_search")
            assertEquals(expectedTools, executor.specs.map { it.name })
            agent = container.agents.saveWithPrompt(agent.copy(
                permissionSettingsJson = AgentSearchPermission.update(agent.permissionSettingsJson, false),
            ), "Fixture")
            assertTrue(executor.invoke(ToolCall("revoked", "web_search", """{"query":"fixture"}""")) is ToolResult.Denied)
            if (provider == WebSearchProvider.DEEPSEEK) {
                assertTrue(executor.invoke(ToolCall("fetch-revoked", "web_fetch", """{"url":"https://example.com/"}""")) is ToolResult.Denied)
            }
            agent = container.agents.saveWithPrompt(agent.copy(
                permissionSettingsJson = AgentSearchPermission.update(agent.permissionSettingsJson, true),
            ), "Fixture")
            // Disable/re-enable is a new grant; the old executor cannot resume.
            assertTrue(executor.invoke(ToolCall("old-grant", "web_search", """{"query":"fixture"}""")) is ToolResult.Denied)
            if (provider == WebSearchProvider.DEEPSEEK) {
                assertTrue(executor.invoke(ToolCall("fetch-old-grant", "web_fetch", """{"url":"https://example.com/"}""")) is ToolResult.Denied)
            }
            val fresh = webSearchTools(container, container.agents.createSnapshot(agent.id))
            container.settings.selectWebSearchProvider(WebSearchProvider.TAVILY)
            container.settings.selectWebSearchProvider(provider)
            assertTrue(fresh.invoke(ToolCall("old-config", "web_search", """{"query":"fixture"}""")) is ToolResult.Denied)
            if (provider == WebSearchProvider.DEEPSEEK) {
                assertTrue(fresh.invoke(ToolCall("fetch-old-config", "web_fetch", """{"url":"https://example.com/"}""")) is ToolResult.Denied)
            }
        } finally {
            container.settings.setWebSearch(oldRef, oldEnabled, provider)
            container.settings.selectWebSearchProvider(oldProvider)
            container.secrets.inventory().retireIfUnreferenced(ref)
        }
        }
    }
}
