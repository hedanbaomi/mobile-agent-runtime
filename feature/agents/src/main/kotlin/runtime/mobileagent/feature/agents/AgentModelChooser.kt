// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.agents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** A separate list keeps the final option reachable even with long provider and model names. */
@Composable
internal fun AgentModelChooser(
    slot: AgentModelSlot,
    tag: String,
    options: List<AgentModelOptionUi>,
    selectedId: String?,
    dismiss: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    // Do not persist the filter or use it to inspect any provider credentials.
    var query by remember { mutableStateOf("") }
    val filtered = remember(options, query) {
        val terms = query.trim().split(' ').filter { it.isNotEmpty() }
        if (terms.isEmpty()) options else options.filter { model ->
            terms.all { model.label.contains(it, ignoreCase = true) }
        }
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                .widthIn(max = 560.dp).fillMaxWidth().heightIn(max = 520.dp),
        ) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it.take(160) },
                        label = { Text(stringResource(R.string.agent_model_filter)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); focus.clearFocus() }),
                        modifier = Modifier.weight(1f).testTag("$tag.filter"),
                    )
                    TextButton(onClick = dismiss, modifier = Modifier.testTag("$tag.cancel")) {
                        Text(stringResource(R.string.ui_cancel_998b9c48))
                    }
                }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup().testTag("$tag.choices"),
                ) {
                    if (selectedId != null && slot != AgentModelSlot.CHAT && query.isBlank()) {
                        item {
                            TextButton(onClick = { onSelect(null) }, modifier = Modifier.testTag("$tag.clear")) {
                                Text(stringResource(R.string.agent_clear_model))
                            }
                        }
                    }
                    if (filtered.isEmpty()) {
                        item { Text(stringResource(R.string.agent_model_no_matches), Modifier.padding(12.dp)) }
                    }
                    items(filtered, key = { it.id }) { option ->
                        val selected = option.id == selectedId
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected, role = Role.RadioButton) { onSelect(option.id) }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(selected, onClick = null)
                            Text(option.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
