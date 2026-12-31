// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.agents

import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import runtime.mobileagent.domain.CapabilityGrant
import runtime.mobileagent.domain.CapabilityId
import runtime.mobileagent.domain.GrantLifetime
import runtime.mobileagent.domain.SnapshotGrantBinding
import runtime.mobileagent.domain.WorkspaceBackendType

/** Stable semantics identifiers used by device tests and accessibility tooling. */
object AgentTestTags {
    const val SCREEN = "agents.screen"
    const val LIST = "agents.list"
    const val NEW = "agents.new"
    const val QUERY = "agents.query"
    const val SUMMARY = "agents.summary"
    const val CARD_PREFIX = "agents.card."
    const val EDITOR = "agents.editor"
    const val NAME = "agents.editor.name"
    const val PROMPT = "agents.editor.prompt"
    const val SAVE = "agents.editor.save"
    const val CANCEL = "agents.editor.cancel"
    const val RESOURCES = "agents.editor.resources"
    const val GRANTS = "agents.editor.grants"
    const val GRANT_ADD = "agents.editor.grants.add"
    const val GRANT_ROW_PREFIX = "agents.editor.grants.row."
    const val GRANT_TOGGLE_PREFIX = "agents.editor.grants.toggle."
    const val GRANT_CAPABILITY = "agents.editor.grants.capability"
    const val GRANT_WORKSPACE = "agents.editor.grants.workspace"
    const val GRANT_SCOPE = "agents.editor.grants.scope"
    const val GRANT_SKILL = "agents.editor.grants.skill"
    const val GRANT_LIFETIME = "agents.editor.grants.lifetime"
    const val GRANT_LIFETIME_CONTEXT = "agents.editor.grants.lifetime.context"
    const val GRANT_SHELL = "agents.editor.grants.shell.execute"
    const val SKIP_TOOL_CONFIRMATIONS = "agents.editor.skip_tool_confirmations"
    const val SKIP_ROOT_READ_CONFIRMATIONS = "agents.editor.skip_root_read_confirmations"
    const val WORKSPACE_PRESET = "agents.editor.workspace_preset"
    const val WORKSPACE_PRESET_SELECTOR = "agents.editor.workspace_preset.workspace"
    const val WORKSPACE_PRESET_READ_ONLY = "agents.editor.workspace_preset.read_only"
    const val WORKSPACE_PRESET_READ_WRITE = "agents.editor.workspace_preset.read_write"
    const val WORKSPACE_DEFAULT = "agents.editor.workspace_default"
    const val WORKSPACE_DEFAULT_SELECTOR = "agents.editor.workspace_default.selector"
    const val WORKSPACE_ACCESS = "agents.workspace_access"
    const val WORKSPACE_ACCESS_SAF = "agents.workspace_access.saf"
    const val WORKSPACE_ACCESS_PRIVILEGED = "agents.workspace_access.privileged"
    const val WORKSPACE_ACCESS_FULL_DEVICE = "agents.workspace_access.full_device"
    const val CONTEXT_POLICY = "agents.editor.context_policy"
    const val CONTEXT_POLICY_AUTO = "agents.editor.context_policy.auto"
    const val CONTEXT_POLICY_INPUT_BUDGET = "agents.editor.context_policy.input_budget"
    const val CONTEXT_POLICY_HISTORY_MESSAGES = "agents.editor.context_policy.history_messages"
    const val CONTEXT_POLICY_HISTORY_TURNS = "agents.editor.context_policy.history_turns"
    const val CONTEXT_POLICY_ROUNDS = "agents.editor.context_policy.rounds"
    const val CONTEXT_POLICY_REQUESTS = "agents.editor.context_policy.requests"
    const val CONTEXT_POLICY_MODEL_TOKENS = "agents.editor.context_policy.model_tokens"
    const val CONTEXT_POLICY_ADVANCED = "agents.editor.context_policy.advanced"
    const val CONTEXT_POLICY_KEEP_RECENT = "agents.editor.context_policy.keep_recent"
    const val CONTEXT_POLICY_SOFT_LIMIT = "agents.editor.context_policy.soft_limit"
    const val CONTEXT_POLICY_TARGET = "agents.editor.context_policy.target"
    const val CONTEXT_POLICY_MAX_COMPACTIONS = "agents.editor.context_policy.max_compactions"
    const val SNAPSHOT = "agents.snapshot"
}

data class AgentCardUi(
    val id: String,
    val name: String,
    val revision: Int,
    val modelLabel: String = "",
    val status: String = "",
    val mode: runtime.mobileagent.domain.AgentMode = runtime.mobileagent.domain.AgentMode.NORMAL,
)

data class AgentModelOptionUi(
    val id: String,
    val label: String,
    val role: String,
    val capabilities: Set<String> = emptySet(),
)

data class PromptRevisionUi(
    val id: String,
    val revision: Int,
    val label: String,
    val template: String,
    val createdAt: String = "",
    val parentRevisionId: String? = null,
    val active: Boolean = false,
)

data class AgentResourceBindingUi(
    val id: String,
    val name: String,
    val type: String,
    val enabled: Boolean,
    val permissionSummary: String = "",
    /** Whether this resource can be added or removed from the Agent in the editor. */
    val selectable: Boolean = true,
    /** Whether an association is currently active; paused existing Skill associations may persist. */
    val available: Boolean = true,
) {
    val active: Boolean get() = enabled && available

    fun withAssociation(selected: Boolean): AgentResourceBindingUi {
        if (!selectable || (selected && !available)) return this
        return copy(
            enabled = selected,
            selectable = available || selected,
            permissionSummary = if (!selected && type == "skill" && !available) {
                "未关联；技能可用后才能绑定"
            } else permissionSummary,
        )
    }
}

/** Safe, display-only workspace metadata.  It intentionally has no root/URI/path field. */
data class AgentWorkspaceUi(
    val id: String,
    val displayName: String,
    val backendType: WorkspaceBackendType,
    val readable: Boolean,
    val writable: Boolean,
    val quotaBytes: Long?,
    val maxFileBytes: Long,
    val enabled: Boolean,
    val revision: Long,
    val isRoot: Boolean = false,
)

/** A canonical grant plus labels resolved from the current workspace/Skill inventory. */
data class AgentGrantUi(
    val grant: CapabilityGrant,
    val workspaceName: String? = null,
    val skillName: String? = null,
    val expired: Boolean = false,
    val policyStale: Boolean = false,
    val enabled: Boolean = !grant.revoked && !expired && !policyStale,
    val skillTrusted: Boolean = true,
)

/** Trusted Skill package identity is retained for exact binding, but never rendered as a path. */
data class AgentTrustedSkillUi(
    val installId: String,
    val packageHash: String,
    val name: String,
    val enabled: Boolean,
    val trusted: Boolean,
    val capabilities: Set<String> = emptySet(),
    val grantRevision: Int = 0,
)

/** Snapshot binding labels are display-only; the canonical binding remains the source of truth. */
data class AgentSnapshotGrantUi(
    val binding: SnapshotGrantBinding,
    val workspaceName: String? = null,
)

/**
 * Draft for one new canonical grant.  The context-free Agent editor may persist only ONCE or
 * PERSISTENT lifetimes; TASK/SESSION grants are created by a runtime flow with real identities.
 */
data class AgentGrantDraftUi(
    val capability: CapabilityId = CapabilityId(CapabilityId.FILE_LIST),
    val workspaceId: String? = null,
    val pathScope: String? = null,
    val lifetime: GrantLifetime = GrantLifetime.PERSISTENT,
    val skillInstallId: String? = null,
)

enum class AgentWorkspaceAccessPreset { READ_ONLY, READ_WRITE }

/** One explicit, user-selected convenience bundle; persistence still writes canonical grants. */
data class AgentWorkspaceGrantPresetUi(
    val workspaceId: String,
    val access: AgentWorkspaceAccessPreset,
)

/**
 * Presentation-only projection of the workspace access broker.
 *
 * The feature never receives a URI, device path, serial, or authority token.
 * A host that has not wired the broker leaves this value unavailable and the
 * actions below remain disabled.  The broker, rather than this screen, owns
 * SAF persistence and elevated-directory handles.
 */
data class AgentWorkspaceAccessUi(
    val selectedWorkspaceName: String? = null,
    val selectedBackendLabel: String? = null,
    val availableWorkspaceCount: Int = 0,
    val canChooseSaf: Boolean = false,
    val canBrowsePrivileged: Boolean = false,
    /**
     * The selected privileged channel is a Root channel, so the entry does not open a directory
     * browser: it asks for an absolute device path that is attached as a Root workspace. The host
     * sets this from the selected Authority; the label below must match the real behaviour.
     */
    val privilegedEntryIsRoot: Boolean = false,
    val fullDeviceFilesEnabled: Boolean = false,
    val fullDeviceFilesEligible: Boolean = false,
    /**
     * Present only when the Agent's current workspace is an attached Root directory. The host fills
     * it from the live canonical grants so the edit dialog never starts from a guess.
     */
    val rootPermissions: RootWorkspacePermissionsUiState? = null,
    val status: String = "",
)

