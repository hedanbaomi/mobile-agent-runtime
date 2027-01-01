// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import runtime.mobileagent.domain.ApiFormat
import runtime.mobileagent.domain.ContextLimitMode
import runtime.mobileagent.domain.ModelProfile
import runtime.mobileagent.domain.ModelRole
import runtime.mobileagent.domain.ProviderProfile
import runtime.mobileagent.feature.providers.ProbeOperation
import runtime.mobileagent.feature.providers.ProbePhase
import runtime.mobileagent.provider.CapabilityCheck
import runtime.mobileagent.provider.CapabilityCheckResult
import runtime.mobileagent.provider.CapabilityCheckStatus
import runtime.mobileagent.provider.CapabilityProbeStatus
import runtime.mobileagent.provider.CapabilityReport
import runtime.mobileagent.provider.EmbeddingBatch
import runtime.mobileagent.provider.EmbeddingRequest
import runtime.mobileagent.provider.ModelAdapter
import runtime.mobileagent.provider.ModelEvent
import runtime.mobileagent.provider.ModelRequest
import runtime.mobileagent.provider.ProviderConnectionErrorCode
import runtime.mobileagent.provider.ProviderConnectionResult

/**
 * Exercises [ProvidersViewModel.testConnection] through a scripted adapter.
 * The production HTTP path is not rewritten; the factory is the only test seam.
 */
