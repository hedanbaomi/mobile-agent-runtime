// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.agents

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

enum class AgentBindingHint(@StringRes val label: Int) {
    KNOWLEDGE(R.string.agent_binding_knowledge),
    PAUSED(R.string.agent_skill_paused),
    DISABLED(R.string.agent_skill_disabled),
    UNVERIFIED(R.string.agent_skill_unverified),
    READY(R.string.agent_skill_ready),
    MISSING(R.string.agent_skill_missing),
    UNLINKED(R.string.agent_skill_unlinked),
    WORLD_BOOK(R.string.agent_book_active),
    WORLD_BOOK_DISABLED(R.string.agent_book_disabled),
}

enum class AgentNotice(@StringRes val label: Int) {
    SAVED(R.string.agent_saved),
    WORKSPACE_SAVED(R.string.agent_workspace_saved),
    PROMPT_RESTORED(R.string.agent_prompt_restored),
}

// Resource IDs are scoped to their own stores. A stale row cannot supply availability or
// selectability, or change another kind of resource that happens to share the same ID.
fun AgentEditorUi.withResourceSelection(target: AgentResourceBindingUi, enabled: Boolean): AgentEditorUi {
    val current = resourceBindings.singleOrNull { it.type == target.type && it.id == target.id } ?: return this
    if (current != target) return this
    val updated = current.withAssociation(enabled)
    if (updated == current) return this
    return copy(resourceBindings = resourceBindings.map { if (it == current) updated else it })
}

@Composable
internal fun AgentResourceBindingUi.description(includeState: Boolean = false): String {
    val kind = when (type) {
        "knowledge" -> stringResource(R.string.agent_kind_knowledge)
        "skill" -> stringResource(R.string.agent_kind_skill)
        "worldbook" -> stringResource(R.string.agent_kind_book)
        else -> type
    }
    val state = if (!includeState) null else when {
        !enabled -> stringResource(R.string.agent_binding_not_linked)
        !available -> stringResource(R.string.agent_binding_inactive)
        else -> stringResource(R.string.agent_binding_linked)
    }
    return listOfNotNull(kind, state, hint?.let { stringResource(it.label) }).joinToString(" · ")
}