data class AgentEditorUi(
    val id: String? = null,
    val name: String = "",
    val modelOptions: List<AgentModelOptionUi> = emptyList(),
    val chatModelId: String? = null,
    val visionModelId: String? = null,
    val embeddingModelId: String? = null,
    val rerankerModelId: String? = null,
    val prompt: String = "",
    val promptRevisions: List<PromptRevisionUi> = emptyList(),
    val parameters: Map<String, String> = emptyMap(),
    val parameterSchema: List<String> = emptyList(),
    /** Canonical JSON stored in AgentProfile.contextPolicyJson; unknown keys survive a save. */
    val contextPolicyJson: String = "{}",
    /** Transient text draft for the context/auto-compaction form; never persisted directly. */
    val contextPolicyDraft: AgentContextPolicyDraftUi = AgentContextPolicyDraftUi(),
    val resourceBindings: List<AgentResourceBindingUi> = emptyList(),
    val retrievalMode: String = "explicit",
    val skipToolConfirmations: Boolean = false,
    /**
     * Root read-only opt-in, stored as its own metadata key. It is separate from
     * [skipToolConfirmations] because the global switch must never authorize a Root read, and it
     * only affects conversations started after the edit (snapshots freeze their own settings).
     */
    val skipRootReadConfirmations: Boolean = false,
    val webSearchEnabled: Boolean = false,
    val snapshotLabel: String = "",
    val revision: Int = 0,
    val workspaces: List<AgentWorkspaceUi> = emptyList(),
    val grants: List<AgentGrantUi> = emptyList(),
    val trustedSkills: List<AgentTrustedSkillUi> = emptyList(),
    val snapshotGrantBindings: List<AgentSnapshotGrantUi> = emptyList(),
    val grantDraft: AgentGrantDraftUi? = null,
    /** Only the default for future conversations; existing sessions keep their own binding. */
    val defaultWorkspaceId: String? = null,
    /** Optimistic-concurrency revision of [defaultWorkspaceId]; zero means no stored row. */
    val defaultWorkspaceRevision: Long = 0L,
    val workspacePresetWorkspaceId: String? = null,
    val workspaceGrantPreset: AgentWorkspaceGrantPresetUi? = null,
    val workspaceAccess: AgentWorkspaceAccessUi = AgentWorkspaceAccessUi(),
    val characterCard: runtime.mobileagent.domain.ImportedCharacterCard? = null,
    val characterCardLoading: Boolean = false,
    /** Unsaved import data; discarded with the editor and never written to SavedStateHandle. */
    val pendingCharacterWorldBook: runtime.mobileagent.domain.worldbook.WorldBookDocument? = null,
    val mode: runtime.mobileagent.domain.AgentMode = runtime.mobileagent.domain.AgentMode.NORMAL,
)

data class AgentsUiState(
    val agents: List<AgentCardUi> = emptyList(),
    val selectedAgentId: String? = null,
    val summary: AgentEditorUi? = null,
    val editor: AgentEditorUi? = null,
    val editorOpen: Boolean = false,
    val editorDirty: Boolean = false,
    val hasRerankerModels: Boolean = false,
    val query: String = "",
    val language: String = "zh-CN",
    val loading: Boolean = false,
    /** True while an asynchronous workspace selection belongs to the open editor. */
    val workspaceSelectionBusy: Boolean = false,
    val error: String? = null,
    val status: String = "",
    /** False only when the VM could not resolve its injected grant port. */
    val grantStoreAvailable: Boolean = true,
    val grantStoreError: String? = null,
    val characterImport: CharacterCardImportUi? = null,
    val characterImportBusy: Boolean = false,
)

enum class AgentCompactPane { BOTH, LIST, DETAIL }

data class AgentsActions(
    val onQuery: (String) -> Unit = {},
    val onSelectAgent: (String) -> Unit = {},
    val onOpenEditor: (String?) -> Unit = {},
    val onCloseEditor: () -> Unit = {},
    val onEditorChange: (AgentEditorUi) -> Unit = {},
    val onSave: () -> Unit = {},
    val onSavePromptRevision: () -> Unit = {},
    val onRestorePrompt: (String) -> Unit = {},
    val onToggleResource: (String, Boolean) -> Unit = { _, _ -> },
    val onSnapshot: () -> Unit = {},
    /** Workspace selection is owned by the host WorkspaceAccess broker. */
    val onSetDefaultWorkspace: (String?) -> Unit = {},
    val onChooseSafWorkspace: () -> Unit = {},
    val onBrowsePrivilegedWorkspace: () -> Unit = {},
    /** Opens the in-place permission editor for an already attached Root workspace. */
    val onEditRootWorkspacePermissions: () -> Unit = {},
    val onToggleFullDeviceFiles: (Boolean) -> Unit = {},
    val onImportCharacter: () -> Unit = {},
    val onCharacterImportChange: (CharacterCardImportUi) -> Unit = {},
    val onConfirmCharacterImport: () -> Unit = {},
    val onCancelCharacterImport: () -> Unit = {},
)

@Composable
fun AgentsScreen(
    state: AgentsUiState,
    actions: AgentsActions = AgentsActions(),
    modifier: Modifier = Modifier,
    showPageTitle: Boolean = true,
    compactPane: AgentCompactPane = AgentCompactPane.BOTH,
    renderEditorAsPage: Boolean = false,
) {
    val zh = state.language.equals("zh-CN", true)
    CharacterCardImportDialog(state, actions)
    if (state.editor != null && renderEditorAsPage) {
        AgentEditorPage(
            editor = state.editor,
            actions = actions,
            zh = zh,
            error = state.error,
            grantStoreAvailable = state.grantStoreAvailable,
            grantStoreError = state.grantStoreError,
            workspaceSelectionBusy = state.workspaceSelectionBusy,
            modifier = modifier,
        )
        return
    }
    BoxWithConstraints(modifier.fillMaxSize().padding(16.dp).testTag(AgentTestTags.SCREEN)) {
        val wide = maxWidth >= 720.dp
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AgentListPane(state, actions, Modifier.weight(0.38f).fillMaxSize().verticalScroll(rememberScrollState()), showPageTitle)
                Column(Modifier.weight(0.62f).fillMaxSize().verticalScroll(rememberScrollState())) { AgentSummary(state, actions) }
            }
        } else if (compactPane == AgentCompactPane.DETAIL) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { AgentSummary(state, actions) }
        } else if (compactPane == AgentCompactPane.LIST) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                AgentListPane(state, actions, Modifier.fillMaxWidth(), showPageTitle)
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AgentListPane(state, actions, Modifier.fillMaxWidth(), showPageTitle)
                AgentSummary(state, actions)
            }
        }
    }
    state.editor?.let {
        AgentEditorDialog(
            editor = it,
            actions = actions,
            zh = state.language.equals("zh-CN", true),
            error = state.error,
            grantStoreAvailable = state.grantStoreAvailable,
            grantStoreError = state.grantStoreError,
            workspaceSelectionBusy = state.workspaceSelectionBusy,
        )
    }
}

