// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import runtime.mobileagent.domain.AgentProfile
import runtime.mobileagent.domain.ApiFormat
import runtime.mobileagent.domain.ModelProfile
import runtime.mobileagent.domain.ModelRole
import runtime.mobileagent.domain.ProviderProfile

@RunWith(AndroidJUnit4::class)
class ProviderRemovalDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as MobileAgentApp
    private val profiles get() = app.container.profiles

    private fun provider(): ProviderProfile {
        app.ensureHostInitialized()
        val id = UUID.randomUUID().toString()
        return profiles.createProvider(ProviderProfile(
            id, "Local fixture", ApiFormat.OPENAI_COMPATIBLE, "https://example.invalid/v1", revision = 1,
        ))
    }

    private fun model(provider: ProviderProfile) = profiles.createModel(ModelProfile(
        id = UUID.randomUUID().toString(), providerId = provider.id, role = ModelRole.CHAT,
        modelId = "local", capabilities = setOf("stream"), contextLimit = 4096, outputLimit = 512, revision = 1,
    ))

    // The ViewModel can run before any Compose window has started snapshot notifications.
    private fun awaitRemoval(vm: ProvidersViewModel) = awaitUiState(
        timeoutMs = 10_000,
        observation = { listOf("deleting=${vm.deleting.value}", "busy=${vm.busy.value}") },
        condition = { !vm.deleting.value },
    )

    private fun remove(vm: ProvidersViewModel, target: ProviderRemoval) {
        instrumentation.runOnMainSync { vm.removeConfirmed(target) }
        awaitRemoval(vm)
    }

    @Test fun clearedOwnerCancelsAQueuedRemovalBeforeEnteringTheTransaction() {
        val record = provider()
        val vm = ProvidersViewModel(app)
        val gate = CountDownLatch(1)
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { worker ->
            worker.executor.execute { gate.await(10, TimeUnit.SECONDS) }
            try {
                instrumentation.runOnMainSync {
                    val owner = androidx.lifecycle.ViewModelStore()
                    owner.put("removal", vm)
                    vm.removeConfirmed(ProviderRemoval.Service(record), worker)
                    assertTrue(vm.deleting.value)
                    owner.clear()
                }
            } finally {
                gate.countDown()
            }
            awaitRemoval(vm)
            assertEquals(record, profiles.getProvider(record.id))
        }
    }

    @Test fun staleOrDuplicateRemovalCannotAffectEitherProvider() {
        val original = provider()
        val other = provider()
        val vm = ProvidersViewModel(app)
        val gate = CountDownLatch(1)
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { worker ->
            worker.executor.execute { gate.await(10, TimeUnit.SECONDS) }
            val newer = original.copy(name = "Updated", revision = 2)
            try {
                instrumentation.runOnMainSync {
                    vm.removeConfirmed(ProviderRemoval.Service(original), worker)
                    assertTrue(vm.deleting.value)
                    vm.removeConfirmed(ProviderRemoval.Service(other), worker)
                }
                profiles.updateProvider(newer)
            } finally {
                gate.countDown()
            }
            awaitRemoval(vm)
            assertEquals(newer, profiles.getProvider(original.id))
            assertEquals(other, profiles.getProvider(other.id))
            assertTrue(vm.providers.contains(newer))
            assertTrue(vm.status.value.isNotBlank())
        }
        remove(vm, ProviderRemoval.Service(other))
        assertNull(profiles.getProvider(other.id))
        assertNotNull(profiles.getProvider(original.id))
    }

    @Test fun changedModelOrMismatchedOwnerIsRejectedAndReferencesAreRechecked() {
        val owner = provider()
        val other = provider()
        val original = model(owner)
        val vm = ProvidersViewModel(app)
        val newer = original.copy(modelId = "edited", revision = 2)
        profiles.updateModel(newer)
        remove(vm, ProviderRemoval.Model(owner, original))
        assertEquals(newer, profiles.getModel(original.id))
        remove(vm, ProviderRemoval.Model(other, newer))
        assertEquals(newer, profiles.getModel(original.id))
        remove(vm, ProviderRemoval.Service(owner))
        assertEquals(owner, profiles.getProvider(owner.id))
        app.container.agents.saveWithPrompt(
            AgentProfile(id = UUID.randomUUID().toString(), name = "Uses fixture", promptRevisionId = "pending",
                chatProfileId = newer.id, revision = 0),
            "Local only",
        )
        remove(vm, ProviderRemoval.Model(owner, newer))
        assertEquals(newer, profiles.getModel(original.id))
        val unused = model(other)
        remove(vm, ProviderRemoval.Model(other, unused))
        assertNull(profiles.getModel(unused.id))
        assertEquals(other, profiles.getProvider(other.id))
    }
}
