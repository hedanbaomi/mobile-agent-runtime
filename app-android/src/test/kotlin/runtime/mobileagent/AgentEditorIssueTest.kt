// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import runtime.mobileagent.integration.WorkspaceAccessErrorCode

class AgentEditorIssueTest {
    @Test
    fun onlyTypedFailuresSelectAnIssueAndRawBackendDetailsNeverReachTheUi() {
        val issue = AgentEditorIssue.GRANT_REVOKE
        val fallback = AgentEditorIssue.SAVE
        assertEquals(issue.code, AgentInputFailure(issue).agentIssue(fallback))
        assertEquals(issue.code, AgentStateFailure(issue).agentIssue(fallback))
        assertEquals(fallback.code, IllegalStateException(issue.code).agentIssue(fallback))
        assertEquals(fallback.code, IllegalArgumentException("private draft text").agentIssue(fallback))
        assertEquals(AgentEditorIssue.entries.size, AgentEditorIssue.entries.map { it.code }.distinct().size)
    }

    @Test
    fun changedDevicePolicyAndUncertainWritesAreDistinctFromOrdinarySelectionErrors() {
        val failure = assertThrows(AgentInputFailure::class.java) {
            requireAgentInput(false, AgentEditorIssue.DEVICE_CHANGED)
        }
        assertEquals(AgentEditorIssue.DEVICE_CHANGED, failure.issue)
        assertEquals(AgentEditorIssue.UNKNOWN, WorkspaceAccessErrorCode.UNKNOWN_OUTCOME.workspaceIssue())
        assertEquals(AgentEditorIssue.WORKSPACE_CHANNEL, WorkspaceAccessErrorCode.AUTHORITY_UNAVAILABLE.workspaceIssue())
        assertEquals(AgentEditorIssue.WORKSPACE_PERMISSION, WorkspaceAccessErrorCode.URI_PERMISSION_REQUIRED.workspaceIssue())
        assertEquals(AgentEditorIssue.WORKSPACE_REQUIRED, WorkspaceAccessErrorCode.WORKSPACE_NOT_FOUND.workspaceIssue())
    }
}