@Composable
private fun AgentListPane(state: AgentsUiState, actions: AgentsActions, modifier: Modifier, showPageTitle: Boolean) {
    val zh = state.language.equals("zh-CN", true)
    Column(modifier.testTag(AgentTestTags.LIST)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (showPageTitle) {
                Text(stringResource(R.string.ui_agents_8039b104), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            Button(onClick = { actions.onOpenEditor(null) }, modifier = Modifier.testTag(AgentTestTags.NEW)) {
                Text(stringResource(R.string.ui_new_agent_5a36831a))
            }
        }
        OutlinedButton(onClick = actions.onImportCharacter, enabled = !state.characterImportBusy && state.editor == null,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("agents.character_import.open")) {
            Text(stringResource(R.string.character_card_open))
        }
        if (state.characterImportBusy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        if (state.agents.isNotEmpty() || state.query.isNotEmpty()) OutlinedTextField(
            state.query,
            actions.onQuery,
            label = { Text(stringResource(R.string.ui_filter_agents_3b62b75b)) },
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).testTag(AgentTestTags.QUERY),
        )
        if (state.status.isNotBlank()) {
            Card(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Text(
                    state.status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(12.dp),
                    maxLines = 5,
                )
            }
        }
        if (state.loading) CircularProgressIndicator(Modifier.padding(top = 16.dp))
        else if (state.error != null) {
            Card(
                Modifier.fillMaxWidth().padding(top = 16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            ) {
                Text(
                    state.error,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp),
                    maxLines = 5,
                )
            }
        }
        else {
            val visible = state.agents.filter { state.query.isBlank() || it.name.contains(state.query, true) }
            if (visible.isEmpty()) {
                Card(
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Text(
                        stringResource(R.string.ui_no_agents_available_79df1c1b),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
                visible.forEach { agent -> androidx.compose.runtime.key(agent.id) { AgentCard(agent, agent.id == state.selectedAgentId) { actions.onSelectAgent(agent.id) } } }
            }
        }
    }
}

@Composable
private fun AgentCard(agent: AgentCardUi, selected: Boolean, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .testTag("${AgentTestTags.CARD_PREFIX}${agent.id}"),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(agent.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                AgentCardModeBadge(agent.id, agent.mode)
                Text("r${agent.revision}", style = MaterialTheme.typography.labelSmall)
            }
            if (agent.modelLabel.isNotBlank()) Text(agent.modelLabel, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            if (agent.status.isNotBlank()) Text(agent.status, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun AgentSummary(state: AgentsUiState, actions: AgentsActions) {
    val zh = state.language.equals("zh-CN", true)
    val editor = state.summary
    if (editor == null) {
        Text(stringResource(R.string.ui_select_an_agent_to_view_its_1e797d37), modifier = Modifier.padding(24.dp))
        return
    }
    Column(Modifier.fillMaxWidth().testTag(AgentTestTags.SUMMARY)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(editor.name.ifBlank { if (zh) "智能体" else "Agent" }, style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.ui_revision_s_e36588e9, (editor.revision)), style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = { actions.onOpenEditor(state.selectedAgentId) }) { Text(stringResource(R.string.ui_edit_e9740dbb)) }
        }
        AgentSummaryModeSection(editor)
        if (editor.snapshotLabel.isNotBlank()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Text(editor.snapshotLabel, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(stringResource(R.string.ui_model_roles_fc5da317), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        ModelRoleRow(if (zh) "对话" else "Chat", editor.chatModelId, editor, actions, zh)
        ModelRoleRow(if (zh) "视觉（可选）" else "Vision (optional)", editor.visionModelId, editor, actions, zh)
        if (state.hasRerankerModels) {
            ModelRoleRow(if (zh) "重排" else "Reranker", editor.rerankerModelId, editor, actions, zh)
        }
        Text(stringResource(R.string.ui_prompt_44ac51fa), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text(editor.prompt.ifBlank { if (zh) "暂无提示词修订版。" else "No prompt revision is available." }, modifier = Modifier.padding(top = 6.dp))
        if (editor.promptRevisions.isNotEmpty()) {
            Text(stringResource(R.string.ui_prompt_history_93fee38e), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            editor.promptRevisions.forEach { revision ->
                Card(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text("r${revision.revision} · ${revision.label}", fontWeight = FontWeight.SemiBold)
                        if (revision.createdAt.isNotBlank()) Text(revision.createdAt, style = MaterialTheme.typography.labelSmall)
                        if (revision.active) Text(stringResource(R.string.ui_active_2b6e4af7), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Text(stringResource(R.string.ui_parameters_af94b2b3), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        if (editor.parameters.isEmpty()) Text(stringResource(R.string.ui_no_parameter_overrides_453a2861), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        editor.parameters.forEach { (name, value) -> Text("$name: $value", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        Text(stringResource(R.string.ui_context_auto_compaction_2e8cc503), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text(
            editor.contextPolicyDraft.summary(zh),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(stringResource(R.string.ui_resources_ccecd0da), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        if (editor.resourceBindings.isEmpty()) Text(stringResource(R.string.ui_no_knowledge_bases_or_skills_are_5b267557), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        editor.resourceBindings.forEach { binding ->
            Text(
                "${binding.name} · ${binding.type}${if (binding.active) "" else if (zh) "（未启用）" else " (disabled)"}${if (binding.permissionSummary.isBlank()) "" else " · ${binding.permissionSummary}"}",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Text(stringResource(R.string.ui_capability_grants_56d2de6d), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        if (!state.grantStoreAvailable || state.grantStoreError != null) {
            Text(
                state.grantStoreError ?: if (zh) "授权存储未就绪，无法编辑或创建授权。" else "Grant storage is unavailable; grants cannot be edited or created.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (editor.grants.isEmpty()) {
            Text(stringResource(R.string.ui_no_explicit_capability_grants_c2ccd114), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        } else {
            editor.grants.forEach { grant ->
                val location = listOfNotNull(grant.workspaceName, grant.grant.pathScope?.let { if (zh) "范围：$it" else "Scope: $it" }).joinToString(" · ")
                val stateLabel = when {
                    grant.grant.revoked -> if (zh) "已撤销" else "Revoked"
                    grant.policyStale -> if (zh) "策略已变更，需重新授权" else "Policy changed; reauthorize"
                    grant.expired -> if (zh) "已过期" else "Expired"
                    !grant.skillTrusted -> if (zh) "Skill 绑定未验证" else "Skill binding unverified"
                    else -> if (zh) "有效" else "Active"
                }
                Text(
                    listOfNotNull(
                        grant.grant.capability.value,
                        location.takeIf { it.isNotBlank() },
                        grantLifetimeLabel(grant.grant.lifetime, zh),
                        "r${grant.grant.revision}",
                        grant.skillName?.let { if (zh) "Skill：$it" else "Skill: $it" },
                        stateLabel,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        if (editor.trustedSkills.isNotEmpty()) {
            Text(stringResource(R.string.ui_trusted_skill_bindings_ab7c43ad), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            editor.trustedSkills.forEach { skill ->
                val status = when {
                    !skill.enabled -> if (zh) "未启用" else "Disabled"
                    skill.trusted -> if (zh) "已验证安装与授权" else "Verified install and grant"
                    else -> if (zh) "待授权或包已变化" else "Grant missing or package changed"
                }
                Text("${skill.name} · $status", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
        }
        if (editor.snapshotGrantBindings.isNotEmpty()) {
            Text(stringResource(R.string.ui_current_snapshot_grant_bindings_64946389), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            editor.snapshotGrantBindings.forEach { binding ->
                val scope = binding.binding.pathScope?.let { if (zh) "范围：$it" else "Scope: $it" }
                Text(
                    listOfNotNull(binding.binding.capability.value, binding.workspaceName, scope).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Text(stringResource(R.string.ui_retrieval_mode_s_14a0ab5e, retrievalLabel(editor.retrievalMode)), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
        OutlinedButton(onClick = actions.onSnapshot, modifier = Modifier.padding(top = 8.dp).testTag(AgentTestTags.SNAPSHOT)) {
            Text(stringResource(R.string.ui_start_a_new_conversation_with_this_014ebfd6))
        }
    }
}

@Composable
private fun ModelRoleRow(role: String, selectedId: String?, editor: AgentEditorUi, actions: AgentsActions, zh: Boolean) {
    val selected = editor.modelOptions.firstOrNull { it.id == selectedId }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(role, Modifier.weight(0.25f), style = MaterialTheme.typography.labelLarge)
        if (selected == null) Text(stringResource(R.string.ui_not_configured_8b6c7ecc), Modifier.weight(0.75f), style = MaterialTheme.typography.bodySmall)
        else FilterChip(selected = true, onClick = {}, enabled = false, label = { Text(selected.label) })
    }
}

@Composable
private fun AgentWorkspaceAccessCard(
    access: AgentWorkspaceAccessUi,
    actions: AgentsActions,
    zh: Boolean,
    modifier: Modifier = Modifier,
) {
    val connected = access.canChooseSaf || access.canBrowsePrivileged || access.fullDeviceFilesEligible
    Card(
        modifier = modifier.fillMaxWidth().testTag(AgentTestTags.WORKSPACE_ACCESS),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.ui_workspace_access_7dc4e36c),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                if (access.selectedWorkspaceName.isNullOrBlank()) {
                    if (zh) "尚未为此智能体选择工作区。每个会话会单独固定自己的工作区。" else "No workspace is selected for this Agent. Each conversation keeps its own workspace binding."
                } else {
                    if (zh) "当前工作区：${access.selectedWorkspaceName}" else "Current workspace: ${access.selectedWorkspaceName}"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            access.selectedBackendLabel?.takeIf { it.isNotBlank() }?.let {
                Text(
                    stringResource(R.string.ui_access_channel_s_e7931cea, (it)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                if (access.availableWorkspaceCount > 0) {
                    if (zh) "可选工作区：${access.availableWorkspaceCount} 个" else "Available workspaces: ${access.availableWorkspaceCount}"
                } else if (connected) {
                    if (zh) "暂时没有可用工作区" else "No workspace is currently available"
                } else {
                    if (zh) "工作区访问设置尚未连接；当前不会授予任何额外权限。" else "Workspace access is not connected; no extra permission is granted."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (connected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.error,
            )
            access.status.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = actions.onChooseSafWorkspace,
                    enabled = access.canChooseSaf,
                    modifier = Modifier.weight(1f).testTag(AgentTestTags.WORKSPACE_ACCESS_SAF),
                ) { Text(stringResource(R.string.ui_choose_phone_folder_b40c3e60), maxLines = 2) }
                OutlinedButton(
                    onClick = actions.onBrowsePrivilegedWorkspace,
                    enabled = access.canBrowsePrivileged,
                    modifier = Modifier.weight(1f).testTag(AgentTestTags.WORKSPACE_ACCESS_PRIVILEGED),
                ) { Text(
                    if (access.privilegedEntryIsRoot) {
                        stringResource(R.string.root_workspace_attach)
                    } else {
                        stringResource(R.string.ui_browse_device_directory_865b3714)
                    },
                    maxLines = 2,
                ) }
            }
            access.rootPermissions?.let { root ->
                OutlinedButton(
                    onClick = actions.onEditRootWorkspacePermissions,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .testTag(RootWorkspaceTestTags.PERMISSIONS_ENTRY),
                ) {
                    Text(
                        "${stringResource(R.string.agents_root_permissions_title)} · ${root.displayName}",
                        maxLines = 2,
                    )
                }
            }
            if (access.fullDeviceFilesEligible || access.fullDeviceFilesEnabled) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.ui_full_device_files_42f1a6aa), style = MaterialTheme.typography.labelLarge)
                        Text(
                            stringResource(R.string.ui_limited_to_what_adb_can_see_9b3f736d),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = access.fullDeviceFilesEnabled,
                        onCheckedChange = actions.onToggleFullDeviceFiles,
                        enabled = access.fullDeviceFilesEligible || access.fullDeviceFilesEnabled,
                        modifier = Modifier.testTag(AgentTestTags.WORKSPACE_ACCESS_FULL_DEVICE),
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentEditorDialog(
    editor: AgentEditorUi,
    actions: AgentsActions,
    zh: Boolean,
    error: String?,
    grantStoreAvailable: Boolean,
    grantStoreError: String?,
    workspaceSelectionBusy: Boolean,
) {
    AlertDialog(
        onDismissRequest = actions.onCloseEditor,
        title = { Text(agentEditorTitle(editor, zh)) },
        text = {
            AgentEditorFields(
                editor = editor,
                actions = actions,
                zh = zh,
                error = error,
                grantStoreAvailable = grantStoreAvailable,
                grantStoreError = grantStoreError,
                workspaceSelectionBusy = workspaceSelectionBusy,
                modifier = Modifier.verticalScroll(rememberScrollState()).testTag(AgentTestTags.EDITOR),
            )
        },
        confirmButton = {
            Button(
                onClick = actions.onSave,
                enabled = !workspaceSelectionBusy && !editor.characterCardLoading,
                modifier = Modifier.testTag(AgentTestTags.SAVE),
            ) {
                Text(stringResource(R.string.ui_save_ec8e6d58))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onCloseEditor, modifier = Modifier.testTag(AgentTestTags.CANCEL)) {
                Text(stringResource(R.string.ui_cancel_998b9c48))
            }
        },
    )
}

@Composable
private fun AgentEditorPage(
    editor: AgentEditorUi,
    actions: AgentsActions,
    zh: Boolean,
    error: String?,
    grantStoreAvailable: Boolean,
    grantStoreError: String?,
    workspaceSelectionBusy: Boolean,
    modifier: Modifier,
) {
    Surface(modifier.fillMaxSize().testTag("agents.editor.page")) {
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            AgentEditorFields(
                editor = editor,
                actions = actions,
                zh = zh,
                error = error,
                grantStoreAvailable = grantStoreAvailable,
                grantStoreError = grantStoreError,
                workspaceSelectionBusy = workspaceSelectionBusy,
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).testTag(AgentTestTags.EDITOR),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = actions.onCloseEditor, modifier = Modifier.testTag(AgentTestTags.CANCEL)) {
                    Text(stringResource(R.string.ui_cancel_998b9c48))
                }
                Button(
                    onClick = actions.onSave,
                    enabled = !workspaceSelectionBusy && !editor.characterCardLoading,
                    modifier = Modifier.testTag(AgentTestTags.SAVE),
                ) {
                    Text(stringResource(R.string.ui_save_ec8e6d58))
                }
            }
        }
    }
}

private fun agentEditorTitle(editor: AgentEditorUi, zh: Boolean): String =
    if (editor.id == null) {
        if (zh) "新建智能体" else "New agent"
    } else {
        if (zh) "编辑智能体" else "Edit agent"
    }

@Composable
private fun AgentEditorFields(
    editor: AgentEditorUi,
    actions: AgentsActions,
    zh: Boolean,
    error: String?,
    grantStoreAvailable: Boolean,
    grantStoreError: String?,
    workspaceSelectionBusy: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (editor.id == null) {
            val hasModel = editor.modelOptions.any { it.isChatOption() }
            Text(
                stringResource(if (hasModel) R.string.agent_setup_basics else R.string.agent_setup_no_models),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("agents.editor.setup"),
            )
        }
        OutlinedTextField(
            editor.name,
            { actions.onEditorChange(editor.copy(name = it)) },
            label = { Text(stringResource(R.string.ui_name_dd4dc4c5)) },
            modifier = Modifier.fillMaxWidth().testTag(AgentTestTags.NAME),
        )
        RoleDropdown(if (zh) "对话" else "Chat", editor.chatModelId, editor.modelOptions, "CHAT", zh) { actions.onEditorChange(editor.copy(chatModelId = it)) }
        AgentEditorModeSection(editor, actions)
        OutlinedTextField(
            editor.prompt,
            { actions.onEditorChange(editor.copy(prompt = it)) },
            label = { Text(stringResource(R.string.agent_setup_prompt)) },
            minLines = 3,
            modifier = Modifier.fillMaxWidth().testTag(AgentTestTags.PROMPT),
        )
        var showPromptHistory by androidx.compose.runtime.saveable.rememberSaveable(editor.id) { mutableStateOf(false) }
        CharacterCardEditorFields(editor, actions, zh)
        if (editor.promptRevisions.isNotEmpty()) {
            TextButton(onClick = { showPromptHistory = !showPromptHistory }) {
                Text(stringResource(R.string.ui_prompt_history_s_cb99ff1a, (editor.promptRevisions.size)))
            }
            if (showPromptHistory) editor.promptRevisions.filter { !it.active }.forEach { revision ->
                TextButton(onClick = { actions.onRestorePrompt(revision.id) }) {
                    Text(stringResource(R.string.ui_load_r_s_s_a0b0fd26, (revision.revision), (revision.label)))
                }
            }
        }
        var moreModels by rememberSaveable(editor.id) {
            mutableStateOf(editor.visionModelId != null || editor.rerankerModelId != null || editor.parameters.isNotEmpty())
        }
        TextButton(
            onClick = { moreModels = !moreModels },
            modifier = Modifier.fillMaxWidth().testTag("agents.editor.moreModels"),
        ) {
            Text(stringResource(if (moreModels) R.string.agent_less_models else R.string.agent_more_models))
        }
        if (moreModels) {
            RoleDropdown(if (zh) "视觉（可选）" else "Vision (optional)", editor.visionModelId, editor.modelOptions, "VISION", zh) { actions.onEditorChange(editor.copy(visionModelId = it)) }
            if (editor.modelOptions.any { it.role.equals("RERANKER", true) }) {
                RoleDropdown(if (zh) "重排" else "Reranker", editor.rerankerModelId, editor.modelOptions, "RERANKER", zh) { actions.onEditorChange(editor.copy(rerankerModelId = it)) }
            }
            Text(stringResource(R.string.ui_parameters_af94b2b3), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            val parameterNames = (editor.parameterSchema + editor.parameters.keys).distinct()
            if (parameterNames.isEmpty()) Text(stringResource(R.string.ui_parameter_schema_unavailable_no_override_fiel_4f661441), style = MaterialTheme.typography.bodySmall)
            parameterNames.forEach { name ->
                OutlinedTextField(
                    value = editor.parameters[name].orEmpty(),
                    onValueChange = { actions.onEditorChange(editor.copy(parameters = editor.parameters + (name to it))) },
                    label = { Text(name) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        RetrievalModePicker(editor, actions)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = editor.webSearchEnabled,
                onCheckedChange = { actions.onEditorChange(editor.copy(webSearchEnabled = it)) },
                modifier = Modifier.testTag("agents.editor.web_search"),
            )
            Column(Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.ui_allow_web_search_7d0fa1ad))
                Text(
                    stringResource(R.string.ui_use_the_configured_search_service_without_92bc0ab7),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Row(Modifier.fillMaxWidth().testTag(AgentTestTags.SKIP_TOOL_CONFIRMATIONS), verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = editor.skipToolConfirmations,
                onCheckedChange = { actions.onEditorChange(editor.copy(skipToolConfirmations = it)) },
            )
            Column(Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.ui_skip_tool_run_confirmations_e4481e04))
                Text(
                    stringResource(R.string.ui_new_conversations_can_run_tools_without_a6129257),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Row(Modifier.fillMaxWidth().testTag(AgentTestTags.SKIP_ROOT_READ_CONFIRMATIONS), verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = editor.skipRootReadConfirmations,
                onCheckedChange = { actions.onEditorChange(editor.copy(skipRootReadConfirmations = it)) },
            )
            Column(Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.agents_root_read_skip_label))
                Text(
                    stringResource(R.string.agents_root_read_skip_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        AgentContextPolicyCard(editor = editor, actions = actions, zh = zh, modifier = Modifier.padding(top = 8.dp))
        Column(Modifier.fillMaxWidth().testTag(AgentTestTags.RESOURCES)) {
            Text(stringResource(R.string.ui_resource_bindings_14fb156b), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            if (editor.resourceBindings.isEmpty()) Text(stringResource(R.string.ui_no_knowledge_bases_or_skills_are_e2526f0c), style = MaterialTheme.typography.bodySmall)
            editor.resourceBindings.forEach { binding ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = binding.active,
                        onCheckedChange = { actions.onToggleResource(binding.id, it) },
                        enabled = binding.selectable && binding.available,
                        modifier = Modifier.testTag("agents.resource.checkbox.${binding.id}"),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(binding.name)
                        Text("${binding.type} · ${binding.permissionSummary}", style = MaterialTheme.typography.labelSmall)
                    }
                    if (binding.type == "skill" && binding.enabled && !binding.available) {
                        TextButton(
                            onClick = { actions.onToggleResource(binding.id, false) },
                            modifier = Modifier.testTag("agents.resource.unbind.${binding.id}"),
                        ) { Text(stringResource(R.string.ui_unlink_7882f235)) }
                    }
                }
            }
        }
        AgentWorkspaceAccessCard(editor.workspaceAccess, actions, zh, modifier = Modifier.padding(top = 8.dp))
        AgentDefaultWorkspaceCard(
            editor = editor,
            actions = actions,
            zh = zh,
            enabled = grantStoreAvailable && grantStoreError == null && !workspaceSelectionBusy,
        )
        AgentGrantEditor(
            editor = editor,
            actions = actions,
            zh = zh,
            grantStoreAvailable = grantStoreAvailable,
            grantStoreError = grantStoreError,
        )
    }
}

@Composable
private fun AgentContextPolicyCard(
    editor: AgentEditorUi,
    actions: AgentsActions,
    zh: Boolean,
    modifier: Modifier = Modifier,
) {
    val draft = editor.contextPolicyDraft
    val invalid = remember(draft, editor.contextPolicyJson) { draft.invalidSetting(editor.contextPolicyJson) }
    val hint = invalid?.let { stringResource(it.hint) }
    fun errorFor(setting: ContextSetting): String? = hint.takeIf { setting == invalid }
    var advanced by rememberSaveable(editor.id) { mutableStateOf(false) }
    fun update(updated: AgentContextPolicyDraftUi) {
        actions.onEditorChange(editor.copy(contextPolicyDraft = updated))
    }
    Column(
        modifier.fillMaxWidth()
            .padding(vertical = 8.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
            .padding(10.dp)
            .testTag(AgentTestTags.CONTEXT_POLICY),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.ui_context_auto_compaction_2e8cc503), fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(R.string.ui_summarize_earlier_turns_while_keeping_the_bddcf43c),
            style = MaterialTheme.typography.bodySmall,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ui_auto_compaction_78571f2d), modifier = Modifier.weight(1f))
            Switch(
                checked = draft.autoCompact,
                onCheckedChange = { update(draft.copy(autoCompact = it)) },
                modifier = Modifier.testTag(AgentTestTags.CONTEXT_POLICY_AUTO),
            )
        }
        Text(draft.summary(zh), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ui_adapt_to_the_model_window_f6a84b14))
                Text(stringResource(R.string.ui_compact_at_the_available_input_threshold_6040fd8f),
                    style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = draft.modelAwareCompaction,
                onCheckedChange = { update(draft.copy(modelAwareCompaction = it)) },
                modifier = Modifier.testTag("agents.editor.context_policy.model_aware"))
        }
        Row {
            TextButton(
                onClick = { update(draft.recommended()) },
                modifier = Modifier.testTag("agents.editor.context_policy.recommended"),
            ) { Text(stringResource(R.string.ui_use_recommended_settings_6754f65f)) }
            TextButton(
                onClick = { advanced = !advanced },
                modifier = Modifier.testTag(AgentTestTags.CONTEXT_POLICY_ADVANCED),
            ) {
                Text(if (advanced) (if (zh) "收起高级设置" else "Hide advanced") else (if (zh) "高级设置" else "Advanced"))
            }
        }
        if (hint != null && (!advanced || invalid == ContextSetting.STORED)) {
            Text(hint, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (advanced) {
            // Even when automatic mode hides manual limits, a rejected number must remain editable.
            var repairingManual by remember(editor.id, draft.modelAwareCompaction) { mutableStateOf(false) }
            androidx.compose.runtime.LaunchedEffect(invalid, draft.modelAwareCompaction) {
                if (invalid?.manualOnly == true) repairingManual = true
            }
            Text(stringResource(R.string.ui_budgets_use_conservative_estimates_request_ca_e643af41),
                style = MaterialTheme.typography.bodySmall)
            ContextPolicyField(
                label = if (zh) "输入预算（保守估算单位）" else "Input budget (conservative estimate)",
                value = draft.maxInputTokens,
                testTag = AgentTestTags.CONTEXT_POLICY_INPUT_BUDGET,
                error = errorFor(ContextSetting.INPUT),
                placeholder = if (zh) "留空 = 模型可用窗口" else "Blank = model's available window",
            ) { update(draft.copy(maxInputTokens = it)) }
            if (!draft.modelAwareCompaction || repairingManual) {
                ContextPolicyField(
                    label = if (zh) "最大历史消息数" else "Max history messages",
                    value = draft.maxHistoryMessages,
                    testTag = AgentTestTags.CONTEXT_POLICY_HISTORY_MESSAGES,
                    error = errorFor(ContextSetting.MESSAGES),
                ) { update(draft.copy(maxHistoryMessages = it)) }
                ContextPolicyField(
                    label = if (zh) "最大历史轮数" else "Max history turns",
                    value = draft.maxHistoryTurns,
                    testTag = AgentTestTags.CONTEXT_POLICY_HISTORY_TURNS,
                    error = errorFor(ContextSetting.TURNS),
                ) { update(draft.copy(maxHistoryTurns = it)) }
                ContextPolicyField(
                    label = if (zh) "每段模型轮上限" else "Max model rounds per segment",
                    value = draft.maxModelRoundsPerSegment,
                    testTag = AgentTestTags.CONTEXT_POLICY_ROUNDS,
                    error = errorFor(ContextSetting.ROUNDS),
                ) { update(draft.copy(maxModelRoundsPerSegment = it)) }
            }
            ContextPolicyField(
                label = if (zh) "每次运行模型请求上限（含摘要）" else "Max model requests per run (incl. summaries)",
                value = draft.maxModelRequestsPerRun,
                testTag = AgentTestTags.CONTEXT_POLICY_REQUESTS,
                error = errorFor(ContextSetting.REQUESTS),
            ) { update(draft.copy(maxModelRequestsPerRun = it)) }
            ContextPolicyField(
                label = if (zh) "每次运行工具调用上限" else "Max tool calls per run",
                value = draft.maxToolCalls, testTag = "agents.editor.context_policy.tool_calls", error = errorFor(ContextSetting.TOOLS),
            ) { update(draft.copy(maxToolCalls = it)) }
            ContextPolicyField(
                label = if (zh) "运行准入时限（秒，已开始的操作继续接收）" else "Admission deadline (seconds; started work finishes)",
                value = draft.maxRuntimeSeconds, testTag = "agents.editor.context_policy.runtime_seconds", error = errorFor(ContextSetting.TIME),
            ) { update(draft.copy(maxRuntimeSeconds = it)) }
            ContextPolicyField(
                label = if (zh) "Python 模型调用费用上限（每次运行，token）" else "Python model.invoke fee ceiling (per run, tokens)",
                value = draft.pythonModelRunTokens,
                testTag = AgentTestTags.CONTEXT_POLICY_MODEL_TOKENS,
                error = errorFor(ContextSetting.PYTHON),
                placeholder = if (zh) "留空 = 不允许 Python 技能调用模型" else "Blank = Python skills may not call models",
            ) { update(draft.copy(pythonModelRunTokens = it)) }
            ContextPolicyField(
                label = if (zh) "保留最近轮数" else "Keep recent turns",
                value = draft.keepRecentTurns,
                testTag = AgentTestTags.CONTEXT_POLICY_KEEP_RECENT,
                error = errorFor(ContextSetting.KEEP),
            ) { update(draft.copy(keepRecentTurns = it)) }
            ContextPolicyField(
                label = if (zh) "软阈值百分比" else "Soft limit percent",
                value = draft.softLimitPercent,
                testTag = AgentTestTags.CONTEXT_POLICY_SOFT_LIMIT,
                error = errorFor(ContextSetting.SOFT),
            ) { update(draft.copy(softLimitPercent = it)) }
            ContextPolicyField(
                label = if (zh) "目标压缩百分比" else "Target percent",
                value = draft.targetPercent,
                testTag = AgentTestTags.CONTEXT_POLICY_TARGET,
                error = errorFor(ContextSetting.TARGET),
            ) { update(draft.copy(targetPercent = it)) }
            ContextPolicyField(
                label = if (zh) "每次运行压缩次数上限" else "Max compactions per run",
                value = draft.maxCompactionsPerRun,
                testTag = AgentTestTags.CONTEXT_POLICY_MAX_COMPACTIONS,
                error = errorFor(ContextSetting.COMPACTIONS),
            ) { update(draft.copy(maxCompactionsPerRun = it)) }
        }
    }
}

@Composable
private fun ContextPolicyField(
    label: String,
    value: String,
    testTag: String,
    error: String?,
    placeholder: String? = null,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { placeholder?.let { Text(it) } },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { message -> { Text(message) } },
        modifier = Modifier.fillMaxWidth().testTag(testTag),
    )
}

@Composable
private fun AgentDefaultWorkspaceCard(
    editor: AgentEditorUi,
    actions: AgentsActions,
    zh: Boolean,
    enabled: Boolean,
) {
    val defaultWorkspace = editor.workspaces.firstOrNull { it.id == editor.defaultWorkspaceId }
    val activeReadGrant = editor.defaultWorkspaceId?.let { workspaceId ->
        editor.grants.any { item ->
            item.enabled && !item.grant.revoked && !item.expired && item.skillTrusted &&
                item.grant.workspaceId == workspaceId &&
                item.grant.lifetime == GrantLifetime.PERSISTENT &&
                item.grant.capability.value in setOf(
                    CapabilityId.WORKSPACE_ENUMERATE,
                    CapabilityId.FILE_LIST,
                    CapabilityId.FILE_STAT,
                    CapabilityId.FILE_READ_TEXT,
                )
        }
    } ?: true
    Column(
        Modifier.fillMaxWidth()
            .padding(vertical = 8.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
            .padding(10.dp)
            .testTag(AgentTestTags.WORKSPACE_DEFAULT),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.ui_default_workspace_for_new_conversations_a2e3217d),
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            if (zh) {
                "选择后长期授予此 Agent 文件读写权限，不含 Shell；已有会话不变。"
            } else {
                "Grant this Agent persistent file access to the selected workspace, excluding Shell. Existing sessions keep their binding."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        WorkspaceDropdown(
            selectedId = editor.defaultWorkspaceId,
            workspaces = editor.workspaces,
            zh = zh,
            enabled = enabled,
            testTag = AgentTestTags.WORKSPACE_DEFAULT_SELECTOR,
            allowAgentScope = false,
            allowClearSelection = true,
            emptySelectionLabel = if (zh) "不设置默认（新会话不绑定）" else "No default (new conversations unbound)",
            onSelect = actions.onSetDefaultWorkspace,
        )
        Text(
            if (zh) "当前默认：${defaultWorkspace?.displayName ?: "未设置"}"
            else "Current default: ${defaultWorkspace?.displayName ?: "Not set"}",
            style = MaterialTheme.typography.bodySmall,
        )
        defaultWorkspace?.let { workspace ->
            Text(
                workspaceAccessModeLabel(workspace, zh),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!activeReadGrant) {
            Text(
                if (zh) {
                    "该默认工作区的读取授权已撤销或不可用；系统不会自动恢复。重新选择该工作区可再次授权。"
                } else {
                    "Read access for this default is revoked or unavailable and will not be restored automatically. Select it again to authorize it again."
                },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("agents.editor.workspaceDefault.invalid"),
            )
        }
    }
}

private val agentCapabilityOptions = listOf(
    CapabilityId(CapabilityId.WORKSPACE_ENUMERATE),
    CapabilityId(CapabilityId.FILE_LIST),
    CapabilityId(CapabilityId.FILE_STAT),
    CapabilityId(CapabilityId.FILE_READ_TEXT),
    CapabilityId(CapabilityId.FILE_WRITE_TEXT),
    CapabilityId(CapabilityId.FILE_CREATE_DIRECTORY),
    CapabilityId(CapabilityId.FILE_MOVE),
    CapabilityId(CapabilityId.FILE_DELETE),
    CapabilityId(CapabilityId.MEMORY_READ),
    CapabilityId(CapabilityId.MEMORY_SEARCH),
    CapabilityId(CapabilityId.MEMORY_APPEND),
    CapabilityId(CapabilityId.MEMORY_REPLACE),
    CapabilityId(CapabilityId.SHELL_EXECUTE),
)

private fun capabilityLabel(capability: CapabilityId, zh: Boolean): String = when (capability.value) {
    CapabilityId.WORKSPACE_ENUMERATE -> if (zh) "workspace.enumerate（工作区枚举）" else "workspace.enumerate (workspace list)"
    CapabilityId.FILE_LIST -> if (zh) "file.list（文件列表）" else "file.list (list files)"
    CapabilityId.FILE_STAT -> if (zh) "file.stat（文件信息）" else "file.stat (file metadata)"
    CapabilityId.FILE_READ_TEXT -> if (zh) "file.read_text（读取文本）" else "file.read_text (read text)"
    CapabilityId.FILE_WRITE_TEXT -> if (zh) "file.write_text（写入文本）" else "file.write_text (write text)"
    CapabilityId.FILE_CREATE_DIRECTORY -> if (zh) "file.create_directory（创建目录）" else "file.create_directory (create directory)"
    CapabilityId.FILE_MOVE -> if (zh) "file.move（移动文件）" else "file.move (move files)"
    CapabilityId.FILE_DELETE -> if (zh) "file.delete（删除文件）" else "file.delete (delete files)"
    CapabilityId.MEMORY_READ -> if (zh) "memory.read（读取记忆）" else "memory.read (read memory)"
    CapabilityId.MEMORY_SEARCH -> if (zh) "memory.search（搜索记忆）" else "memory.search (search memory)"
    CapabilityId.MEMORY_APPEND -> if (zh) "memory.append（追加记忆）" else "memory.append (append memory)"
    CapabilityId.MEMORY_REPLACE -> if (zh) "memory.replace（替换记忆）" else "memory.replace (replace memory)"
    CapabilityId.SHELL_EXECUTE -> if (zh) "shell.execute（高风险命令）" else "shell.execute (high risk)"
    else -> capability.value
}

private val agentEditorGrantLifetimes = listOf(GrantLifetime.ONCE, GrantLifetime.PERSISTENT)

private fun grantLifetimeLabel(lifetime: GrantLifetime, zh: Boolean): String = when (lifetime) {
    GrantLifetime.ONCE -> if (zh) "单次（ONCE）" else "Once (ONCE)"
    GrantLifetime.TASK -> if (zh) "任务（TASK）" else "Task (TASK)"
    GrantLifetime.SESSION -> if (zh) "会话（SESSION）" else "Session (SESSION)"
    GrantLifetime.PERSISTENT -> if (zh) "长期（PERSISTENT）" else "Persistent (PERSISTENT)"
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun AgentGrantEditor(
    editor: AgentEditorUi,
    actions: AgentsActions,
    zh: Boolean,
    grantStoreAvailable: Boolean,
    grantStoreError: String?,
) {
    val grantEditorReady = grantStoreAvailable && grantStoreError == null
    Column(Modifier.fillMaxWidth().testTag(AgentTestTags.GRANTS)) {
        Text(stringResource(R.string.ui_advanced_permissions_e86be370), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        grantStoreError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (!grantStoreAvailable) {
            Text(
                stringResource(R.string.ui_grant_storage_is_unavailable_grant_changes_f1d5338e),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        val ordinaryWorkspaces = editor.workspaces.filterNot { it.isRoot }
        val presetWorkspaceId = editor.workspacePresetWorkspaceId
            ?.takeIf { selected -> ordinaryWorkspaces.any { it.id == selected } }
            ?: ordinaryWorkspaces.firstOrNull { it.enabled }?.id
        Column(
            Modifier.fillMaxWidth()
                .padding(vertical = 8.dp)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                .padding(10.dp)
                .testTag(AgentTestTags.WORKSPACE_PRESET),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.ui_quick_file_tool_grant_850a14d4), fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.ui_choose_a_saf_or_app_workspace_dcd4edaf),
                style = MaterialTheme.typography.bodySmall,
            )
            WorkspaceDropdown(
                selectedId = presetWorkspaceId,
                workspaces = ordinaryWorkspaces,
                zh = zh,
                enabled = grantEditorReady && ordinaryWorkspaces.any { it.enabled },
                testTag = AgentTestTags.WORKSPACE_PRESET_SELECTOR,
                allowAgentScope = false,
            ) { workspaceId ->
                actions.onEditorChange(
                    editor.copy(
                        workspacePresetWorkspaceId = workspaceId,
                        workspaceGrantPreset = null,
                    ),
                )
            }
            if (ordinaryWorkspaces.none { it.enabled }) {
                // A Root-only Agent is not broken. Root grants are bound to a device directory in
                // the explicit foreground Root flow, so this ordinary-workspace preset cannot list
                // one; saying "no workspace is available" here would be a false error state.
                val rootWorkspaces = editor.workspaces.filter { it.isRoot && it.enabled }
                if (rootWorkspaces.isEmpty()) {
                    Text(
                        stringResource(R.string.ui_no_workspace_is_available_choose_a_67498e4c),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Text(
                        stringResource(R.string.root_workspace_only, rootWorkspaces.joinToString(", ") { it.displayName }),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        presetWorkspaceId?.let { workspaceId ->
                            actions.onEditorChange(
                                editor.copy(
                                    workspacePresetWorkspaceId = workspaceId,
                                    workspaceGrantPreset = AgentWorkspaceGrantPresetUi(
                                        workspaceId,
                                        AgentWorkspaceAccessPreset.READ_ONLY,
                                    ),
                                ),
                            )
                        }
                    },
                    enabled = grantEditorReady && presetWorkspaceId != null,
                    modifier = Modifier.testTag(AgentTestTags.WORKSPACE_PRESET_READ_ONLY),
                ) { Text(stringResource(R.string.ui_allow_reading_b738171d)) }
                Button(
                    onClick = {
                        presetWorkspaceId?.let { workspaceId ->
                            actions.onEditorChange(
                                editor.copy(
                                    workspacePresetWorkspaceId = workspaceId,
                                    workspaceGrantPreset = AgentWorkspaceGrantPresetUi(
                                        workspaceId,
                                        AgentWorkspaceAccessPreset.READ_WRITE,
                                    ),
                                ),
                            )
                        }
                    },
                    enabled = grantEditorReady && editor.workspaces.any {
                        it.id == presetWorkspaceId && it.enabled && it.writable
                    },
                    modifier = Modifier.testTag(AgentTestTags.WORKSPACE_PRESET_READ_WRITE),
                ) { Text(stringResource(R.string.ui_allow_reading_and_writing_c57f45b3)) }
            }
            editor.workspaceGrantPreset?.let { preset ->
                Text(
                    if (zh) {
                        "待保存：${if (preset.access == AgentWorkspaceAccessPreset.READ_ONLY) "只读" else "读写"}。"
                    } else {
                        "Pending: ${if (preset.access == AgentWorkspaceAccessPreset.READ_ONLY) "read-only" else "read-write"}."
                    },
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                stringResource(R.string.ui_start_a_new_conversation_with_this_a6054013),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (editor.grants.isEmpty()) {
            Text(stringResource(R.string.ui_no_existing_grants_44bd93be), style = MaterialTheme.typography.bodySmall)
        } else {
            editor.grants.forEach { grant ->
                val location = listOfNotNull(
                    grant.workspaceName,
                    grant.grant.pathScope?.let { if (zh) "范围：$it" else "Scope: $it" },
                ).joinToString(" · ")
                val stateLabel = when {
                    grant.grant.revoked -> if (zh) "已撤销" else "Revoked"
                    grant.expired -> if (zh) "已过期" else "Expired"
                    !grant.skillTrusted -> if (zh) "Skill 绑定未验证" else "Skill binding unverified"
                    grant.policyStale && grant.enabled -> if (zh) "重新授权待保存" else "Reauthorization pending save"
                    grant.policyStale -> if (zh) "策略已变更，需重新授权" else "Policy changed; reauthorize"
                    grant.enabled -> if (zh) "有效" else "Active"
                    else -> if (zh) "待撤销" else "Pending revoke"
                }
                Row(
                    Modifier.fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("${AgentTestTags.GRANT_ROW_PREFIX}${grant.grant.grantId}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = grant.enabled,
                        onCheckedChange = { checked ->
                            actions.onEditorChange(
                                editor.copy(grants = editor.grants.map {
                                    if (it.grant.grantId == grant.grant.grantId) it.copy(enabled = checked) else it
                                }),
                            )
                        },
                        enabled = !grant.grant.revoked && !grant.expired && grant.skillTrusted,
                        modifier = Modifier.testTag("${AgentTestTags.GRANT_TOGGLE_PREFIX}${grant.grant.grantId}"),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(capabilityLabel(grant.grant.capability, zh))
                        Text(
                            listOfNotNull(location.takeIf { it.isNotBlank() }, grantLifetimeLabel(grant.grant.lifetime, zh), "r${grant.grant.revision}", stateLabel).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        grant.skillName?.let { Text(stringResource(R.string.ui_trusted_skill_s_0f8385b9, (it)), style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }
        if (editor.grantDraft == null) {
            OutlinedButton(
                onClick = { actions.onEditorChange(editor.copy(grantDraft = AgentGrantDraftUi())) },
                enabled = grantEditorReady,
                modifier = Modifier.fillMaxWidth().testTag(AgentTestTags.GRANT_ADD),
            ) {
                Text(stringResource(R.string.ui_add_capability_grant_1165e325))
            }
        } else {
            AgentGrantDraftEditor(editor, actions, zh, grantEditorReady)
        }
    }
}

@Composable
private fun AgentGrantDraftEditor(editor: AgentEditorUi, actions: AgentsActions, zh: Boolean, enabled: Boolean) {
    val draft = editor.grantDraft ?: return
    Column(
        Modifier.fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.primary)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.ui_new_grant_saved_with_the_agent_4d02b849), fontWeight = FontWeight.SemiBold)
        CapabilityDropdown(draft.capability, zh, enabled) {
            actions.onEditorChange(
                editor.copy(
                    grantDraft = draft.copy(
                        capability = it,
                        workspaceId = if (it.value == CapabilityId.SHELL_EXECUTE) null else draft.workspaceId,
                        pathScope = if (it.value == CapabilityId.SHELL_EXECUTE) null else draft.pathScope,
                    ),
                ),
            )
        }
        if (draft.capability.value == CapabilityId.SHELL_EXECUTE) {
            Text(
                stringResource(R.string.ui_shell_execute_is_effective_only_when_ba884065),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(AgentTestTags.GRANT_SHELL),
            )
        }
        WorkspaceDropdown(
            selectedId = draft.workspaceId,
            workspaces = editor.workspaces.filterNot { it.isRoot },
            zh = zh,
            enabled = enabled && draft.capability.value != CapabilityId.SHELL_EXECUTE,
            testTag = AgentTestTags.GRANT_WORKSPACE,
            allowAgentScope = true,
        ) { workspaceId -> actions.onEditorChange(editor.copy(grantDraft = draft.copy(workspaceId = workspaceId))) }
        OutlinedTextField(
            value = draft.pathScope.orEmpty(),
            onValueChange = { actions.onEditorChange(editor.copy(grantDraft = draft.copy(pathScope = it.ifBlank { null }))) },
            enabled = enabled && draft.capability.value != CapabilityId.SHELL_EXECUTE,
            label = { Text(stringResource(R.string.ui_relative_scope_optional_14c79525)) },
            supportingText = { Text(stringResource(R.string.ui_use_a_workspace_relative_scope_never_ccc95195)) },
            modifier = Modifier.fillMaxWidth().testTag(AgentTestTags.GRANT_SCOPE),
        )
        val hasEditorLifetimeContext = draft.lifetime in agentEditorGrantLifetimes
        Text(
            if (zh) {
                if (hasEditorLifetimeContext) {
                    "此编辑页只创建单次或长期授权。TASK/SESSION 只能由具有真实任务或会话上下文的运行时流程创建。"
                } else {
                    "当前草稿包含 TASK/SESSION，但此编辑页没有真实任务或会话上下文；保存将被拒绝且不会写入授权。请在运行时流程中创建。"
                }
            } else {
                if (hasEditorLifetimeContext) {
                    "This editor creates only ONCE or PERSISTENT grants. TASK/SESSION grants require a real task or conversation context from a runtime flow."
                } else {
                    "This draft contains TASK/SESSION, but this editor has no real task or conversation context. Saving is rejected and no grant is written; create it from a runtime flow."
                }
            },
            color = if (hasEditorLifetimeContext) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag(AgentTestTags.GRANT_LIFETIME_CONTEXT),
        )
        LifetimeSelector(draft.lifetime, zh, enabled) { lifetime ->
            actions.onEditorChange(editor.copy(grantDraft = draft.copy(lifetime = lifetime)))
        }
        SkillBindingDropdown(
            selectedId = draft.skillInstallId,
            skills = editor.trustedSkills,
            zh = zh,
            enabled = enabled,
        ) { installId -> actions.onEditorChange(editor.copy(grantDraft = draft.copy(skillInstallId = installId))) }
        TextButton(onClick = { actions.onEditorChange(editor.copy(grantDraft = null)) }, enabled = enabled) {
            Text(stringResource(R.string.ui_remove_this_new_grant_4e106b82))
        }
    }
}

@Composable
private fun CapabilityDropdown(selected: CapabilityId, zh: Boolean, enabled: Boolean, onSelect: (CapabilityId) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = { expanded = true },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag(AgentTestTags.GRANT_CAPABILITY),
    ) {
        Text(if (zh) "能力：${capabilityLabel(selected, true)}" else "Capability: ${capabilityLabel(selected, false)}", modifier = Modifier.fillMaxWidth())
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        agentCapabilityOptions.forEach { capability ->
            DropdownMenuItem(
                text = { Text(capabilityLabel(capability, zh)) },
                onClick = { expanded = false; onSelect(capability) },
            )
        }
    }
}

@Composable
private fun WorkspaceDropdown(
    selectedId: String?,
    workspaces: List<AgentWorkspaceUi>,
    zh: Boolean,
    enabled: Boolean,
    testTag: String,
    allowAgentScope: Boolean,
    allowClearSelection: Boolean = false,
    emptySelectionLabel: String? = null,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = workspaces.firstOrNull { it.id == selectedId }
    OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag(testTag)) {
        val selectedLabel = selected?.let { workspace ->
            "${workspace.displayName}（${workspaceAccessModeLabel(workspace, zh)}）"
        }
        Text(
            if (zh) "工作区：${selectedLabel ?: emptySelectionLabel ?: if (allowAgentScope) "Agent 级（不限定工作区）" else "请选择工作区"}"
            else "Workspace: ${selectedLabel ?: emptySelectionLabel ?: if (allowAgentScope) "Agent scoped (no workspace)" else "Choose a workspace"}",
            modifier = Modifier.fillMaxWidth(),
        )
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        if (allowClearSelection) {
            DropdownMenuItem(
                text = { Text(emptySelectionLabel ?: if (zh) "不设置默认" else "No default") },
                onClick = { expanded = false; onSelect(null) },
            )
        }
        if (allowAgentScope) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.ui_agent_scoped_no_workspace_7790b7e9)) },
                onClick = { expanded = false; onSelect(null) },
            )
        }
        workspaces.forEach { workspace ->
            DropdownMenuItem(
                text = {
                    Text(
                        "${workspace.displayName}（${workspaceAccessModeLabel(workspace, zh)}）" +
                            if (workspace.enabled) "" else if (zh) "（已停用）" else " (disabled)",
                    )
                },
                onClick = { expanded = false; onSelect(workspace.id) },
                enabled = workspace.enabled,
            )
        }
    }
}

private fun workspaceAccessModeLabel(workspace: AgentWorkspaceUi, zh: Boolean): String = when {
    workspace.readable && workspace.writable -> if (zh) "可读写" else "Read/write"
    workspace.readable -> if (zh) "只读" else "Read-only"
    workspace.writable -> if (zh) "仅写" else "Write-only"
    else -> if (zh) "不可访问" else "Unavailable"
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun LifetimeSelector(selected: GrantLifetime, zh: Boolean, enabled: Boolean, onSelect: (GrantLifetime) -> Unit) {
    Text(stringResource(R.string.ui_grant_lifetime_614735ae), style = MaterialTheme.typography.labelLarge, modifier = Modifier.testTag(AgentTestTags.GRANT_LIFETIME))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        agentEditorGrantLifetimes.forEach { lifetime ->
            FilterChip(
                selected = selected == lifetime,
                onClick = { onSelect(lifetime) },
                enabled = enabled,
                label = { Text(grantLifetimeLabel(lifetime, zh)) },
                modifier = Modifier.testTag("${AgentTestTags.GRANT_LIFETIME}.${lifetime.name.lowercase()}")
            )
        }
    }
}

@Composable
private fun SkillBindingDropdown(
    selectedId: String?,
    skills: List<AgentTrustedSkillUi>,
    zh: Boolean,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = skills.firstOrNull { it.installId == selectedId }
    OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag(AgentTestTags.GRANT_SKILL)) {
        Text(
            if (zh) "Skill 包绑定：${selected?.name ?: "无（Agent 级授权）"}"
            else "Skill package binding: ${selected?.name ?: "None (Agent scoped)"}",
            modifier = Modifier.fillMaxWidth(),
        )
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.ui_none_agent_scoped_c3eaddc7)) },
            onClick = { expanded = false; onSelect(null) },
        )
        skills.forEach { skill ->
            DropdownMenuItem(
                text = {
                    Text(
                        "${skill.name}${if (skill.trusted) "" else if (zh) "（未验证授权）" else " (grant not verified)"}",
                    )
                },
                onClick = { expanded = false; onSelect(skill.installId) },
                enabled = skill.trusted && skill.enabled,
            )
        }
    }
}

// A primary binding must satisfy AgentRepository.requireBindings, even for multimodal endpoints.
private fun AgentModelOptionUi.isChatOption() = role.equals("CHAT", true)

@Composable
private fun retrievalLabel(mode: String) = when (mode) {
    "explicit" -> stringResource(R.string.agent_retrieval_explicit)
    "automatic" -> stringResource(R.string.agent_retrieval_automatic)
    else -> mode
}

@Composable
private fun RetrievalModePicker(editor: AgentEditorUi, actions: AgentsActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth().testTag("agents.editor.retrieval"),
        ) {
            Text(stringResource(R.string.ui_retrieval_mode_s_14a0ab5e, retrievalLabel(editor.retrievalMode)))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf("explicit", "automatic").forEach { mode ->
                DropdownMenuItem(
                    text = { Text(retrievalLabel(mode)) },
                    onClick = {
                        open = false
                        actions.onEditorChange(editor.copy(retrievalMode = mode))
                    },
                    modifier = Modifier.testTag("agents.editor.retrieval.$mode"),
                )
            }
        }
    }
}

@Composable
private fun RoleDropdown(
    label: String,
    selectedId: String?,
    options: List<AgentModelOptionUi>,
    role: String,
    zh: Boolean,
    onSelect: (String?) -> Unit,
) {
    var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val matching = when (role.uppercase()) {
        "CHAT" -> options.filter { it.isChatOption() }
        "VISION" -> options.filter { it.role.equals("VISION", true) || "image" in it.capabilities }
        "RERANKER" -> options.filter { it.role.equals("RERANKER", true) }
        else -> emptyList()
    }
    val selected = options.firstOrNull { it.id == selectedId }
    Column {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth().testTag("agents.model.${role.lowercase()}")) {
            Text("$label: ${selected?.label ?: if (zh) "未配置" else "Not configured"}", modifier = Modifier.fillMaxWidth())
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (matching.isEmpty()) {
                DropdownMenuItem(text = { Text(stringResource(R.string.ui_no_s_models_available_2ccc24d2, (role))) }, onClick = { expanded = false }, enabled = false)
            } else {
                matching.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = { expanded = false; onSelect(option.id) },
                    )
                }
            }
        }
    }
}
