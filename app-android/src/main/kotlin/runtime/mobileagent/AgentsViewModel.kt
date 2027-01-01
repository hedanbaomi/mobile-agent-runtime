// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import runtime.mobileagent.data.InstalledSkill
import runtime.mobileagent.workspace.READ_ONLY_WORKSPACE_CAPABILITIES
import runtime.mobileagent.workspace.WorkspaceGrantSet
import runtime.mobileagent.domain.AgentProfile
import runtime.mobileagent.domain.AgentSearchPermission
import runtime.mobileagent.domain.AgentSnapshot
import runtime.mobileagent.domain.AgentWorkspaceDefault
import runtime.mobileagent.domain.CapabilityGrant
import runtime.mobileagent.domain.CapabilityId
import runtime.mobileagent.domain.Conversation
import runtime.mobileagent.domain.ConversationWorkspaceBinding
import runtime.mobileagent.domain.EntityId
import runtime.mobileagent.domain.GrantLifetime
import runtime.mobileagent.domain.SnapshotGrantBinding
import runtime.mobileagent.domain.Utc
import runtime.mobileagent.domain.Workspace
import runtime.mobileagent.domain.isRerankEndpoint
import runtime.mobileagent.domain.plan
import runtime.mobileagent.feature.agents.*
import runtime.mobileagent.integration.WorkspaceAccessErrorCode
import runtime.mobileagent.skills.PermissionGrant

/**
 * Narrow persistence seam for the Agent grant editor.  Implementations belong to AppContainer;
 * the view model never reaches into SQLite or exposes a workspace root/URI.  All grant writes
 * return the persisted revision or throw a typed repository conflict.
 */
interface AgentGrantPort {
    val available: Boolean
        get() = false
    val unavailableMessage: String
        get() = "授权存储未就绪。"

    fun listWorkspaces(): List<Workspace> = emptyList()
    fun isRootWorkspace(workspaceId: String): Boolean = false
    fun listGrants(agentId: String, includeRevoked: Boolean = true): List<CapabilityGrant> = emptyList()
    fun saveGrant(grant: CapabilityGrant): CapabilityGrant = grantPortUnavailable(unavailableMessage)
    fun revokeGrant(grantId: String, expectedRevision: Long): CapabilityGrant = grantPortUnavailable(unavailableMessage)
    fun currentPolicyVersion(): Long = 0L
    fun listSnapshotBindings(snapshotId: String): List<SnapshotGrantBinding> = emptyList()
    fun bindSnapshot(binding: SnapshotGrantBinding): SnapshotGrantBinding = grantPortUnavailable(unavailableMessage)

    /** Existing Skill repository records are reused; no second Skill/package model is created. */
    fun listInstalledSkills(): List<InstalledSkill> = emptyList()
    fun listSkillGrants(installId: String): List<PermissionGrant> = emptyList()
    fun saveSkillGrant(grant: PermissionGrant): PermissionGrant = grantPortUnavailable(unavailableMessage)
    fun revokeSkillGrant(grantId: String, expectedRevision: Int): PermissionGrant = grantPortUnavailable(unavailableMessage)

    companion object {
        val EMPTY: AgentGrantPort = object : AgentGrantPort {
            override val available = false
            override val unavailableMessage = "授权存储未就绪；请稍后重试。"
        }
    }
}

/** AppContainer implements this provider so the VM remains decoupled from repository classes. */
interface AgentGrantPortProvider {
    val agentGrantPort: AgentGrantPort
}

/**
 * Narrow app-facing boundary for the durable workspace choice of a conversation and the
 * default used when creating a new one.  Implementations belong to the process-lifetime
 * RuntimeIntegration/container; UI code never reaches into SQLite and never receives a root or
 * URI.  A missing implementation is deliberately fail-closed: callers may still create an
 * unbound, no-workspace conversation, but they must not infer an Agent default or reuse another
 * conversation's binding.
 */
interface ThreadWorkspacePort {
    val available: Boolean
        get() = false
    val unavailableMessage: String
        get() = "线程工作区绑定存储未就绪。"

    fun conversationWorkspaceBinding(conversationId: String): ConversationWorkspaceBinding? = null
    /** Null means this adapter needs the individual, display-only fallback. */
    fun workspaceIdsForDisplay(conversationIds: Collection<String>): Map<String, String>? = null
    fun bindConversationWorkspace(binding: ConversationWorkspaceBinding): ConversationWorkspaceBinding =
        error(unavailableMessage)

    fun agentWorkspaceDefault(agentId: String): AgentWorkspaceDefault? = null

    /** Resolve only a valid, active default for a *new* conversation; never fall back. */
    fun resolveNewThreadWorkspace(agentId: String): String? = null

    fun saveAgentWorkspaceDefault(default: AgentWorkspaceDefault): AgentWorkspaceDefault =
        error(unavailableMessage)
}

/** AppContainer exposes the one canonical conversation/default workspace adapter through this. */
interface ThreadWorkspacePortProvider {
    val threadWorkspacePort: ThreadWorkspacePort
}

/**
 * Runtime half of the thread-workspace boundary.  Snapshot creation and context freezing are
 * kept together so a caller cannot accidentally create a snapshot containing the union of all
 * Agent workspaces.  The selected workspace is nullable for an explicit unbound conversation;
 * the implementation must then expose no workspace backend/grants.
 */
interface ThreadWorkspaceRuntimePort {
    val available: Boolean
        get() = false
    val unavailableMessage: String
        get() = "线程工作区运行时未就绪。"

    fun createSnapshotWithWorkspace(
        agentId: String,
        workspaceId: String?,
        snapshotId: String = EntityId.random().value,
        at: String = Utc.nowIso(),
    ): AgentSnapshot = error(unavailableMessage)

    fun createToolExecutionContextForWorkspace(
        snapshot: AgentSnapshot,
        workspaceId: String?,
        modelCallId: String,
        sessionIdentity: String,
        configSnapshotHash: String,
        taskIdentity: String = "",
        skillId: String? = null,
        skillRevision: Long? = null,
        trustedSkillEnvelope: Boolean = skillId != null,
    ): runtime.mobileagent.tooling.ToolExecutionContext = error(unavailableMessage)

    /** Safe aggregate-only diagnostic emitted before a run is created/sent. */
    fun recordConversationWorkspaceResolution(
        sessionId: String,
        snapshot: AgentSnapshot,
    ) = Unit
}

/** AppContainer exposes the same process-lifetime runtime adapter used by ChatViewModel. */
interface ThreadWorkspaceRuntimePortProvider {
    val threadWorkspaceRuntimePort: ThreadWorkspaceRuntimePort
}

private fun grantPortUnavailable(message: String): Nothing = error(message)

internal fun activeSkillBindingCount(associatedIds: List<String>, enabledInstallIds: Set<String>): Int =
    associatedIds.count { it in enabledInstallIds }

