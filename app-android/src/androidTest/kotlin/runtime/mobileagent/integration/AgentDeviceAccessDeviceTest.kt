// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.integration

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import runtime.mobileagent.*
import runtime.mobileagent.data.AuditRepository
import runtime.mobileagent.data.AuthorityPolicyRepository
import runtime.mobileagent.domain.*
import runtime.mobileagent.domain.Authority
import runtime.mobileagent.domain.DangerousMode
import runtime.mobileagent.domain.WorkspaceBackendType
import runtime.mobileagent.skills.ToolCall
import runtime.mobileagent.skills.ToolResult
import runtime.mobileagent.skills.tooling.*
import runtime.mobileagent.tooling.*
import runtime.mobileagent.workspace.CanonicalWorkspaceSink

/** Real VM/SQLite and production factory boundaries; synthetic transports never run a command. */
@RunWith(AndroidJUnit4::class)
class AgentDeviceAccessDeviceTest {
    @Test fun firstAgentFullDeviceConfirmationPreservesDirectoryAndCommitsOnlyAfterSave() {
        val f = fixture()
        val vm = f.editor()
        var targetId: String? = null
        replace(vm, "canonicalWorkspaceSink", object : CanonicalWorkspaceSink by f.app.container.runtimeIntegration {
            override suspend fun openFullDeviceFiles(authority: Authority, request: FullDeviceFilesRequest,
                plan: WorkspaceIntentPlan, target: WorkspaceTarget): WorkspaceAccessResult {
                assertTrue("Agent save reattachment must run off Main",
                    android.os.Looper.myLooper() != android.os.Looper.getMainLooper())
                assertEquals(Authority.SHIZUKU, authority)
                assertNotNull(f.app.container.agents.get(requireNotNull(target.agentId)))
                assertFalse(plan.setAgentDefault)
                assertFalse(plan.bindThread)
                assertTrue(plan.grantRequired)
                assertTrue(request.confirmedByUser)
                targetId = target.agentId
                return success(request.workspaceId)
            }
        })
        vm.stageWorkspaceDraft(WorkspaceDraft(RuntimeIntegration.INTERNAL_WORKSPACE_ID, "Internal", true))
        assertTrue(vm.stageFullDeviceFiles())
        assertTrue(vm.hasPendingFullDeviceFiles())
        assertNull(targetId)
        assertEquals(RuntimeIntegration.INTERNAL_WORKSPACE_ID, vm.state.value.editor?.defaultWorkspaceId)
        val saved = runBlocking { vm.saveAndAwait() }
        assertTrue(vm.state.value.error, saved)
        assertEquals(vm.state.value.selectedAgentId, targetId)
        assertFalse(vm.hasPendingFullDeviceFiles())
        assertEquals(RuntimeIntegration.INTERNAL_WORKSPACE_ID,
            f.app.container.threadWorkspacePort.agentWorkspaceDefault(requireNotNull(targetId))?.workspaceId)
    }

    @Test fun asynchronousSaveKeepsMainResponsiveAndFreezesDraftUntilCommitCompletes() = runBlocking {
        val f = fixture()
        val vm = f.editor()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var commits = 0
        replace(vm, "canonicalWorkspaceSink", object : CanonicalWorkspaceSink by f.app.container.runtimeIntegration {
            override suspend fun commitDraft(draft: WorkspaceDraft, agentId: String): WorkspaceAccessResult {
                assertTrue(android.os.Looper.myLooper() != android.os.Looper.getMainLooper())
                commits++
                entered.complete(Unit)
                release.await()
                return f.app.container.runtimeIntegration.commitDraft(draft, agentId)
            }
        })
        vm.stageWorkspaceDraft(WorkspaceDraft(RuntimeIntegration.INTERNAL_WORKSPACE_ID, "Internal", true))
        val original = requireNotNull(vm.state.value.editor)
        withContext(Dispatchers.Main) { vm.save() }
        try {
            withTimeout(5_000) { entered.await() }
            // A still-pending IO operation must not block another Main dispatch.
            withContext(Dispatchers.Main) {
                assertTrue(vm.saving.value)
                vm.edit(original.copy(name = "Unexpected concurrent edit"))
                vm.closeEditor()
                vm.save()
                assertEquals(original, vm.state.value.editor)
                assertNotNull(vm.pendingWorkspaceDraft())
            }
        } finally {
            release.complete(Unit)
        }
        withTimeout(5_000) {
            while (withContext(Dispatchers.Main) { vm.saving.value }) delay(10)
        }
        assertEquals(1, commits)
        assertNull(vm.state.value.error)
        assertNull(vm.state.value.editor)
        assertNull(vm.pendingWorkspaceDraft())
        assertNotNull(f.app.container.agents.get(requireNotNull(vm.state.value.selectedAgentId)))
    }

