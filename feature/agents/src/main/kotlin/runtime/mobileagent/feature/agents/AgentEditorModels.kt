// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.agents

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

// The same eligibility rules drive the menu and preflight. AgentRepository remains authoritative.
internal enum class AgentModelSlot(val label: Int) {
    CHAT(R.string.agent_slot_chat),
    VISION(R.string.agent_slot_vision),
    RERANKER(R.string.agent_slot_reranker);

    fun accepts(option: AgentModelOptionUi): Boolean =
        option.role.equals(name, ignoreCase = true) || (this == VISION && "image" in option.capabilities)
}

private const val MAX_DROPDOWN_CHOICES = 6

internal fun AgentEditorUi.modelProblem(): Int? {
    fun missing(slot: AgentModelSlot, id: String?) =
        id != null && modelOptions.none { it.id == id && slot.accepts(it) }

    return when {
        name.isBlank() -> R.string.agent_name_required
        modelOptions.none(AgentModelSlot.CHAT::accepts) -> R.string.agent_setup_no_models
        chatModelId == null -> R.string.agent_chat_required
        missing(AgentModelSlot.CHAT, chatModelId) -> R.string.agent_replace_chat
        missing(AgentModelSlot.VISION, visionModelId) -> R.string.agent_replace_vision
        missing(AgentModelSlot.RERANKER, rerankerModelId) -> R.string.agent_replace_reranker
        else -> null
    }
}

@Composable
internal fun AgentModelPicker(
    slot: AgentModelSlot,
    selectedId: String?,
    options: List<AgentModelOptionUi>,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember(slot, options, selectedId) { mutableStateOf(false) }
    val matching = remember(slot, options) { options.filter(slot::accepts) }
    val selected = matching.firstOrNull { it.id == selectedId }
    val value = selected?.label ?: stringResource(
        if (selectedId == null) R.string.ui_not_configured_8b6c7ecc else R.string.agent_model_missing,
    )
    val tag = "agents.model.${slot.name.lowercase()}"
    Column {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth().testTag(tag),
        ) {
            Text(stringResource(R.string.agent_slot_value, stringResource(slot.label), value), Modifier.fillMaxWidth())
        }
        if (matching.size > MAX_DROPDOWN_CHOICES) {
            if (expanded) {
                AgentModelChooser(slot, tag, matching, selectedId, dismiss = { expanded = false }) {
                    expanded = false
                    onSelect(it)
                }
            }
            return@Column
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 320.dp),
        ) {
            if (slot != AgentModelSlot.CHAT && selectedId != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.agent_clear_model)) },
                    onClick = { expanded = false; onSelect(null) },
                    modifier = Modifier.testTag("$tag.clear"),
                )
            }
            if (matching.isEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_no_s_models_available_2ccc24d2, slot.name)) },
                    onClick = { expanded = false },
                    enabled = false,
                )
            }
            matching.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = { expanded = false; onSelect(option.id) },
                )
            }
        }
    }
}