private data class GrantUiData(
    val workspaces: List<AgentWorkspaceUi> = emptyList(),
    val grants: List<AgentGrantUi> = emptyList(),
    val trustedSkills: List<AgentTrustedSkillUi> = emptyList(),
    val snapshotBindings: List<AgentSnapshotGrantUi> = emptyList(),
    val workspaceDefault: AgentWorkspaceDefault? = null,
)

/**
 * The generic Agent editor has no run or conversation identity.  Scoped grants therefore
 * cannot be manufactured here: doing so would either fail canonical validation later or, in a
 * permissive adapter, create a grant which can never match a real runtime identity.
 */
private fun isAgentEditorLifetimeAllowed(lifetime: GrantLifetime): Boolean =
    lifetime == GrantLifetime.ONCE || lifetime == GrantLifetime.PERSISTENT

/** Validate the complete draft before the profile or any grant mutation is attempted. */
internal fun validateAgentGrantDraftForContext(editor: AgentEditorUi, grantPort: AgentGrantPort? = null) {
    val draft = editor.grantDraft ?: return
    requireAgentInput(isAgentEditorLifetimeAllowed(draft.lifetime), AgentEditorIssue.GRANT_CONTEXT)
    val workspace = draft.workspaceId?.let { workspaceId ->
        editor.workspaces.firstOrNull { it.id == workspaceId && it.enabled }
            ?: throw AgentStateFailure(AgentEditorIssue.WORKSPACE_REQUIRED)
    }
    RootAgentGrantGuards.requireOrdinaryWorkspace(grantPort, workspace?.id)
    val skill = draft.skillInstallId?.let { installId ->
        editor.trustedSkills.firstOrNull { it.installId == installId && it.enabled && it.trusted }
            ?: throw AgentStateFailure(AgentEditorIssue.SKILL_UNAVAILABLE)
    }
    val pathScope = draft.pathScope?.trim()?.ifBlank { null }
    requireAgentInput(pathScope == null || workspace != null, AgentEditorIssue.WORKSPACE_PATH)
    requireAgentInput(
        draft.capability != CapabilityId(CapabilityId.SHELL_EXECUTE) || (workspace == null && pathScope == null),
        AgentEditorIssue.SHELL_SCOPE,
    )
    // Keep the lookup in this validation path so stale Skill/workspace inventory is rejected
    // before AgentProfile persistence; the canonical constructor performs final validation.
    if (skill != null) requireAgentInput(skill.packageHash.isNotBlank(), AgentEditorIssue.SKILL_UNAVAILABLE)
}

/**
 * Build and persist one editor grant through the injected port.  This is intentionally a small
 * pure boundary around the port so the preflight/final gates are independently testable.  The
 * editor never supplies a task/session owner; scoped lifetimes are rejected before even reading
 * the policy version or invoking a write.
 */
internal fun saveAgentGrantDraft(
    editor: AgentEditorUi,
    agentId: String,
    grantPort: AgentGrantPort,
    createdAt: String = Utc.nowIso(),
): CapabilityGrant {
    requireAgentInput(grantPort.available, AgentEditorIssue.GRANT_STORAGE)
    validateAgentGrantDraftForContext(editor, grantPort)
    val draft = editor.grantDraft ?: throw AgentStateFailure(AgentEditorIssue.GRANT_MISSING)
    val workspace = draft.workspaceId?.let { workspaceId ->
        editor.workspaces.firstOrNull { it.id == workspaceId && it.enabled }
            ?: throw AgentStateFailure(AgentEditorIssue.WORKSPACE_REQUIRED)
    }
    RootAgentGrantGuards.requireOrdinaryWorkspace(grantPort, workspace?.id)
    val skill = draft.skillInstallId?.let { installId ->
        editor.trustedSkills.firstOrNull { it.installId == installId && it.enabled && it.trusted }
            ?: throw AgentStateFailure(AgentEditorIssue.SKILL_UNAVAILABLE)
    }
    val pathScope = draft.pathScope?.trim()?.ifBlank { null }

    // Final fail-closed gate immediately before constructing the canonical write payload.
    validateAgentGrantDraftForContext(editor, grantPort)
    val grant = CapabilityGrant(
        grantId = EntityId.random().value,
        agentId = agentId,
        capability = draft.capability,
        skillInstallId = skill?.installId,
        packageHash = skill?.packageHash,
        workspaceId = workspace?.id,
        pathScope = pathScope,
        lifetime = draft.lifetime,
        policyVersion = grantPort.currentPolicyVersion(),
        createdAt = createdAt,
        // The generic editor has no valid identity for either scoped lifetime.
        taskId = null,
        sessionId = null,
    )
    requireAgentInput(
        isAgentEditorLifetimeAllowed(grant.lifetime) && grant.taskId == null && grant.sessionId == null,
        AgentEditorIssue.GRANT_CONTEXT,
    )
    val persisted = grantPort.saveGrant(grant)
    requireAgentInput(
        persisted.agentId == agentId &&
            persisted.capability == draft.capability &&
            persisted.lifetime == grant.lifetime &&
            persisted.taskId == null &&
            persisted.sessionId == null,
        AgentEditorIssue.GRANT_MISMATCH,
    )
    return persisted
}

/**
 * Persist an explicit user re-acknowledgement of one policy-stale grant. A
 * new grant identity keeps snapshots bound to the old policy from becoming
 * usable again, while copying the original scope, owner, lifetime and expiry
 * prevents a re-ack from broadening or extending the grant.
 */
internal fun reauthorizeStaleAgentGrant(
    pending: AgentGrantUi,
    agentId: String,
    grantPort: AgentGrantPort,
    createdAt: String = Utc.nowIso(),
): CapabilityGrant {
    requireAgentInput(grantPort.available, AgentEditorIssue.GRANT_STORAGE)
    val old = pending.grant
    requireAgentInput(pending.policyStale && pending.enabled && pending.skillTrusted, AgentEditorIssue.GRANT_CHANGED)
    requireAgentInput(old.agentId == agentId && !old.revoked && !old.consumed, AgentEditorIssue.GRANT_CHANGED)
    RootAgentGrantGuards.requireOrdinaryWorkspace(grantPort, old.workspaceId)
    val now = java.time.Instant.now()
    val unexpired = old.expiresAt?.let { expiry ->
        runCatching { java.time.Instant.parse(expiry).isAfter(now) }.getOrDefault(false)
    } ?: true
    requireAgentInput(!pending.expired && unexpired, AgentEditorIssue.GRANT_EXPIRED)

    val policyVersion = grantPort.currentPolicyVersion()
    requireAgentInput(old.policyVersion != policyVersion, AgentEditorIssue.GRANT_CHANGED)
    requireAgentInput(
        grantPort.listGrants(agentId, includeRevoked = true).firstOrNull { it.grantId == old.grantId } == old,
        AgentEditorIssue.GRANT_CHANGED,
    )
    old.skillInstallId?.let { installId ->
        val installed = grantPort.listInstalledSkills().firstOrNull {
            it.installId == installId && it.enabled && it.packageHash == old.packageHash
        }
        val permission = grantPort.listSkillGrants(installId).firstOrNull {
            !it.revoked && it.packageHash == old.packageHash
        }
        requireAgentInput(installed != null && permission != null, AgentEditorIssue.SKILL_CHANGED)
    }

    val renewed = old.copy(
        grantId = EntityId.random().value,
        policyVersion = policyVersion,
        createdAt = createdAt,
        revision = 1L,
    )
    val saved = grantPort.saveGrant(renewed)
    requireAgentInput(saved == renewed, AgentEditorIssue.GRANT_MISMATCH)
    val revoked = grantPort.revokeGrant(old.grantId, old.revision)
    requireAgentInput(
        revoked.grantId == old.grantId && revoked.revoked && revoked.revision > old.revision,
        AgentEditorIssue.GRANT_REVOKE,
    )
    return saved
}