    @Test fun cancellationStaleEditorAndChangedConsentCannotCreateAccess() {
        val f = fixture()
        val vm = f.editor()
        val before = f.app.container.agents.list().map { it.id }.toSet()
        val old = vm.editorSessionToken()
        assertTrue(vm.stageFullDeviceFiles())
        vm.closeEditor()
        assertFalse(vm.hasPendingFullDeviceFiles())
        vm.openEditor(null)
        assertFalse(vm.stageFullDeviceFiles(old))
        vm.edit(requireNotNull(vm.state.value.editor).copy(name = "Consent fixture", chatModelId = f.modelId))
        assertTrue(vm.stageFullDeviceFiles())
        f.consent = f.consent.copy(revision = f.consent.revision + 1)
        assertFalse(runBlocking { vm.saveAndAwait() })
        assertEquals(AgentEditorIssue.DEVICE_CHANGED.code, vm.state.value.error)
        assertEquals(before, f.app.container.agents.list().map { it.id }.toSet())
    }

    @Test fun failedFullDeviceCommitRollsBackAgentAndRetainsBothDraftsForExplicitRetry() {
        val rounds = InstrumentationRegistry.getArguments().getString("rollbackRounds")?.toIntOrNull() ?: 1
        require(rounds in 1..100)
        repeat(rounds) { verifyFailedCommitRollbackAndRestart() }
    }

    private fun verifyFailedCommitRollbackAndRestart() {
        val f = fixture()
        val vm = f.editor()
        val before = f.app.container.agents.list().map { it.id }.toSet()
        var fail = true
        replace(vm, "canonicalWorkspaceSink", object : CanonicalWorkspaceSink by f.app.container.runtimeIntegration {
            override suspend fun openFullDeviceFiles(authority: Authority, request: FullDeviceFilesRequest,
                plan: WorkspaceIntentPlan, target: WorkspaceTarget): WorkspaceAccessResult =
                if (fail) WorkspaceAccessResult.Failure(WorkspaceAccessErrorCode.AUTHORITY_UNAVAILABLE)
                else success(request.workspaceId)
        })
        vm.stageWorkspaceDraft(WorkspaceDraft(RuntimeIntegration.INTERNAL_WORKSPACE_ID, "Internal", true))
        assertTrue(vm.stageFullDeviceFiles())
        assertFalse(runBlocking { vm.saveAndAwait() })
        assertEquals(before, f.app.container.agents.list().map { it.id }.toSet())
        assertTrue(vm.hasPendingFullDeviceFiles())
        assertNotNull(vm.pendingWorkspaceDraft())
        assertEquals(AgentEditorIssue.DEVICE_CHANNEL.code, vm.state.value.error)
        assertTrue("Rollback must not leave defaults whose Agent was deleted",
            f.app.container.db.query("SELECT agent_id FROM agent_workspace_defaults d WHERE NOT EXISTS (SELECT 1 FROM agent_profiles a WHERE a.id=d.agent_id)").isEmpty())
        // The next process initialization runs this validation before any UI.
        var firstIntegrityRows = emptyList<List<Any?>>()
        val checkedDb = object : runtime.mobileagent.data.SqlConnection by f.app.container.db {
            override fun query(sql: String, args: List<Any?>): List<runtime.mobileagent.data.SqlRow> =
                f.app.container.db.query(sql, args).also { rows ->
                    if (sql == "PRAGMA quick_check") firstIntegrityRows = rows.map { it.columns.values.toList() }
                }
        }
        try {
            runtime.mobileagent.data.Migrations.apply(checkedDb)
        } catch (failure: Exception) {
            val readerChecks = List(3) {
                f.app.container.db.query("PRAGMA quick_check").map { it.columns.values.toList() }
            }
            throw AssertionError("Restart integrity guard rejected the rollback fixture; initial=$firstIntegrityRows, pooled reader checks=$readerChecks", failure)
        }
        fail = false
        val saved = runBlocking { vm.saveAndAwait() }
        assertTrue(vm.state.value.error, saved)
        assertFalse(vm.hasPendingFullDeviceFiles())
        assertNull(vm.pendingWorkspaceDraft())
    }