@RunWith(AndroidJUnit4::class)
class ProvidersViewModelConnectionDeviceTest {
    @Test fun checkSummariesUseTheSelectedLocaleAndPreserveBillingUncertainty() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        fun localized(locale: java.util.Locale) = base.createConfigurationContext(
            android.content.res.Configuration(base.resources.configuration).apply { setLocale(locale) },
        )
        val en = localized(java.util.Locale.US)
        val zh = localized(java.util.Locale.SIMPLIFIED_CHINESE)
        val failure = ProviderConnectionResult.Failure(
            code = ProviderConnectionErrorCode.AUTH_FAILED, retryable = false, charged = false,
        )
        assertTrue(en.providerConnectionSummary(failure).contains("Authentication failed"))
        assertTrue(zh.providerConnectionSummary(failure).contains("认证失败"))
        assertTrue(en.providerCapabilitySummary(CapabilityProbeStatus.PARTIAL, true).contains("charges may apply"))
        assertTrue(zh.providerCapabilitySummary(CapabilityProbeStatus.FAILED, true).contains("可能产生服务商费用"))
        assertTrue(en.providerCapabilitySummary(CapabilityProbeStatus.PROFILE_ONLY, false).contains("No potentially billable"))
        val window = R.plurals.provider_check_saved_context
        assertTrue(en.resources.getQuantityString(window, 1, 1).endsWith("1 token."))
        assertTrue(en.resources.getQuantityString(window, 4096, 4096).endsWith("4096 tokens."))
        assertTrue(zh.resources.getQuantityString(window, 4096, 4096).contains("4096 个词元"))
    }

    @Test
    fun googleProfilesPersistAndChangingAuthRequiresFreshCredentialsWithoutTraffic() {
        val harness = harness(onTest = { error("Saving must not send a request") })
        val vm = harness.vm
        val name = "Google native ${UUID.randomUUID()}"
        assertTrue(vm.saveAndWait(ProviderDraft(name = name, baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            apiFormat = ApiFormat.GOOGLE_AI_STUDIO.name, modelId = "gemini-fixture", apiKey = "SYNTHETIC_GOOGLE_KEY")))
        val saved = vm.providers.single { it.name == name }
        val model = vm.models.single { it.providerId == saved.id }
        assertEquals(ApiFormat.GOOGLE_AI_STUDIO, saved.apiFormat)
        vm.reload()
        assertEquals(saved, vm.providers.single { it.id == saved.id })
        assertFalse(vm.saveAndWait(ProviderDraft(providerId = saved.id, name = saved.name,
            baseUrl = saved.baseUrl, apiFormat = ApiFormat.OPENAI_COMPATIBLE.name, modelId = "")))
        val changed = ProviderDraft(providerId = saved.id, modelProfileId = model.id, name = saved.name,
            baseUrl = "https://aiplatform.googleapis.com/v1/projects/test-project/locations/global/publishers/google",
            apiFormat = ApiFormat.GOOGLE_VERTEX_EXPRESS.name, modelId = "gemini-fixture")
        assertFalse(vm.saveAndWait(changed))
        assertTrue(vm.saveAndWait(changed.copy(apiKey = "SYNTHETIC_VERTEX_EXPRESS_KEY")))
        val vertex = vm.providers.single { it.id == saved.id }
        assertEquals(ApiFormat.GOOGLE_VERTEX_EXPRESS, vertex.apiFormat)
        assertTrue(vertex.secretRef != saved.secretRef)
        assertFalse(vm.saveAndWait(changed.copy(baseUrl = changed.baseUrl.replace("test-project", "PROJECT_ID"), apiKey = "SYNTHETIC_VERTEX_EXPRESS_KEY")))
        assertTrue(vm.status.value.contains("PROJECT_ID"))
        assertFalse(vm.saveAndWait(changed.copy(apiKey = "SYNTHETIC_VERTEX_EXPRESS_KEY", parametersJson = """{"generationConfig":{"contents":[]}}""")))
        assertFalse(vm.saveAndWait(changed.copy(apiKey = "SYNTHETIC_VERTEX_EXPRESS_KEY", role = ModelRole.EMBEDDING)))
        assertTrue(vm.saveAndWait(changed.copy(
            baseUrl = "https://aiplatform.googleapis.com/v1beta1/projects/test-project/locations/global/publishers/google",
            apiFormat = ApiFormat.GOOGLE_VERTEX_EXPRESS.name,
            modelId = "google/gemini-4-argon",
            apiKey = "SYNTHETIC_VERTEX_EXPRESS_KEY",
        )))
    }

    @Test
    fun httpReverseProxySavesAndDestinationChangeRequiresItsOwnKey() {
        val harness = harness(onTest = { error("Saving must not send a request") })
        val initial = harness.vm.providers.single { it.id == harness.vm.models.single { it.id == harness.modelId }.providerId }
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        val auxiliaryRef = "${initial.secretRef}:aux"
        app.container.secrets.put(auxiliaryRef, "SYNTHETIC_AUXILIARY_NOT_REAL".toCharArray())
        app.container.profiles.updateProvider(initial.copy(headerSecretRefs = mapOf("X-Proxy-Token" to auxiliaryRef), revision = initial.revision + 1))
        harness.vm.reload()
        val provider = harness.vm.providers.single { it.id == initial.id }
        assertEquals(mapOf("X-Proxy-Token" to auxiliaryRef), provider.headerSecretRefs)
        val draft = ProviderDraft(providerId = provider.id, name = provider.name,
            baseUrl = "http://192.168.1.20:8080/gateway/v1/", modelId = "")
        assertFalse(harness.vm.saveAndWait(draft))
        assertEquals(provider, harness.vm.providers.single { it.id == provider.id })
        assertTrue(harness.vm.saveAndWait(draft.copy(apiKey = "SYNTHETIC_PROXY_KEY_NOT_REAL")))
        val saved = harness.vm.providers.single { it.id == provider.id }
        assertEquals("http://192.168.1.20:8080/gateway/v1", saved.baseUrl)
        assertTrue(saved.headerSecretRefs.isEmpty())
        assertTrue("A new destination needs a separate primary credential reference", saved.secretRef != provider.secretRef)
        assertFalse("Changing the port is also a new credential destination", harness.vm.saveAndWait(
            draft.copy(baseUrl = "http://192.168.1.20:8081/gateway/v1")))
        assertEquals(saved, harness.vm.providers.single { it.id == provider.id })
    }

    @Test
    fun firstModelWithManualWindowReusesCredentialsAndSkipsTheAdapter() {
        checkFirstModel(ContextLimitMode.MANUAL)
    }

    @Test
    fun firstModelWithAutoWindowReusesCredentialsAndOnlyReadsCatalogMetadata() {
        checkFirstModel(ContextLimitMode.AUTO)
    }

    private fun checkFirstModel(mode: ContextLimitMode) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val providerId = UUID.randomUUID().toString()
        val reference = "fixture-$providerId"
        val provider = ProviderProfile(providerId, "Test provider", ApiFormat.OPENAI_COMPATIBLE,
            "https://example.invalid/v1", secretRef = reference, revision = 1)
        app.container.secrets.put(reference, UUID.randomUUID().toString().toCharArray())
        app.container.profiles.createProvider(provider)
        val adapterCreations = AtomicInteger()
        val paidCalls = AtomicInteger()
        val publicLookups = AtomicInteger()
        fun unexpectedCall(): Nothing {
            paidCalls.incrementAndGet()
            error("Saving the first model must not send a model request")
        }
        val vm = ProvidersViewModel(app, ProviderAdapterFactory {
            adapterCreations.incrementAndGet()
            object : ModelAdapter by ScriptedAdapter(
                onTest = { unexpectedCall() },
                onProbe = { unexpectedCall() },
                onMetadata = { publicLookups.incrementAndGet(); metadata(it) },
            ) {
                override fun stream(request: ModelRequest, secret: CharArray) = unexpectedCall()
                override suspend fun embed(request: EmbeddingRequest, secret: CharArray) = unexpectedCall()
            }
        })
        assertTrue(vm.models.none { it.providerId == providerId })
        assertTrue(vm.saveAndWait(ProviderDraft(providerId = providerId, name = provider.name,
            baseUrl = provider.baseUrl, modelId = "sample-chat", capabilities = setOf("stream", "tools"),
            contextLimitMode = mode, contextLimit = if (mode == ContextLimitMode.MANUAL) "8192" else "")))
        if (mode == ContextLimitMode.AUTO) {
            waitUntil(vm) { vm.models.singleOrNull { it.providerId == providerId }?.contextWindowValue == 1000000 }
        }
        vm.reload()
        val added = vm.models.single { it.providerId == providerId }
        assertEquals("sample-chat", added.modelId)
        assertEquals(ModelRole.CHAT, added.role)
        assertTrue("tools" in added.capabilities)
        assertEquals(reference, vm.providers.single { it.id == providerId }.secretRef)
        val expectedLookups = if (mode == ContextLimitMode.AUTO) 1 else 0
        assertEquals(mode, added.contextLimitMode)
        assertEquals(expectedLookups, adapterCreations.get())
        assertEquals(expectedLookups, publicLookups.get())
        assertEquals(0, paidCalls.get())
    }

    @Test
    fun editingWithBlankModelIdKeepsIdentityAndPersistsOtherChanges() {
        val harness = harness(onTest = { error("No provider request expected") })
        val original = harness.vm.models.single { it.id == harness.modelId }
        val provider = harness.vm.providers.single { it.id == original.providerId }
        val modelCount = harness.vm.models.size
        assertTrue(harness.vm.saveAndWait(ProviderDraft(
            providerId = provider.id, modelProfileId = original.id,
            name = provider.name, baseUrl = provider.baseUrl, modelId = "  ",
            parametersJson = """{"temperature":0.5}""",
            contextLimit = "1024", outputLimit = "64",
            contextLimitMode = runtime.mobileagent.domain.ContextLimitMode.MANUAL,
            outputLimitMode = runtime.mobileagent.domain.OutputLimitMode.MANUAL,
        )))
        val saved = harness.vm.models.single { it.id == original.id }
        assertEquals(modelCount, harness.vm.models.size)
        assertEquals(original.modelId, saved.modelId)
        assertEquals(original.providerId, saved.providerId)
        assertEquals(original.revision + 1, saved.revision)
        assertEquals("""{"temperature":0.5}""", saved.parametersJson)
        assertEquals(provider.secretRef, harness.vm.providers.single { it.id == provider.id }.secretRef)
        assertTrue(harness.vm.status.value.contains(original.modelId))
    }

    @Test
    fun testConnectionMapsTypedAdapterResultsIntoProbeState() {
        val cases = listOf(
            ProviderConnectionResult.Success(latencyMs = 12, charged = true) to ProbePhase.SUCCESS,
            failure(ProviderConnectionErrorCode.AUTH_FAILED, 401) to ProbePhase.FAILURE,
            failure(ProviderConnectionErrorCode.MODEL_NOT_FOUND, 404) to ProbePhase.FAILURE,
            failure(ProviderConnectionErrorCode.ENDPOINT_UNSUPPORTED, 404) to ProbePhase.FAILURE,
            failure(ProviderConnectionErrorCode.RATE_LIMITED, 429, retryable = true) to ProbePhase.FAILURE,
            failure(ProviderConnectionErrorCode.TIMEOUT, retryable = true, charged = true) to ProbePhase.FAILURE,
            failure(ProviderConnectionErrorCode.NETWORK_UNREACHABLE, retryable = true) to ProbePhase.FAILURE,
            failure(ProviderConnectionErrorCode.INVALID_RESPONSE, charged = true) to ProbePhase.FAILURE,
        )
        cases.forEach { (result, phase) ->
            val harness = harness(onTest = { result })
            harness.vm.testConnection(harness.modelId, approved = true)
            waitUntil(harness.vm) { harness.vm.probeState.value.phase == phase }
            val state = harness.vm.probeState.value
            assertEquals(ProbeOperation.CONNECTION, state.operation)
            assertEquals(phase, state.phase)
            assertNotNull(state.connection)
            if (result is ProviderConnectionResult.Success) {
                assertTrue(state.connection!!.success)
                assertEquals(12L, state.connection!!.latencyMs)
            } else {
                val failure = result as ProviderConnectionResult.Failure
                assertFalse(state.connection!!.success)
                assertEquals(failure.code, state.connection!!.error)
                assertEquals(failure.httpStatus, state.connection!!.httpStatus)
            }
        }
    }

    @Test
    fun partialToolRateLimitKeepsStreamAndConnectionSuccess() {
        val harness = harness(
            onTest = { ProviderConnectionResult.Success(latencyMs = 9, charged = true) },
            onProbe = {
                CapabilityReport(
                    modelId = it.modelId,
                    supportsStream = true,
                    supportsTools = false,
                    supportsImages = false,
                    source = "scripted-limited",
                    probedAt = "2026-09-02T00:00:00Z",
                    charged = true,
                    status = CapabilityProbeStatus.PARTIAL,
                    checks = listOf(
                        CapabilityCheckResult(CapabilityCheck.STREAM, CapabilityCheckStatus.VERIFIED, 200),
                        CapabilityCheckResult(CapabilityCheck.TOOLS, CapabilityCheckStatus.FAILED, 429),
                    ),
                )
            },
        )
        harness.vm.testConnection(harness.modelId, approved = true)
        waitUntil(harness.vm) { harness.vm.probeState.value.connection?.success == true }
        harness.vm.probe(harness.modelId, approved = true)
        waitUntil(harness.vm) { harness.vm.probeState.value.phase == ProbePhase.PARTIAL }
        val result = harness.vm.probeState.value
        assertTrue(result.connection!!.success)
        assertTrue(result.charged)
        assertEquals(CapabilityCheckStatus.VERIFIED, result.checks.first().status)
        assertEquals(ProviderConnectionErrorCode.RATE_LIMITED, result.error)
    }

    @Test
    fun capabilityPartialDoesNotRewriteConnectionSuccess() {
        val harness = harness(
            onTest = { ProviderConnectionResult.Success(latencyMs = 9, charged = true) },
            onProbe = {
                CapabilityReport(
                    modelId = it.modelId,
                    supportsStream = true,
                    supportsTools = false,
                    supportsImages = false,
                    source = "scripted-partial",
                    probedAt = "2026-09-02T00:00:00Z",
                    charged = true,
                    status = CapabilityProbeStatus.PARTIAL,
                    checks = listOf(
                        CapabilityCheckResult(CapabilityCheck.TOOLS, CapabilityCheckStatus.UNSUPPORTED, 404),
                    ),
                )
            },
        )
        harness.vm.testConnection(harness.modelId, approved = true)
        waitUntil(harness.vm) { harness.vm.probeState.value.connection?.success == true }
        harness.vm.probe(harness.modelId, approved = true)
        waitUntil(harness.vm) { harness.vm.probeState.value.operation == ProbeOperation.CAPABILITY && harness.vm.probeState.value.phase == ProbePhase.PARTIAL }
        assertTrue(harness.vm.probeState.value.connection!!.success)
        assertEquals(ProbePhase.PARTIAL, harness.vm.probeState.value.phase)
        assertEquals(
            ProviderConnectionErrorCode.MODEL_NOT_FOUND,
            probeFailureCode(
                listOf(
                    runtime.mobileagent.feature.providers.ProbeCheckUi(CapabilityCheck.METADATA, CapabilityCheckStatus.FAILED, null),
                    runtime.mobileagent.feature.providers.ProbeCheckUi(CapabilityCheck.STREAM, CapabilityCheckStatus.FAILED, 404),
                ),
            ),
        )
    }

    /** Instrumentation runs on a test thread. Wait for the same path used by the editor. */
    private fun ProvidersViewModel.saveAndWait(draft: ProviderDraft): Boolean =
        kotlinx.coroutines.runBlocking { saveDraft(draft) }

    @Test
    fun queuedSaveDoesNotReplaceAnotherWindowsNewerModelOrKey() {
        val (vm, id) = harness(onTest = { error("Unexpected provider traffic") })
        val original = vm.models.single { it.id == id }
        val provider = vm.providers.single { it.id == original.providerId }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as MobileAgentApp
        val draft = ProviderDraft(
            providerId = provider.id, modelProfileId = id, name = provider.name, baseUrl = provider.baseUrl,
            modelId = "queued", apiKey = "synthetic-replacement", contextLimitMode = ContextLimitMode.MANUAL,
        )
        val hold = CountDownLatch(1)
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            worker.executor.execute { hold.await(10, TimeUnit.SECONDS) }
            instrumentation.runOnMainSync {
                vm.beginEdit(provider, original)
                vm.saveFromEditor(draft, worker)
                assertTrue(vm.saving.value)
            }
            val external = original.copy(modelId = "external", revision = original.revision + 1)
            app.container.profiles.updateModel(external)
            hold.countDown()
            waitUntil(vm) { !vm.saving.value && vm.editorResult.value != null }
            assertEquals(null, vm.editorResult.value?.providerId)
            assertEquals(provider, app.container.profiles.getProvider(provider.id))
            assertEquals("external", app.container.profiles.getModel(original.id)?.modelId)
            val refreshed = vm.models.single { it.id == original.id }
            assertEquals("external", refreshed.modelId)
            instrumentation.runOnMainSync {
                vm.editorResult.value = null
                vm.saveFromEditor(draft, worker)
            }
            waitUntil(vm) { !vm.saving.value && vm.editorResult.value != null }
            assertEquals(null, vm.editorResult.value?.providerId)
            instrumentation.runOnMainSync {
                vm.editorResult.value = null
                vm.endEdit()
                vm.beginEdit(provider, refreshed)
                vm.saveFromEditor(draft.copy(apiKey = "", modelId = "deliberate-edit"), worker)
            }
            waitUntil(vm) { !vm.saving.value && vm.editorResult.value != null }
            assertEquals(provider.id, vm.editorResult.value?.providerId)
            assertEquals("deliberate-edit", app.container.profiles.getModel(original.id)?.modelId)
        } finally {
            hold.countDown()
            worker.close()
        }
    }

    @Test
    fun editorSaveYieldsTheMainThreadAndPublishesOnlyOneReceipt() {
        val (vm, _) = harness(onTest = { error("Unexpected provider traffic") })
        val name = "async-" + UUID.randomUUID()
        val draft = ProviderDraft(
            name = name, baseUrl = "https://example.invalid/v1", modelId = "demo",
            apiKey = "synthetic-fixture", contextLimitMode = ContextLimitMode.MANUAL,
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val hold = CountDownLatch(1)
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            worker.executor.execute { hold.await(10, TimeUnit.SECONDS) }
            instrumentation.runOnMainSync {
                vm.saveFromEditor(draft, worker, guided = true)
                vm.saveFromEditor(draft, worker)
            }
            instrumentation.runOnMainSync {
                assertTrue(vm.saving.value)
                assertEquals(null, vm.editorResult.value)
                assertFalse(vm.providers.any { it.name == name })
            }
            hold.countDown()
            waitUntil(vm, 10_000) { !vm.saving.value }
            val saved = vm.providers.single { it.name == name }
            assertEquals(saved.id, vm.editorResult.value?.providerId)
            assertTrue(vm.editorResult.value?.configuredChat == true)
            assertTrue(vm.editorResult.value?.returnToChat == true)
            instrumentation.runOnMainSync {
                vm.saveFromEditor(draft, worker)
                assertFalse(vm.saving.value)
            }
            vm.reload()
            assertEquals(1, vm.providers.count { it.name == name })
        } finally {
            hold.countDown()
            worker.close()
        }
    }

    @Test
    fun restoredEditorWithNoInMemoryBaselineCannotAdoptAnotherRevision() {
        val (vm, id) = harness(onTest = { error("Unexpected provider traffic") })
        val original = vm.models.single { it.id == id }
        val provider = vm.providers.single { it.id == original.providerId }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as MobileAgentApp
        val restored = ProviderDraft(
            providerId = provider.id, modelProfileId = id, name = provider.name, baseUrl = provider.baseUrl,
            modelId = "stale-form", contextLimitMode = ContextLimitMode.MANUAL,
        )
        // The navigation state restored a draft, but the newly created ViewModel never opened it.
        instrumentation.runOnMainSync { vm.saveFromEditor(restored) }
        waitUntil(vm) { !vm.saving.value && vm.editorResult.value != null }
        assertEquals(null, vm.editorResult.value?.providerId)
        assertEquals(original, app.container.profiles.getModel(id))
        assertEquals(provider, app.container.profiles.getProvider(provider.id))
    }

    @Test
    fun editorOnlyReturnsToChatForTheSuccessfulGuidedChatWrite() {
        assertFalse(ProviderEditorResult(null, configuredChat = true, guided = true).returnToChat)
        assertFalse(ProviderEditorResult("provider", configuredChat = false, guided = true).returnToChat)
        assertFalse(ProviderEditorResult("provider", configuredChat = true).returnToChat)
        assertTrue(ProviderEditorResult("provider", configuredChat = true, guided = true).returnToChat)
    }

    @Test
    fun staleEditorCannotRecreateADeletedModelAndCanRetryAfterFailure() {
        val (vm, id) = harness(onTest = { error("Unexpected provider traffic") })
        val original = vm.models.single { it.id == id }
        val provider = vm.providers.single { it.id == original.providerId }
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        assertTrue(app.container.profiles.deleteModel(id))
        val stale = ProviderDraft(
            providerId = provider.id, modelProfileId = id, name = provider.name,
            modelId = original.modelId, baseUrl = provider.baseUrl, apiKey = "synthetic-replacement",
            contextLimitMode = ContextLimitMode.MANUAL,
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            vm.beginEdit(provider, original)
            vm.saveFromEditor(stale)
        }
        waitUntil(vm) { !vm.saving.value && vm.editorResult.value != null }
        assertEquals(null, vm.editorResult.value?.providerId)
        assertFalse(vm.status.value.contains(stale.apiKey))
        assertEquals(provider, app.container.profiles.getProvider(provider.id))
        assertTrue(app.container.profiles.listModels(provider.id).isEmpty())
        instrumentation.runOnMainSync {
            vm.editorResult.value = null
            vm.endEdit()
            vm.beginEdit(provider, null)
            vm.saveFromEditor(stale.copy(modelProfileId = null, apiKey = ""))
        }
        waitUntil(vm) { !vm.saving.value && vm.editorResult.value != null }
        assertEquals(provider.id, vm.editorResult.value?.providerId)
        assertEquals(1, app.container.profiles.listModels(provider.id).size)
    }

    @Test
    fun retryFailureThenSuccessUpdatesTypedState() {
        var calls = 0
        val harness = harness(
            onTest = {
                calls += 1
                if (calls == 1) {
                    failure(ProviderConnectionErrorCode.AUTH_FAILED, 401)
                } else {
                    ProviderConnectionResult.Success(latencyMs = 4, charged = true)
                }
            },
        )
        harness.vm.testConnection(harness.modelId, approved = true)
        waitUntil(harness.vm) { harness.vm.probeState.value.connection?.success == false }
        assertEquals(ProviderConnectionErrorCode.AUTH_FAILED, harness.vm.probeState.value.connection?.error)
        harness.vm.testConnection(harness.modelId, approved = true)
        waitUntil(harness.vm) { harness.vm.probeState.value.connection?.success == true }
        assertEquals(ProbePhase.SUCCESS, harness.vm.probeState.value.phase)
        assertEquals(2, calls)
    }

    @Test
    fun switchingModelDropsStaleGenerationResult() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val slowRef = "secret-slow-$suffix"
        val fastRef = "secret-fast-$suffix"
        app.container.secrets.put(slowRef, "sk-test".toCharArray())
        app.container.secrets.put(fastRef, "sk-test".toCharArray())
        val slowProvider = ProviderProfile(
            id = "provider-slow-$suffix",
            name = "Slow",
            apiFormat = ApiFormat.OPENAI_COMPATIBLE,
            baseUrl = "https://example.invalid/v1",
            secretRef = slowRef,
            revision = 1,
        )
        val fastProvider = slowProvider.copy(id = "provider-fast-$suffix", name = "Fast", secretRef = fastRef)
        val slowModel = ModelProfile(
            id = "model-slow-$suffix",
            providerId = slowProvider.id,
            role = ModelRole.CHAT,
            modelId = "slow-model",
            capabilities = setOf("stream"),
            contextLimit = 1024,
            outputLimit = 64,
            revision = 1,
        )
        val fastModel = slowModel.copy(
            id = "model-fast-$suffix",
            providerId = fastProvider.id,
            modelId = "fast-model",
        )
        app.container.profiles.createProvider(slowProvider)
        app.container.profiles.createProvider(fastProvider)
        app.container.profiles.createModel(slowModel)
        app.container.profiles.createModel(fastModel)
        val started = CountDownLatch(1)
        val vm = ProvidersViewModel(
            app,
            ProviderAdapterFactory { provider ->
                ScriptedAdapter(
                    onTest = { profile ->
                        if (profile.id == slowModel.id) {
                            started.countDown()
                            delay(400)
                            failure(ProviderConnectionErrorCode.AUTH_FAILED, 401)
                        } else {
                            ProviderConnectionResult.Success(latencyMs = 3, charged = true)
                        }
                    },
                )
            },
        )
        vm.testConnection(slowModel.id, approved = true)
        assertTrue(started.await(2, TimeUnit.SECONDS))
        vm.testConnection(fastModel.id, approved = true)
        waitUntil(vm) { vm.probeState.value.connection?.success == true }
        assertEquals(fastModel.id, vm.probeState.value.modelId)
        assertEquals(ProbePhase.SUCCESS, vm.probeState.value.phase)
        assertTrue(vm.probeState.value.connection!!.success)
    }

    @Test
    fun staleConfirmationCannotSendToAnEditedProfileEvenWithTheSameId() {
        val dispatches = AtomicInteger()
        val (vm, id) = harness(
            onTest = { dispatches.incrementAndGet(); error("unapproved connection") },
            onProbe = { dispatches.incrementAndGet(); error("unapproved probe") },
        )
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        val oldModel = vm.models.single { it.id == id }
        val oldProvider = vm.providers.single { it.id == oldModel.providerId }
        val displayed = ProviderCheckSelection(oldProvider, oldModel)
        app.container.profiles.updateModel(oldModel.copy(modelId = "replacement", revision = oldModel.revision + 1))
        vm.testConnection(id, approved = true, confirmed = displayed)
        assertFalse(vm.busy.value)
        assertEquals(ProviderConnectionErrorCode.CONFIG_INVALID, vm.probeState.value.error)
        assertFalse(vm.probeState.value.charged)
        assertEquals("replacement", vm.models.single { it.id == id }.modelId)
        // A stale callback must also fail after a reload replaces the view model's list.
        vm.clearProbe()
        vm.probe(id, approved = true, confirmed = displayed)
        assertFalse(vm.busy.value)
        assertEquals(ProviderConnectionErrorCode.CONFIG_INVALID, vm.probeState.value.error)
        assertFalse(vm.probeState.value.charged)
        assertEquals(0, dispatches.get())
    }

    @Test
    fun savedAutoWindowUsesAdapterMetadataAndPersistsProvenance() {
        val catalogReady = kotlinx.coroutines.CompletableDeferred<Unit>()
        val harness = harness(
            onTest = { error("Saving must not send a paid request") },
            onMetadata = { catalogReady.await(); metadata(it) },
        )
        val model = harness.vm.models.single { it.id == harness.modelId }
        val provider = harness.vm.providers.single { it.id == model.providerId }
        assertTrue(harness.vm.saveAndWait(ProviderDraft(
            providerId = provider.id, modelProfileId = model.id, name = provider.name,
            baseUrl = provider.baseUrl, modelId = model.modelId,
        )))
        // ProvidersRoute closes any lingering operation after the editor saves.
        harness.vm.clearProbe()
        val statusAfterSave = harness.vm.status.value
        catalogReady.complete(Unit)
        waitUntil(harness.vm) { harness.vm.models.single { it.id == model.id }.contextWindowValue == 1000000 }
        assertEquals(statusAfterSave, harness.vm.status.value)
        val saved = harness.vm.models.single { it.id == model.id }
        assertEquals(runtime.mobileagent.domain.ContextLimitSource.PROVIDER_METADATA, saved.contextWindowSource)
        assertEquals(runtime.mobileagent.domain.contextWindowTarget(provider.id, provider.baseUrl, model.modelId), saved.contextWindowTarget)
    }

    @Test
    fun connectionRefreshesPreviouslySavedUnknownWindow() {
        val harness = harness(
            onTest = { ProviderConnectionResult.Success(7, true) },
            onMetadata = { metadata(it) },
        )
        harness.vm.testConnection(harness.modelId, approved = true)
        waitUntil(harness.vm) { !harness.vm.busy.value && harness.vm.models.single { it.id == harness.modelId }.contextWindowValue == 1000000 }
        assertEquals(ProbePhase.SUCCESS, harness.vm.probeState.value.phase)
    }

    @Test
    fun delayedCatalogCannotOverwriteManualWindow() {
        val started = CountDownLatch(1)
        val harness = harness(
            onTest = { ProviderConnectionResult.Success(7, true) },
            onMetadata = { started.countDown(); delay(400); metadata(it) },
        )
        harness.vm.testConnection(harness.modelId, approved = true)
        assertTrue(started.await(2, TimeUnit.SECONDS))
        waitUntil(harness.vm) { !harness.vm.busy.value }
        val model = harness.vm.models.single { it.id == harness.modelId }
        val provider = harness.vm.providers.single { it.id == model.providerId }
        assertTrue(harness.vm.saveAndWait(ProviderDraft(
            providerId = provider.id, modelProfileId = model.id, name = provider.name,
            baseUrl = provider.baseUrl, modelId = model.modelId,
            contextLimitMode = runtime.mobileagent.domain.ContextLimitMode.MANUAL, contextLimit = "8192",
        )))
        Thread.sleep(500)
        harness.vm.reload()
        val saved = harness.vm.models.single { it.id == model.id }
        assertEquals(runtime.mobileagent.domain.ContextLimitMode.MANUAL, saved.contextLimitMode)
        assertEquals(8192, saved.contextLimit)
        assertEquals(null, saved.contextWindowValue)
    }

    @Test
    fun unrelatedOfflineSaveKeepsTrustedCatalogWindowAndSource() {
        var online = true
        val harness = harness(
            onTest = { ProviderConnectionResult.Success(7, true) },
            onMetadata = { if (online) metadata(it) else null },
        )
        harness.vm.testConnection(harness.modelId, approved = true)
        waitUntil(harness.vm) { !harness.vm.busy.value && harness.vm.models.single { it.id == harness.modelId }.contextWindowValue == 1000000 }
        online = false
        val model = harness.vm.models.single { it.id == harness.modelId }
        val provider = harness.vm.providers.single { it.id == model.providerId }
        assertTrue(harness.vm.saveAndWait(ProviderDraft(
            providerId = provider.id, modelProfileId = model.id, name = "Renamed offline",
            baseUrl = provider.baseUrl, modelId = model.modelId,
        )))
        Thread.sleep(100)
        harness.vm.reload()
        val saved = harness.vm.models.single { it.id == model.id }
        assertEquals(1000000, saved.contextWindowValue)
        assertEquals(runtime.mobileagent.domain.ContextLimitSource.PROVIDER_METADATA, saved.contextWindowSource)
        assertEquals(model.contextWindowCheckedAt, saved.contextWindowCheckedAt)
    }

    @Test
    fun catalogTimeoutDoesNotRewriteSuccessfulConnection() {
        val returned = CountDownLatch(1)
        val harness = harness(
            onTest = { ProviderConnectionResult.Success(7, true) },
            onMetadata = {
                try { kotlinx.coroutines.withTimeout(1) { delay(50); metadata(it) } }
                finally { returned.countDown() }
            },
        )
        harness.vm.testConnection(harness.modelId, approved = true)
        waitUntil(harness.vm) { !harness.vm.busy.value && harness.vm.probeState.value.phase != ProbePhase.IDLE }
        assertTrue(returned.await(2, TimeUnit.SECONDS))
        assertEquals(ProbePhase.SUCCESS, harness.vm.probeState.value.phase)
    }

    @Test
    fun viewModelDeadlineStopsBothHungOperationsWithoutReplay() {
        val calls = AtomicInteger()
        suspend fun hang(): Nothing {
            calls.incrementAndGet()
            kotlinx.coroutines.awaitCancellation()
        }
        val (vm, modelId) = harness(onTest = { hang() }, onProbe = { hang() }, deadlineMs = 150)
        vm.testConnection(modelId, approved = true)
        waitUntil(vm) { !vm.busy.value }
        assertEquals(ProbePhase.FAILURE, vm.probeState.value.phase)
        assertEquals(ProviderConnectionErrorCode.TIMEOUT, vm.probeState.value.connection?.error)
        assertTrue(vm.probeState.value.charged)
        vm.probe(modelId, approved = true)
        waitUntil(vm) { !vm.busy.value }
        assertEquals(ProbePhase.FAILURE, vm.probeState.value.phase)
        assertEquals(ProbeOperation.CAPABILITY, vm.probeState.value.operation)
        assertEquals(ProviderConnectionErrorCode.TIMEOUT, vm.probeState.value.error)
        assertTrue(vm.probeState.value.charged)
        assertEquals(2, calls.get())
    }

    @Test
    fun cancellingCapabilityProbeReleasesUiAndDoesNotReplaceNextConnection() {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val (vm, modelId) = harness(
            onTest = { ProviderConnectionResult.Success(latencyMs = 3, charged = true) },
            onProbe = {
                started.countDown()
                try {
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    cancelled.countDown()
                }
            },
        )
        vm.testConnection(modelId, approved = true)
        waitUntil(vm) { !vm.busy.value }
        assertTrue(vm.status.value.isNotBlank())
        vm.probe(modelId, approved = false)
        assertTrue(vm.status.value.isNotBlank())
        vm.probe(modelId, approved = true)
        assertTrue(started.await(2, TimeUnit.SECONDS))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            assertTrue(vm.status.value.isBlank())
            vm.clearProbe()
            assertTrue(vm.status.value.isBlank())
            assertFalse(vm.busy.value)
            assertEquals(ProbePhase.IDLE, vm.probeState.value.phase)
            vm.testConnection(modelId, approved = true)
        }
        assertTrue(cancelled.await(2, TimeUnit.SECONDS))
        waitUntil(vm) { !vm.busy.value }
        assertEquals(ProbePhase.SUCCESS, vm.probeState.value.phase)
        assertEquals(ProbeOperation.CONNECTION, vm.probeState.value.operation)
    }

    private fun metadata(model: ModelProfile) = runtime.mobileagent.provider.ContextWindowMetadata(
        1000000, runtime.mobileagent.domain.contextWindowTarget(model.providerId, "https://example.invalid/v1", model.modelId),
        java.time.Instant.now().toString(), "scripted public metadata",
    )

    private fun harness(
        onTest: suspend (ModelProfile) -> ProviderConnectionResult,
        onProbe: suspend (ModelProfile) -> CapabilityReport = { error("probe unused") },
        onMetadata: suspend (ModelProfile) -> runtime.mobileagent.provider.ContextWindowMetadata? = { null },
        deadlineMs: Long? = null,
    ): Harness {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val secretRef = "secret-connection-$suffix"
        app.container.secrets.put(secretRef, "sk-test".toCharArray())
        val provider = ProviderProfile(
            id = "provider-connection-$suffix",
            name = "Scripted",
            apiFormat = ApiFormat.OPENAI_COMPATIBLE,
            baseUrl = "https://example.invalid/v1",
            secretRef = secretRef,
            revision = 1,
        )
        val model = ModelProfile(
            id = "model-connection-$suffix",
            providerId = provider.id,
            role = ModelRole.CHAT,
            modelId = "scripted-model",
            capabilities = setOf("stream", "tools"),
            contextLimitMode = runtime.mobileagent.domain.ContextLimitMode.AUTO,
            contextLimit = 1024,
            outputLimit = 64,
            revision = 1,
        )
        app.container.profiles.createProvider(provider)
        app.container.profiles.createModel(model)
        val factory = ProviderAdapterFactory { ScriptedAdapter(onTest, onProbe, onMetadata) }
        val vm = if (deadlineMs == null) ProvidersViewModel(app, factory)
            else ProvidersViewModel(app, factory, deadlineMs, deadlineMs)
        return Harness(vm, model.id)
    }

    /**
     * Waits for [condition] and, on timeout or on a failing condition, reports the observed
     * ViewModel state instead of a bare "timed out". The previous silent timeout hid whether the
     * row was missing, the connection had stalled, or a recorded status/error explained it.
     */
    private fun waitUntil(
        vm: ProvidersViewModel,
        timeoutMs: Long = 5_000,
        condition: () -> Boolean,
    ) = awaitUiState(
        timeoutMs = timeoutMs,
        observation = { vm.diagnostics() },
        condition = condition,
    )

    private fun ProvidersViewModel.diagnostics(): List<String> = listOf(
        "busy=${busy.value}",
        "status=\"${status.value}\"",
        "probe.phase=${probeState.value.phase} operation=${probeState.value.operation} " +
            "modelId=${probeState.value.modelId} error=${probeState.value.error} " +
            "connectionSuccess=${probeState.value.connection?.success} " +
            "connectionError=${probeState.value.connection?.error}",
        "in-memory providers=${providers.size} models=${models.size}",
    )

    private fun failure(
        code: ProviderConnectionErrorCode,
        httpStatus: Int? = null,
        retryable: Boolean = false,
        charged: Boolean = false,
    ) = ProviderConnectionResult.Failure(
        code = code,
        httpStatus = httpStatus,
        retryable = retryable,
        charged = charged,
    )

    private data class Harness(val vm: ProvidersViewModel, val modelId: String)

    private class ScriptedAdapter(
        private val onTest: suspend (ModelProfile) -> ProviderConnectionResult,
        private val onProbe: suspend (ModelProfile) -> CapabilityReport = { error("probe unused") },
        private val onMetadata: suspend (ModelProfile) -> runtime.mobileagent.provider.ContextWindowMetadata? = { null },
    ) : ModelAdapter {
        override suspend fun contextWindowMetadata(profile: ModelProfile) = onMetadata(profile)

        override suspend fun probe(profile: ModelProfile): CapabilityReport = onProbe(profile)

        override suspend fun testConnection(
            profile: ModelProfile,
            secret: CharArray,
            operationId: String,
        ): ProviderConnectionResult = onTest(profile)

        override fun stream(request: ModelRequest, secret: CharArray): Flow<ModelEvent> = emptyFlow()

        override suspend fun embed(request: EmbeddingRequest, secret: CharArray): EmbeddingBatch =
            EmbeddingBatch(emptyList(), 0)
    }
}