private val READ_WRITE_WORKSPACE_CAPABILITIES = READ_ONLY_WORKSPACE_CAPABILITIES + listOf(
    CapabilityId(CapabilityId.FILE_WRITE_TEXT),
    CapabilityId(CapabilityId.FILE_CREATE_DIRECTORY),
    CapabilityId(CapabilityId.FILE_MOVE),
    CapabilityId(CapabilityId.FILE_DELETE),
)

/**
 * Persist the simple workspace preset as ordinary canonical grants. A read-only
 * choice must also retire live mutation grants for this workspace; merely
 * adding the four read grants would leave a previously writable Agent writable.
 */
internal fun saveAgentWorkspaceGrantPreset(
    editor: AgentEditorUi,
    agentId: String,
    grantPort: AgentGrantPort,
    createdAt: String = Utc.nowIso(),
): List<CapabilityGrant> {
    requireAgentInput(grantPort.available, AgentEditorIssue.GRANT_STORAGE)
    val preset = editor.workspaceGrantPreset ?: return emptyList()
    val workspace = editor.workspaces.firstOrNull { it.id == preset.workspaceId && it.enabled }
        ?: throw AgentStateFailure(AgentEditorIssue.WORKSPACE_REQUIRED)
    RootAgentGrantGuards.requireOrdinaryWorkspace(grantPort, workspace.id)
    requireAgentInput(workspace.readable, AgentEditorIssue.WORKSPACE_READ)
    if (preset.access == AgentWorkspaceAccessPreset.READ_WRITE) {
        requireAgentInput(workspace.writable, AgentEditorIssue.WORKSPACE_READ_ONLY)
    }
    val capabilities = when (preset.access) {
        AgentWorkspaceAccessPreset.READ_ONLY -> READ_ONLY_WORKSPACE_CAPABILITIES
        AgentWorkspaceAccessPreset.READ_WRITE -> READ_WRITE_WORKSPACE_CAPABILITIES
    }
    val policyVersion = grantPort.currentPolicyVersion()
    val bundle = WorkspaceGrantSet(agentId, workspace.id, grantPort.listGrants(agentId, includeRevoked = false))
    if (preset.access == AgentWorkspaceAccessPreset.READ_ONLY) {
        bundle.rows.filter { !it.revoked && it.capability !in READ_ONLY_WORKSPACE_CAPABILITIES }.forEach { grant ->
            val revoked = grantPort.revokeGrant(grant.grantId, grant.revision)
            requireAgentInput(revoked.revoked, AgentEditorIssue.GRANT_REVOKE)
        }
    }
    val now = java.time.Instant.now()
    val existing = bundle.activeAt(policyVersion, now).map { it.capability }.toSet()
    return (capabilities - existing).map { capability ->
        grantPort.saveGrant(bundle.newGrant(capability, policyVersion, createdAt)).also { saved ->
            requireAgentInput(
                bundle.matchesScope(saved) && saved.capability == capability &&
                    saved.policyVersion == policyVersion && saved.isActiveFor(now),
                AgentEditorIssue.GRANT_MISMATCH,
            )
        }
    }
}

/** The canonical SET_AGENT_DEFAULT flow owns authorization; this check validates only selection. */
internal fun validateAgentWorkspaceDefaultDraft(editor: AgentEditorUi) {
    val workspaceId = editor.defaultWorkspaceId ?: return
    val workspace = editor.workspaces.firstOrNull { it.id == workspaceId && it.enabled }
        ?: throw AgentStateFailure(AgentEditorIssue.WORKSPACE_DEFAULT)
    requireAgentInput(workspace.readable, AgentEditorIssue.WORKSPACE_DEFAULT)
}