    @Test fun productionFactoryUsesAgentIdentityAndDeniesCachedDisclosureAfterPolicyOrAuthorityChange() = runBlocking {
        val f = fixture()
        f.withShell { runtime, authority, danger, requests ->
            val factory = f.factory(runtime)
            assertTrue(factory.executor.specs.any { it.name == "shell_exec" })
            assertTrue(factory.executor.specs.none { it.name.startsWith("memory_") })
            val call = call("cached-${f.id}")
            assertTrue(factory.invoke(call) is ToolResult.Value)
            assertEquals(1, requests.size)
            assertNull(requests.single().skillId)
            val details = AuditRepository(f.app.container.db).listDetails().filter { it.agentId == f.agentId }
            assertTrue(details.isNotEmpty())
            assertTrue(details.all { it.agentId == f.agentId && it.skillId == null })
            assertTrue(factory.authorizeReplay(call))
            val repo = AuthorityPolicyRepository(f.app.container.db)
            val policy = repo.getPolicy()
            try {
                repo.selectAuthority(policy.policyVersion, Authority.WIRED_ADB)
                assertFalse(factory.authorizeReplay(call))
                assertTrue(factory.invoke(call) is ToolResult.Denied)
                assertTrue(factory.invoke(call("new-${f.id}")) is ToolResult.Denied)
                assertEquals(1, requests.size)
            } finally {
                f.app.container.db.execute("UPDATE authority_policy SET selected_authority=?, dangerous_mode=?, policy_version=?, updated_at=? WHERE id=1",
                    listOf(policy.selectedAuthority.name, policy.dangerousMode.name, policy.policyVersion, policy.updatedAt))
            }
            assertTrue(factory.invoke(call) is ToolResult.Denied)
            val fresh = f.factory(runtime)
            assertTrue(fresh.invoke(call("authority-${f.id}")) is ToolResult.Value)
            authority.selectAuthority(Authority.WIRED_ADB)
            assertFalse(fresh.authorizeReplay(call("authority-${f.id}")))
            assertTrue(fresh.invoke(call("authority-${f.id}")) is ToolResult.Denied)
            assertEquals(2, requests.size)
            danger.setPolicy(DangerousMode.DISABLED)
        }
    }

    @Test fun productionFactoryPendingApprovalCannotSurvivePolicyOrConsentEpochChange() = runBlocking {
        val f = fixture()
        f.withShell { runtime, _, danger, requests ->
            danger.setPolicy(DangerousMode.ENABLED_CONFIRM_HIGH_RISK)
            val pending = f.factory(runtime)
            assertEquals(ToolResult.NeedsApproval, pending.invoke(call("pending-${f.id}", "rm -rf /data/local/tmp/synthetic-fixture")))
            danger.setPolicy(DangerousMode.DISABLED)
            danger.setPolicy(DangerousMode.ENABLED_CONFIRM_HIGH_RISK)
            assertTrue(pending.approve("pending-${f.id}") is ToolResult.Denied)
            assertTrue(requests.isEmpty())
            val next = f.factory(runtime)
            val call = call("policy-${f.id}", "rm -rf /data/local/tmp/synthetic-fixture")
            assertEquals(ToolResult.NeedsApproval, next.invoke(call))
            val repo = AuthorityPolicyRepository(f.app.container.db)
            val policy = repo.getPolicy()
            try {
                repo.selectAuthority(policy.policyVersion, Authority.WIRED_ADB)
                assertTrue(next.approve(call.callId) is ToolResult.Denied)
                assertTrue(requests.isEmpty())
            } finally {
                f.app.container.db.execute("UPDATE authority_policy SET selected_authority=?, dangerous_mode=?, policy_version=?, updated_at=? WHERE id=1",
                    listOf(policy.selectedAuthority.name, policy.dangerousMode.name, policy.policyVersion, policy.updatedAt))
            }
        }
    }

