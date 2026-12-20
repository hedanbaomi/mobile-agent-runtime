// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.lifecycle.SavedStateHandle
import runtime.mobileagent.domain.AgentProfile

internal sealed interface AgentEditorTarget {
    data class Open(val profile: AgentProfile?) : AgentEditorTarget
    data object Missing : AgentEditorTarget
}

/** Opening a non-null deleted Agent ID must never fall back to a blank new-Agent form. */
internal fun resolveAgentEditorTarget(
    id: String?,
    savedStateHandle: SavedStateHandle,
    editorIdKey: String,
    lookup: (String) -> AgentProfile?,
): AgentEditorTarget {
    if (id == null) return AgentEditorTarget.Open(null)
    val existing = lookup(id)
    if (existing != null) return AgentEditorTarget.Open(existing)
    if (savedStateHandle.get<String>(editorIdKey) == id) savedStateHandle.remove<String>(editorIdKey)
    return AgentEditorTarget.Missing
}