class AgentsViewModel internal constructor(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
    private val editorWriteDispatcher: kotlinx.coroutines.CoroutineDispatcher,
    private val characterReader: CharacterCardReader = readStoredCharacterCard,
) : AndroidViewModel(application) {
    constructor(application: Application, savedStateHandle: SavedStateHandle) :
        this(application, savedStateHandle, Dispatchers.IO)

    private val app = application as MobileAgentApp
    private val grantPort: AgentGrantPort =
        (app.container as? AgentGrantPortProvider)?.agentGrantPort ?: AgentGrantPort.EMPTY
    /**
     * Conversation/default binding is a separate canonical store from capability grants.  Keep
     * the port optional during migrations so a missing adapter creates only an explicitly
     * unbound conversation; it must never fall back to the old all-grants snapshot path.
     */
    private val threadWorkspacePort: ThreadWorkspacePort? =
        (app.container as? ThreadWorkspacePortProvider)?.threadWorkspacePort
    private val threadWorkspaceRuntimePort: ThreadWorkspaceRuntimePort? =
        (app.container as? ThreadWorkspaceRuntimePortProvider)?.threadWorkspaceRuntimePort
    private val canonicalWorkspaceSink: runtime.mobileagent.workspace.CanonicalWorkspaceSink? =
        (app.container as? runtime.mobileagent.workspace.CanonicalWorkspaceSinkProvider)?.canonicalWorkspaceSink
    val state = mutableStateOf(AgentsUiState())
    val saving = mutableStateOf(false)
    private var editorBaseline: AgentEditorUi? = null
    private var grantPortError: String? = null
    /**
     * A workspace selection made before this Agent exists.  It is committed
     * together with the Agent save, so abandoning the editor never leaves an
     * orphan grant or default behind.
     */
    private var pendingWorkspaceDraft: runtime.mobileagent.domain.WorkspaceDraft? = null
    private data class FullDeviceDraft(val authority: runtime.mobileagent.domain.Authority, val policyVersion: Long, val consentRevision: Long)
    private var pendingFullDeviceDraft: FullDeviceDraft? = null
    private val authorityPort = settingsAuthorityPort(app)
    private var editorSessionToken: Long = 0L
    internal val characterImports = CharacterCardImportController(app, viewModelScope,
        owner = { editorSessionToken }, eligible = { canImportCharacterCard(state.value, saving.value) },
        applyDraft = { name, prompt, card, book, mode ->
            openEditor(null)
            val editor = checkNotNull(state.value.editor)
            edit(editor.copy(name = name, prompt = prompt, mode = mode, characterCard = card, pendingCharacterWorldBook = book))
        })

    init {
        reload()
        savedStateHandle.get<String>(EDITOR_ID_KEY)?.let(::openEditor)
    }

    fun reload() {
        if (!saving.value) state.value = loadState(state.value)
    }

    private fun loadState(current: AgentsUiState): AgentsUiState {
        val models = app.container.profiles.listModels()
        val modelNames = models.associate { it.id to it.modelId }
        val agents = app.container.agents.listOverviews()
        val enabledSkillIds = loadGrantData(null).trustedSkills.filter { it.enabled && it.trusted }.map { it.installId }.toSet()
        val selected = current.selectedAgentId
            ?: savedStateHandle.get<String>(SELECTED_AGENT_KEY)
            ?: app.container.uiPreferences.getString("selected-agent", null)
        val selectedOverview = agents.firstOrNull { it.id == selected }
        val summary = selectedOverview?.let { editorFrom(it, models) }
        return current.copy(
            agents = agents.map { agent ->
                AgentCardUi(
                    agent.id, agent.name, agent.revision, modelNames[agent.chatProfileId],
                    knowledgeBaseCount = agent.knowledgeBaseIds.size,
                    activeSkillCount = activeSkillBindingCount(agent.skillIds, enabledSkillIds),
                    mode = agent.mode,
                )
            },
            selectedAgentId = selectedOverview?.id,
            summary = summary,
            hasRerankerModels = models.any { it.isRerankEndpoint() },
            grantStoreAvailable = grantPort.available,
            grantStoreError = grantPortError,
        )
    }

    fun select(id: String) {
        if (saving.value) return
        if (state.value.editorDirty) return
        if (app.container.agents.getOverview(id) == null) return
        characterImports.cancel()
        editorSessionToken += 1L
        pendingWorkspaceDraft = null
        pendingFullDeviceDraft = null
        app.container.uiPreferences.edit().putString("selected-agent", id).apply()
        savedStateHandle[SELECTED_AGENT_KEY] = id
        savedStateHandle.remove<String>(EDITOR_ID_KEY)
        val summary = editorFrom(id)
        state.value = state.value.copy(
            selectedAgentId = id,
            summary = summary,
            editor = null,
            editorDirty = false,
            editorOpen = false,
            grantStoreAvailable = grantPort.available,
            grantStoreError = grantPortError,
        )
    }

    fun openEditor(id: String?) {
        if (saving.value) return
        val target = resolveAgentEditorTarget(id, savedStateHandle, EDITOR_ID_KEY, app.container.agents::getOverview)
            as? AgentEditorTarget.Open ?: return
        characterImports.cancel()
        editorSessionToken += 1L
        pendingWorkspaceDraft = null
        pendingFullDeviceDraft = null
        val cardId = pendingCharacterCardId(app.container.agents, id)
        val editor = editorFrom(target.profile, app.container.profiles.listModels()).forEditing(editorSessionToken, cardId)
        editorBaseline = editor
        savedStateHandle[EDITOR_ID_KEY] = id
        state.value = state.value.copy(
            error = null,
            status = null,
            editor = editor,
            editorDirty = false,
            editorOpen = true,
            grantStoreAvailable = grantPort.available,
            grantStoreError = grantPortError,
        )
        cardId?.let { loadCharacterCard(it, editorSessionToken) }
    }

    private fun loadCharacterCard(id: String, token: Long) {
        loadCharacterCardForEditor(viewModelScope, app.container.agents, id, characterReader,
            current = { token == editorSessionToken }, loaded = { card ->
                editorBaseline = checkNotNull(editorBaseline).copy(characterCard = card, characterCardRead = CharacterCardRead.READY)
                state.value = state.value.copy(editor = checkNotNull(state.value.editor).copy(characterCard = card, characterCardRead = CharacterCardRead.READY))
            }, failed = {
                markCardRead(CharacterCardRead.FAILED)
            })
    }

    private fun markCardRead(next: CharacterCardRead) {
        editorBaseline = checkNotNull(editorBaseline).copy(characterCardRead = next)
        state.value = state.value.copy(editor = checkNotNull(state.value.editor).copy(characterCardRead = next))
    }

    internal fun retryCharacterCard() {
        state.value.editor?.retryableCardId()?.let { id ->
            markCardRead(CharacterCardRead.LOADING)
            loadCharacterCard(id, editorSessionToken)
        }
    }

    fun edit(editor: AgentEditorUi) {
        if (!canEditAgent(saving.value, state.value.editor, editor)) return
        val current = state.value
        state.value = current.copy(
            editor = editor,
            editorDirty = pendingWorkspaceDraft != null || pendingFullDeviceDraft != null || editor != editorBaseline,
            status = current.status.takeIf { current.editor?.prompt == editor.prompt },
        )
    }
    fun closeEditor() {
        if (saving.value) return
        characterImports.cancel()
        editorSessionToken += 1L
        editorBaseline = null
        pendingWorkspaceDraft = null
        pendingFullDeviceDraft = null
        savedStateHandle.remove<String>(EDITOR_ID_KEY)
        state.value = state.value.copy(editor = null, error = null, status = null, editorDirty = false, editorOpen = false)
    }

    /** Stage a pre-Agent selection for atomic commit on save and project it in the editor. */
    fun stageWorkspaceDraft(
        draft: runtime.mobileagent.domain.WorkspaceDraft,
        expectedEditorSessionToken: Long = editorSessionToken,
    ): Boolean {
        if (saving.value || expectedEditorSessionToken != editorSessionToken) return false
        val editor = state.value.editor ?: return false
        pendingWorkspaceDraft = draft
        val data = loadGrantData(null)
        val updated = editor.withWorkspaceConfiguration(data).copy(
            defaultWorkspaceId = draft.workspaceId.takeIf { draft.setAsAgentDefault },
        )
        state.value = state.value.copy(
            editor = updated,
            editorDirty = true,
            grantStoreAvailable = grantPort.available,
            grantStoreError = grantPortError,
        )
        return true
    }

    fun pendingWorkspaceDraft(): runtime.mobileagent.domain.WorkspaceDraft? = pendingWorkspaceDraft

    /** Keep explicit full-device consent in this new-Agent editor only, without granting yet. */
    fun stageFullDeviceFiles(expectedEditorSessionToken: Long = editorSessionToken): Boolean {
        if (saving.value || expectedEditorSessionToken != editorSessionToken || state.value.editor?.id != null || !state.value.editorOpen) return false
        return try {
            val snapshot = authorityPort.snapshot()
            requireAgentInput(
                snapshot.selectedAuthority != runtime.mobileagent.domain.Authority.NONE &&
                    snapshot.dangerousModeBuildAllowed && snapshot.dangerousMode != runtime.mobileagent.domain.DangerousMode.DISABLED,
                AgentEditorIssue.DEVICE_REQUIREMENTS,
            )
            pendingFullDeviceDraft = FullDeviceDraft(snapshot.selectedAuthority, grantPort.currentPolicyVersion(), snapshot.revision)
            state.value = state.value.copy(editorDirty = true, error = null)
            true
        } catch (failure: Exception) {
            state.value = state.value.copy(error = failure.agentIssue(AgentEditorIssue.DEVICE_RESULT))
            false
        }
    }

    fun hasPendingFullDeviceFiles(): Boolean = pendingFullDeviceDraft != null

    fun clearFullDeviceFilesDraft() {
        if (saving.value) return
        pendingFullDeviceDraft = null
        state.value = state.value.copy(editorDirty = pendingWorkspaceDraft != null || state.value.editor != editorBaseline)
    }

    /** Identity of the currently open editor; asynchronous draft results must match it. */
    fun editorSessionToken(): Long = editorSessionToken

    /** Drop any staged draft without mutating persisted state. */
    fun clearWorkspaceDraft() {
        if (saving.value) return
        pendingWorkspaceDraft = null
    }

    /** Refresh canonical default/grants after an explicit existing-Agent workspace operation. */
    fun refreshWorkspaceConfiguration() {
        if (saving.value) return
        val editor = state.value.editor ?: return
        val data = loadGrantData(editor.id)
        val refreshed = editor.withWorkspaceConfiguration(data).let { current ->
            val draft = pendingWorkspaceDraft
            if (editor.id == null && draft?.setAsAgentDefault == true) {
                current.copy(defaultWorkspaceId = draft.workspaceId)
            } else {
                current
            }
        }
        editorBaseline = editorBaseline?.withWorkspaceConfiguration(data)
        state.value = state.value.copy(
            editor = refreshed,
            editorDirty = pendingWorkspaceDraft != null || pendingFullDeviceDraft != null || refreshed != editorBaseline,
            grantStoreAvailable = grantPort.available,
            grantStoreError = grantPortError,
        )
        reload()
    }
    fun query(value: String) { state.value = state.value.copy(query = value) }

    fun toggleResource(target: AgentResourceBindingUi, enabled: Boolean) {
        val editor = state.value.editor ?: return
        edit(editor.withResourceSelection(target, enabled))
    }

    private data class SaveResult(val agentId: String, val workspaceUpdated: Boolean)

    private val setupResult = mutableStateOf<String?>(null)
    internal val configuredAgentId: String? get() = setupResult.value

    internal fun consumeSetupResult(expected: String): Boolean {
        if (expected != setupResult.value) return false
        setupResult.value = null
        return true
    }

    /** The write and its one-shot result outlive a configuration change in the editor. */
    fun save(returnToChat: Boolean = false) {
        viewModelScope.launch {
            if (saveAndAwait() && returnToChat) setupResult.value = state.value.selectedAgentId
        }
    }

    internal suspend fun saveAndAwait(): Boolean = withContext(Dispatchers.Main.immediate) {
        if (!canSaveCharacterEditor(saving.value, state.value.editor)) return@withContext false
        val editor = state.value.editor ?: return@withContext false
        saving.value = true
        state.value = state.value.copy(error = null)
        try {
            // Once persistence begins, finish success or compensating rollback even if the
            // editor's owner is cleared. No profile is left behind by a cancelled UI job.
            val result = withContext(NonCancellable + editorWriteDispatcher) { persistEditor(editor) }
            app.container.uiPreferences.edit().putString("selected-agent", result.agentId).apply()
            savedStateHandle[SELECTED_AGENT_KEY] = result.agentId
            savedStateHandle.remove<String>(EDITOR_ID_KEY)
            editorSessionToken += 1L
            editorBaseline = null
            pendingWorkspaceDraft = null
            pendingFullDeviceDraft = null
            state.value = state.value.copy(
                selectedAgentId = result.agentId,
                editor = null,
                editorOpen = false,
                editorDirty = false,
                error = null,
                status = if (result.workspaceUpdated) AgentNotice.WORKSPACE_SAVED else AgentNotice.SAVED,
                grantStoreAvailable = grantPort.available,
                grantStoreError = grantPortError,
            )
            val current = state.value
            state.value = withContext(Dispatchers.IO) { loadState(current) }
            true
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            state.value = state.value.copy(error = failure.agentIssue(AgentEditorIssue.SAVE))
            false
        } finally {
            saving.value = false
        }
    }

    private suspend fun persistEditor(editor: AgentEditorUi): SaveResult {
        return run {
            requireAgentInput(editor.name.isNotBlank(), AgentEditorIssue.NAME)
            val model = editor.chatModelId ?: throw AgentStateFailure(AgentEditorIssue.MODEL)
            requireAgentInput(editor.retrievalMode in setOf("explicit", "automatic"), AgentEditorIssue.RETRIEVAL)
            val retainedSkillIds = editor.id?.let { app.container.agents.get(it)?.skillIds }.orEmpty()
            val retainedPausedSkillIds = editor.trustedSkills.filter {
                !it.enabled && it.installId in retainedSkillIds
            }.map { it.installId }.toSet()
            requireAgentInput(
                editor.resourceBindings.none {
                    it.type == "skill" && it.enabled && !it.available && it.id !in retainedPausedSkillIds
                },
                AgentEditorIssue.SKILL_UNAVAILABLE,
            )
            val defaultChanged = editor.defaultWorkspaceId != editorBaseline?.defaultWorkspaceId
            val draftOwnsDefault = pendingWorkspaceDraft?.let { draft ->
                draft.setAsAgentDefault && draft.workspaceId == editor.defaultWorkspaceId
            } == true
            requireAgentInput(
                !defaultChanged || threadWorkspacePort?.available == true,
                AgentEditorIssue.WORKSPACE_STORAGE,
            )
            if (defaultChanged && editor.defaultWorkspaceId != null && !draftOwnsDefault) {
                validateAgentWorkspaceDefaultDraft(editor)
            }
            val previous = editor.id?.let { app.container.agents.get(it) }
            val grantChanges = editor.grantDraft != null || editor.workspaceGrantPreset != null ||
                editor.grants.any {
                    (!it.enabled && !it.grant.revoked && !it.expired && !it.policyStale) ||
                        (it.enabled && it.policyStale)
                }
            requireAgentInput(!grantChanges || grantPort.available, AgentEditorIssue.GRANT_STORAGE)
            if (editor.grantDraft != null) validateAgentGrantDraftForContext(editor, grantPort)
            RootAgentGrantGuards.preflightEditorGrantMutations(editor, grantPort)
            editor.workspaceGrantPreset?.let { preset ->
                val workspace = editor.workspaces.firstOrNull { it.id == preset.workspaceId && it.enabled }
                    ?: throw AgentStateFailure(AgentEditorIssue.WORKSPACE_REQUIRED)
                requireAgentInput(workspace.readable, AgentEditorIssue.WORKSPACE_READ)
                if (preset.access == AgentWorkspaceAccessPreset.READ_WRITE) {
                    requireAgentInput(workspace.writable, AgentEditorIssue.WORKSPACE_READ_ONLY)
                }
            }
            // Validate and merge the context draft before any persistence mutates the profile;
            // unknown keys previously stored in contextPolicyJson are preserved.
            val contextPolicyJson = try {
                editor.contextPolicyDraft.toCanonicalJson(editor.contextPolicyJson)
            } catch (_: IllegalArgumentException) {
                throw AgentInputFailure(AgentEditorIssue.CONTEXT)
            }
            validatePendingFullDeviceFiles()
            val parameters = try {
                JsonObject(editor.parameters.filterValues { it.isNotBlank() }.mapValues { Json.parseToJsonElement(it.value) })
            } catch (_: IllegalArgumentException) {
                throw AgentInputFailure(AgentEditorIssue.PARAMETERS)
            }
            val profile = AgentProfile(
                id = previous?.id ?: EntityId.random().value, name = editor.name.trim(),
                promptRevisionId = previous?.promptRevisionId ?: EntityId.random().value,
                chatProfileId = model, visionProfileId = editor.visionModelId,
                embeddingProfileId = previous?.embeddingProfileId, rerankerProfileId = editor.rerankerModelId,
                knowledgeBaseIds = editor.resourceBindings.filter { it.type == "knowledge" && it.enabled }.map { it.id },
                skillIds = editor.resourceBindings.filter { it.type == "skill" && it.enabled }.map { it.id },
                worldBookIds = worldBookIds(editor),
                mode = resolvePersistedAgentMode(previous, editor),
                characterCard = editor.characterCard,
                retrievalMode = editor.retrievalMode, revision = (previous?.revision ?: 0) + 1,
                parameterOverridesJson = parameters.toString(), contextPolicyJson = contextPolicyJson,
                permissionSettingsJson = AgentSearchPermission.update(
                    AgentToolConfirmation.updateRootReadConfirmations(
                        AgentToolConfirmation.update(previous?.permissionSettingsJson, editor.skipToolConfirmations),
                        editor.skipRootReadConfirmations,
                    ),
                    editor.webSearchEnabled,
                ),
            )
            val createdNew = previous == null
            var savedId: String? = null
            var importedWorldBookId: String? = null
            try {
                val receipt = CharacterCardAgentPersistence.save(app.container.db, app.container.agents,
                    profile, editor.prompt, createdNew, editor.pendingCharacterWorldBook)
                val saved = receipt.profile
                importedWorldBookId = receipt.createdWorldBookId
                savedId = saved.id
                persistGrantChanges(editor, saved.id)
                if (defaultChanged && !draftOwnsDefault) persistWorkspaceDefault(editor, saved.id)
                val hadDraft = pendingWorkspaceDraft != null || pendingFullDeviceDraft != null
                commitPendingWorkspaceDraft(saved.id)
                commitPendingFullDeviceFiles(saved.id)
                val workspaceUpdated = defaultChanged || hadDraft ||
                    editor.workspaceGrantPreset != null || editor.grantDraft != null
                SaveResult(saved.id, workspaceUpdated)
            } catch (failure: Exception) {
                if (createdNew && savedId != null) {
                    rollbackNewAgent(savedId)
                    CharacterCardAgentPersistence.rollbackBook(app.container.db, importedWorldBookId)
                }
                throw failure
            }
        }
    }

    fun restorePrompt(revisionId: String) {
        val revision = app.container.agents.getPromptRevision(revisionId) ?: return
        val editor = state.value.editor ?: return
        if (revision.agentId != editor.id) return
        edit(editor.copy(prompt = revision.template))
        state.value = state.value.copy(status = AgentNotice.PROMPT_RESTORED)
    }

    private fun persistConversation(agentId: String): String {
        val conversation = app.container.createChatConversation(agentId)
        app.container.uiPreferences.edit()
            .putString("selected-agent", agentId)
            .putString("selected-conversation", conversation.id)
            .apply()
        return conversation.id
    }

    /** Compatibility entry point for explicit host/test callers. UI uses the async entry point. */
    fun createConversation(): String? = try {
        val id = persistConversation(state.value.selectedAgentId ?: throw AgentStateFailure(AgentEditorIssue.SELECT))
        reload()
        id
    } catch (error: Exception) {
        state.value = state.value.copy(error = error.agentIssue(AgentEditorIssue.CONVERSATION))
        null
    }

    fun createConversationAsync(onCreated: (String) -> Unit) {
        if (saving.value) return
        val agentId = state.value.selectedAgentId ?: return
        val previous = state.value
        saving.value = true
        viewModelScope.launch {
            try {
                val (id, projection) = withContext(Dispatchers.IO) {
                    val id = persistConversation(agentId)
                    id to loadState(previous)
                }
                state.value = projection
                onCreated(id)
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                state.value = state.value.copy(error = failure.agentIssue(AgentEditorIssue.CONVERSATION))
            } finally { saving.value = false }
        }
    }

    private fun persistGrantChanges(editor: AgentEditorUi, agentId: String) {
        // Validate before revoking existing grants as well as before saving the new one.  An old
        // TASK/SESSION draft must not cause any grant-side mutation from this context-free page.
        if (editor.grantDraft != null) validateAgentGrantDraftForContext(editor, grantPort)
        RootAgentGrantGuards.preflightEditorGrantMutations(editor, grantPort)
        editor.grants
            .filter { !it.grant.revoked && !it.expired && !it.policyStale && !it.enabled }
            .forEach { pending ->
                val revoked = grantPort.revokeGrant(pending.grant.grantId, pending.grant.revision)
                requireAgentInput(revoked.revoked, AgentEditorIssue.GRANT_REVOKE)
            }

        editor.grants
            .filter { it.policyStale && it.enabled }
            .forEach { pending -> reauthorizeStaleAgentGrant(pending, agentId, grantPort) }

        if (editor.grantDraft != null) saveAgentGrantDraft(editor, agentId, grantPort)
        if (editor.workspaceGrantPreset != null) saveAgentWorkspaceGrantPreset(editor, agentId, grantPort)
    }

    /**
     * Commit a workspace selection staged before the Agent existed. Grant and
     * Agent default are written atomically by the canonical sink, so a failure
     * leaves no half-configured Agent. A staged draft only applies to a
     * newly-created Agent; editing an existing Agent never goes through the
     * draft path because the editor already supplies an agent id.
     */
    private suspend fun commitPendingWorkspaceDraft(agentId: String) {
        val draft = pendingWorkspaceDraft ?: return
        val sink = canonicalWorkspaceSink ?: throw AgentStateFailure(AgentEditorIssue.WORKSPACE_STORAGE)
        // The draft commit is part of the Agent save and must complete before
        // save() reports success, so an abandoned editor never leaves a
        // half-configured Agent. This suspend path runs on the save IO dispatcher.
        val result = sink.commitDraft(draft, agentId)
        if (result is runtime.mobileagent.integration.WorkspaceAccessResult.Failure) {
            throw AgentStateFailure(result.code.workspaceIssue())
        }
    }

    private fun validatePendingFullDeviceFiles() {
        val draft = pendingFullDeviceDraft ?: return
        val snapshot = authorityPort.snapshot()
        requireAgentInput(
            snapshot.selectedAuthority == draft.authority && snapshot.revision == draft.consentRevision &&
                snapshot.dangerousModeBuildAllowed && snapshot.dangerousMode != runtime.mobileagent.domain.DangerousMode.DISABLED &&
                grantPort.currentPolicyVersion() == draft.policyVersion,
            AgentEditorIssue.DEVICE_CHANGED,
        )
    }

    private suspend fun commitPendingFullDeviceFiles(agentId: String) {
        val draft = pendingFullDeviceDraft ?: return
        validatePendingFullDeviceFiles()
        val sink = canonicalWorkspaceSink ?: throw AgentStateFailure(AgentEditorIssue.WORKSPACE_STORAGE)
        val target = runtime.mobileagent.domain.WorkspaceTarget(agentId = agentId)
        val result = sink.openFullDeviceFiles(
                authority = draft.authority,
                request = runtime.mobileagent.skills.tooling.FullDeviceFilesRequest(
                    workspaceId = runtime.mobileagent.workspace.agentFullDeviceWorkspaceId(agentId, draft.authority),
                    displayName = "完整设备文件", grantRevision = 1L, confirmedByUser = true,
                ),
                plan = runtime.mobileagent.domain.WorkspaceIntent.ADD_TO_LIBRARY.plan(target), target = target,
            )
        if (result !is runtime.mobileagent.integration.WorkspaceAccessResult.Success) {
            val code = (result as? runtime.mobileagent.integration.WorkspaceAccessResult.Failure)?.code
            throw AgentInputFailure(when (code) {
                WorkspaceAccessErrorCode.AUTHORITY_NOT_SELECTED,
                WorkspaceAccessErrorCode.AUTHORITY_UNAVAILABLE -> AgentEditorIssue.DEVICE_CHANNEL
                WorkspaceAccessErrorCode.UNKNOWN_OUTCOME -> AgentEditorIssue.UNKNOWN
                else -> AgentEditorIssue.DEVICE_RESULT
            })
        }
    }

    /**
     * A newly created Agent that failed its workspace commit must not remain
     * as a half-configured profile with orphan grants.
     */
    private fun rollbackNewAgent(agentId: String) {
        runCatching {
            grantPort.listGrants(agentId, includeRevoked = true).forEach { pending ->
                if (!pending.revoked) {
                    runCatching { grantPort.revokeGrant(pending.grantId, pending.revision) }
                }
            }
        }
        runCatching { app.container.agents.delete(agentId) }
    }

    private suspend fun persistWorkspaceDefault(editor: AgentEditorUi, agentId: String) {
        val port = threadWorkspacePort ?: throw AgentStateFailure(AgentEditorIssue.WORKSPACE_STORAGE)
        requireAgentInput(port.available, AgentEditorIssue.WORKSPACE_STORAGE)
        val current = port.agentWorkspaceDefault(agentId)
        val currentRevision = current?.revision ?: 0L
        val expectedRevision = editorBaseline?.defaultWorkspaceRevision ?: 0L
        requireAgentInput(currentRevision == expectedRevision, AgentEditorIssue.WORKSPACE_CHANGED)
        if (current?.workspaceId == editor.defaultWorkspaceId) return
        val selectedWorkspaceId = editor.defaultWorkspaceId
        if (selectedWorkspaceId != null) {
            val sink = canonicalWorkspaceSink ?: throw AgentStateFailure(AgentEditorIssue.WORKSPACE_STORAGE)
            val target = runtime.mobileagent.domain.WorkspaceTarget(agentId = agentId)
            val result = sink.useRecent(
                    workspaceId = selectedWorkspaceId,
                    plan = runtime.mobileagent.domain.WorkspaceIntent.SET_AGENT_DEFAULT.plan(target),
                    target = target,
                )
            if (result is runtime.mobileagent.integration.WorkspaceAccessResult.Failure) {
                throw AgentStateFailure(result.code.workspaceIssue())
            }
            requireAgentInput(
                result is runtime.mobileagent.integration.WorkspaceAccessResult.Success,
                AgentEditorIssue.WORKSPACE_RESULT,
            )
            return
        }
        val candidate = if (current == null) {
            AgentWorkspaceDefault(
                agentId = agentId,
                workspaceId = null,
                revision = 1L,
                updatedAt = Utc.nowIso(),
            )
        } else {
            current.copy(
                workspaceId = null,
                revision = current.revision + 1L,
                updatedAt = Utc.nowIso(),
            )
        }
        val persisted = port.saveAgentWorkspaceDefault(candidate)
        requireAgentInput(
            persisted.agentId == agentId &&
                persisted.workspaceId == candidate.workspaceId &&
                persisted.revision == candidate.revision,
            AgentEditorIssue.WORKSPACE_RESULT,
        )
    }

    private fun editorFrom(id: String?): AgentEditorUi =
        editorFrom(id?.let { app.container.agents.getOverview(it) }, app.container.profiles.listModels())

    private fun editorFrom(agent: AgentProfile?, models: List<runtime.mobileagent.domain.ModelProfile>): AgentEditorUi {
        val providers = app.container.profiles.listProviders().associateBy { it.id }
        val options = models.map { model ->
            val provider = providers[model.providerId]
            AgentModelOptionUi(model.id, "${provider?.name.orEmpty()} / ${model.modelId}", model.role.name, model.capabilities)
        }
        val knowledge = app.container.db.query("SELECT id,name FROM knowledge_bases WHERE deleted_at IS NULL ORDER BY name,id").map { row ->
            AgentResourceBindingUi(row.string("id"), row.string("name"), "knowledge",
                row.string("id") in agent?.knowledgeBaseIds.orEmpty(), AgentBindingHint.KNOWLEDGE)
        }
        val grantData = loadGrantData(agent?.id)
        val skills = agentSkillOptions(grantData.trustedSkills, agent?.skillIds.orEmpty())
        val revisions = agent?.let { app.container.agents.listPromptRevisions(it.id) }.orEmpty()
        val prompt = agent?.let { app.container.agents.getPromptRevision(it.promptRevisionId)?.template }.orEmpty()
        return AgentEditorUi(
            id = agent?.id, name = agent?.name.orEmpty(), modelOptions = options,
            mode = resolveAgentEditorMode(agent),
            characterCard = agent?.characterCard,
            chatModelId = agent?.chatProfileId, visionModelId = agent?.visionProfileId,
            embeddingModelId = null, rerankerModelId = agent?.rerankerProfileId,
            prompt = prompt, promptRevisions = revisions.mapIndexed { index, item ->
                PromptRevisionUi(item.id, index + 1, item.id.take(8), item.template, item.createdAt, item.parentRevisionId, item.id == agent?.promptRevisionId)
            },
            parameters = agent?.parameterOverridesJson?.let { raw ->
                runCatching { Json.parseToJsonElement(raw).jsonObject.mapValues { it.value.toString() } }.getOrDefault(emptyMap())
            }.orEmpty(),
            resourceBindings = knowledge + skills + worldBookBindings(app.container, agent),
            workspaces = grantData.workspaces,
            grants = grantData.grants,
            trustedSkills = grantData.trustedSkills,
            snapshotGrantBindings = grantData.snapshotBindings,
            defaultWorkspaceId = grantData.workspaceDefault?.workspaceId,
            defaultWorkspaceRevision = grantData.workspaceDefault?.revision ?: 0L,
            workspacePresetWorkspaceId = RootAgentGrantGuards.defaultOrdinaryPresetWorkspaceId(grantData.workspaces),
            retrievalMode = agent?.retrievalMode ?: "explicit",
            skipToolConfirmations = AgentToolConfirmation.skip(agent?.permissionSettingsJson),
            skipRootReadConfirmations = AgentToolConfirmation.skipRootReadConfirmations(agent?.permissionSettingsJson),
            webSearchEnabled = AgentSearchPermission.enabled(agent?.permissionSettingsJson),
            contextPolicyJson = agent?.contextPolicyJson ?: "{}",
            contextPolicyDraft = AgentContextPolicyDraftUi.fromJson(agent?.contextPolicyJson ?: "{}"),
            revision = agent?.revision ?: 0,
        )
    }

    private fun loadGrantData(agentId: String?): GrantUiData {
        grantPortError = null
        if (!grantPort.available) {
            grantPortError = AgentEditorIssue.GRANT_STORAGE.code
            return GrantUiData()
        }
        return try {
            val workspaceDefault = agentId?.let { threadWorkspacePort?.agentWorkspaceDefault(it) }
            val workspaceRows = grantPort.listWorkspaces()
            val workspaceById = workspaceRows.associateBy { it.id }
            val workspaces = workspaceRows.map { workspace ->
                AgentWorkspaceUi(
                    id = workspace.id,
                    displayName = workspace.displayName,
                    backendType = workspace.backendType,
                    readable = workspace.readable,
                    writable = workspace.writable,
                    quotaBytes = workspace.quotaBytes,
                    maxFileBytes = workspace.maxFileBytes,
                    enabled = workspace.enabled,
                    revision = workspace.revision,
                    isRoot = grantPort.isRootWorkspace(workspace.id),
                )
            }
            val installedSkills = grantPort.listInstalledSkills()
            val permissionGrants = installedSkills.associate { skill ->
                skill.installId to grantPort.listSkillGrants(skill.installId)
            }
            val trustedSkills = installedSkills.map { skill ->
                val permission = permissionGrants[skill.installId]
                    .orEmpty()
                    .firstOrNull { it.packageHash == skill.packageHash && !it.revoked }
                AgentTrustedSkillUi(
                    installId = skill.installId,
                    packageHash = skill.packageHash,
                    name = skill.name,
                    enabled = skill.enabled,
                    trusted = skill.enabled && permission != null,
                    capabilities = permission?.capabilities.orEmpty(),
                    grantRevision = permission?.revision ?: 0,
                )
            }
            val now = Utc.nowIso()
            val policyVersion = grantPort.currentPolicyVersion()
            val grants = agentId?.let { grantPort.listGrants(it, includeRevoked = true) }.orEmpty().map { grant ->
                val skill = grant.skillInstallId?.let { installId -> installedSkills.firstOrNull { it.installId == installId } }
                val skillPermission = skill?.let { installed ->
                    permissionGrants[installed.installId].orEmpty().firstOrNull {
                        it.packageHash == installed.packageHash && !it.revoked
                    }
                }
                val skillTrusted = grant.skillInstallId == null ||
                    (skill != null && skill.enabled && skillPermission != null && skillPermission.packageHash == grant.packageHash)
                val expired = isGrantExpired(grant, now)
                val policyStale = grant.policyVersion != policyVersion
                AgentGrantUi(
                    grant = grant,
                    workspaceName = grant.workspaceId?.let { workspaceById[it]?.displayName },
                    skillName = skill?.name,
                    expired = expired,
                    policyStale = policyStale,
                    enabled = !grant.revoked && !expired && !policyStale && skillTrusted,
                    skillTrusted = skillTrusted,
                )
            }
            val snapshotBindings = agentId?.let { app.container.agents.snapshot(it) }?.let { snapshot ->
                grantPort.listSnapshotBindings(snapshot.id).map { binding ->
                    AgentSnapshotGrantUi(binding, binding.workspaceId?.let { workspaceById[it]?.displayName })
                }
            }.orEmpty()
            GrantUiData(workspaces, grants, trustedSkills, snapshotBindings, workspaceDefault)
        } catch (error: Exception) {
            grantPortError = error.agentIssue(AgentEditorIssue.GRANT_READ)
            GrantUiData()
        }
    }

    private fun AgentEditorUi.withWorkspaceConfiguration(data: GrantUiData): AgentEditorUi = copy(
        workspaces = data.workspaces,
        grants = data.grants,
        trustedSkills = data.trustedSkills,
        snapshotGrantBindings = data.snapshotBindings,
        defaultWorkspaceId = data.workspaceDefault?.workspaceId,
        defaultWorkspaceRevision = data.workspaceDefault?.revision ?: 0L,
        workspacePresetWorkspaceId = RootAgentGrantGuards.defaultOrdinaryPresetWorkspaceId(data.workspaces, workspacePresetWorkspaceId),
    )

    private fun isGrantExpired(grant: CapabilityGrant, now: String): Boolean {
        val expiresAt = grant.expiresAt ?: return false
        val nowInstant = runCatching { java.time.Instant.parse(now) }.getOrNull() ?: return true
        val expiry = runCatching { java.time.Instant.parse(expiresAt) }.getOrNull() ?: return true
        return !expiry.isAfter(nowInstant)
    }

    private companion object {
        const val SELECTED_AGENT_KEY = "agents.selectedAgentId"
        const val EDITOR_ID_KEY = "agents.editorId"
    }
}