    private class Fixture(val app: MobileAgentApp, val id: String, val modelId: String, val agentId: String) {
        var consent = SettingsAuthoritySnapshot(selectedAuthority = Authority.SHIZUKU,
            dangerousMode = DangerousMode.ENABLED_AUTONOMOUS, dangerousModeBuildAllowed = true, revision = 10)
        fun editor() = AgentsViewModel(app, SavedStateHandle()).also { vm ->
            replace(vm, "authorityPort", object : SettingsAuthorityPort by app.container.runtimeIntegration {
                override fun snapshot() = consent
            })
            vm.openEditor(null)
            vm.edit(requireNotNull(vm.state.value.editor).copy(name = "Access fixture $id", chatModelId = modelId, prompt = "Use the authorized device tools."))
        }
        fun factory(runtime: RuntimeIntegration): ToolExecutorFactory {
            val snapshot = app.container.agents.createSnapshot(agentId, "snapshot-${UUID.randomUUID()}", Utc.nowIso())
            return runtime.createToolExecutorFactory(runtime.createToolExecutionContext(snapshot,
                modelCallId = "model-$id", sessionIdentity = "session-$id", configSnapshotHash = "config-$id",
                skillId = "ungranted-skill-$id", skillRevision = 1, trustedSkillEnvelope = true))
        }
        suspend fun withShell(block: suspend (RuntimeIntegration, AuthorityManager, DangerousModeManager, MutableList<ShellExecRequest>) -> Unit) {
            val runtime = app.container.runtimeIntegration
            val authority = AuthorityManager().apply {
                selectAuthority(Authority.SHIZUKU); setUserIntent(Authority.SHIZUKU, true); setConfigured(Authority.SHIZUKU, true)
                updatePlatformGrant(Authority.SHIZUKU, PlatformGrant.GRANTED)
                updateAvailability(Authority.SHIZUKU, Availability.READY)
                updateConnection(Authority.SHIZUKU, Connection.CONNECTED, "synthetic")
            }
            val danger = DangerousModeManager(InMemoryDangerousModeStateStore(), DangerousBuildPolicy.testOnlyOverride()).apply {
                setPolicy(DangerousMode.ENABLED_AUTONOMOUS)
            }
            val requests = mutableListOf<ShellExecRequest>()
            val backend = object : ShellExecutor {
                override suspend fun execute(request: ShellExecRequest): ShellExecResult {
                    requests += request
                    return ShellExecResult.succeeded(request, 0, "synthetic", "", 1)
                }
                override suspend fun cancel(requestId: String) = true
            }
            // The factory now reads these fields from its per-run assembly. Install the
            // recording transport first and restore it last, including partial setup failures.
            val assembly = runtime.javaClass.getDeclaredField("runToolAssembly").run {
                isAccessible = true
                requireNotNull(get(runtime))
            }
            withReplacement(assembly, "shellBackends", mapOf(Authority.SHIZUKU to backend)) {
                withReplacement(assembly, "authorityManager", authority) {
                    withReplacement(assembly, "dangerousModeManager", danger) {
                        block(runtime, authority, danger, requests)
                    }
                }
            }
        }
    }

    private fun fixture(): Fixture {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val id = UUID.randomUUID().toString()
        val provider = "provider-$id"
        val model = "model-$id"
        val agent = "agent-$id"
        app.container.profiles.createProvider(ProviderProfile(id = provider, name = "Access fixture", apiFormat = ApiFormat.OPENAI_COMPATIBLE,
            baseUrl = "https://example.invalid/v1", secretRef = "fixture-$id", revision = 1))
        app.container.profiles.createModel(ModelProfile(model, provider, ModelRole.CHAT, "fixture", setOf("stream"),
            contextLimit = 4096, outputLimit = 512, revision = 1))
        app.container.agents.saveWithPrompt(AgentProfile(agent, "Factory fixture", "pending", model, revision = 0), "Fixture")
        return Fixture(app, id, model, agent)
    }

    companion object {
        private suspend fun withReplacement(target: Any, field: String, value: Any, block: suspend () -> Unit) {
            val original = replace(target, field, value)
            try { block() } finally { replace(target, field, original) }
        }
        private fun replace(target: Any, field: String, value: Any?): Any? = target.javaClass.getDeclaredField(field).let {
            it.isAccessible = true
            val old = it.get(target)
            it.set(target, value)
            old
        }
        private fun call(id: String, command: String = "pm list packages") = ToolCall(id, "shell_exec", "{\"command\":\"$command\"}")
        private fun success(id: String) = WorkspaceAccessResult.Success(WorkspaceAccessItem(id, "Full device files",
            WorkspaceBackendType.PRIVILEGED, WorkspaceScope.FULL_DEVICE_FILES, true, true, WorkspaceAccessStatus.ACTIVE))
    }
}
