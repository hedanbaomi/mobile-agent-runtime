// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import runtime.mobileagent.feature.agents.AgentsUiState
import runtime.mobileagent.integration.WorkspaceAccessErrorCode

/** Only these codes travel through the host's String error slots. Resolve them in the active locale. */
internal enum class AgentEditorIssue(val label: Int) {
    NAME(R.string.agent_issue_name),
    MODEL(R.string.agent_issue_model),
    RETRIEVAL(R.string.agent_issue_retrieval),
    PARAMETERS(R.string.agent_issue_parameters),
    SKILL_UNAVAILABLE(R.string.agent_issue_skill_unavailable),
    SKILL_CHANGED(R.string.agent_issue_skill_changed),
    GRANT_STORAGE(R.string.agent_issue_grant_storage),
    GRANT_READ(R.string.agent_issue_grant_read),
    GRANT_CHANGED(R.string.agent_issue_grant_changed),
    GRANT_EXPIRED(R.string.agent_issue_grant_expired),
    GRANT_MISSING(R.string.agent_issue_grant_missing),
    GRANT_MISMATCH(R.string.agent_issue_grant_mismatch),
    GRANT_REVOKE(R.string.agent_issue_grant_revoke),
    GRANT_CONTEXT(R.string.agent_issue_grant_context),
    SHELL_SCOPE(R.string.agent_issue_shell_scope),
    ROOT_SCOPE(R.string.agent_issue_root_scope),
    WORKSPACE_REQUIRED(R.string.agent_issue_workspace_required),
    WORKSPACE_PATH(R.string.agent_issue_workspace_path),
    WORKSPACE_READ(R.string.agent_issue_workspace_read),
    WORKSPACE_READ_ONLY(R.string.agent_issue_workspace_read_only),
    WORKSPACE_DEFAULT(R.string.agent_issue_workspace_default),
    WORKSPACE_CHANGED(R.string.agent_issue_workspace_changed),
    WORKSPACE_STORAGE(R.string.agent_issue_workspace_storage),
    WORKSPACE_PERMISSION(R.string.agent_issue_workspace_permission),
    WORKSPACE_CHANNEL(R.string.agent_issue_workspace_channel),
    WORKSPACE_RESULT(R.string.agent_issue_workspace_result),
    DEVICE_REQUIREMENTS(R.string.agent_issue_device_requirements),
    DEVICE_CHANGED(R.string.agent_issue_device_changed),
    DEVICE_CHANNEL(R.string.agent_issue_device_channel),
    DEVICE_RESULT(R.string.agent_issue_device_result),
    SAVE(R.string.agent_issue_save),
    SELECT(R.string.agent_issue_select),
    CONVERSATION(R.string.agent_issue_conversation),
    UNKNOWN(R.string.agent_issue_unknown),
    CONTEXT(R.string.agent_issue_context);

    val code = "AGENT_EDITOR_$name"
}

internal class AgentInputFailure(val issue: AgentEditorIssue) : IllegalArgumentException(issue.code)
internal class AgentStateFailure(val issue: AgentEditorIssue) : IllegalStateException(issue.code)

internal fun requireAgentInput(valid: Boolean, issue: AgentEditorIssue) {
    if (!valid) throw AgentInputFailure(issue)
}

/** A storage exception can contain user data. Never use its message as a label, code or format argument. */
internal fun Exception.agentIssue(fallback: AgentEditorIssue): String = when (this) {
    is AgentInputFailure -> issue
    is AgentStateFailure -> issue
    else -> fallback
}.code

internal fun WorkspaceAccessErrorCode.workspaceIssue(): AgentEditorIssue = when (this) {
    WorkspaceAccessErrorCode.WORKSPACE_NOT_FOUND -> AgentEditorIssue.WORKSPACE_REQUIRED
    WorkspaceAccessErrorCode.AUTHORITY_NOT_SELECTED,
    WorkspaceAccessErrorCode.AUTHORITY_UNAVAILABLE -> AgentEditorIssue.WORKSPACE_CHANNEL
    WorkspaceAccessErrorCode.URI_PERMISSION_REQUIRED,
    WorkspaceAccessErrorCode.CAPABILITY_DENIED -> AgentEditorIssue.WORKSPACE_PERMISSION
    WorkspaceAccessErrorCode.UNKNOWN_OUTCOME -> AgentEditorIssue.UNKNOWN
    WorkspaceAccessErrorCode.CONFLICT,
    WorkspaceAccessErrorCode.INVALID_REQUEST,
    WorkspaceAccessErrorCode.UNSUPPORTED,
    WorkspaceAccessErrorCode.PERSISTENCE_FAILED -> AgentEditorIssue.WORKSPACE_RESULT
}

@Composable
internal fun presentAgentEditor(
    state: AgentsUiState,
    language: String,
    characterImport: CharacterCardImportState,
): AgentsUiState = state.copy(
    language = language,
    characterImport = characterImport.preview,
    characterImportBusy = characterImport.busy,
    error = characterImport.error ?: agentIssueText(state.error),
    grantStoreError = agentIssueText(state.grantStoreError),
)

@Composable
private fun agentIssueText(value: String?): String? {
    if (value == null) return null
    val issue = AgentEditorIssue.entries.firstOrNull { it.code == value } ?: return value
    return stringResource(issue.label)
}
