// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.providers

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import runtime.mobileagent.domain.ModelRole

/** Bind a confirmation to the displayed destination and model, never an index in a refreshed list. */
@Composable
internal fun ProviderCheckDialog(
    operation: ProbeOperation,
    state: ProvidersUiState,
    actions: ProvidersActions,
    dismiss: () -> Unit,
) {
    val provider = state.providers.singleOrNull { it.id == state.selectedProviderId }
    if (provider == null || state.models.isEmpty() || state.editorOpen || state.probe.phase != ProbePhase.IDLE) {
        LaunchedEffect(Unit) { dismiss() }
        return
    }
    val connection = operation == ProbeOperation.CONNECTION
    val candidates = state.models
    var selected by remember(provider.id, provider.baseUrl, provider.apiFormat, operation) {
        mutableStateOf(candidates.singleOrNull())
    }
    val target = candidates.singleOrNull {
        it.id == selected?.id && it.modelId == selected?.modelId && it.role == selected?.role
    }
    ProviderAlertDialog(
        onDismissRequest = dismiss,
        title = {
            Text(stringResource(if (connection) R.string.ui_test_provider_connection_1033d112
                else R.string.ui_run_provider_probe_0d20bf18))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (connection) R.string.provider_connection_cost
                    else R.string.ui_connection_streaming_tools_and_images_may_5e7ca12d))
                Text(provider.name, style = MaterialTheme.typography.titleSmall)
                Text(provider.baseUrl, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (candidates.size == 1 && target != null) {
                    Text(target.modelId, modifier = Modifier.testTag("provider.check.target"))
                } else {
                    Text(stringResource(R.string.provider_choose_model), style = MaterialTheme.typography.labelLarge)
                    Column(Modifier.selectableGroup()) {
                        for (model in candidates) {
                            val checked = model.id == target?.id
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .testTag("provider.check.model.${model.id}")
                                    .selectable(checked, role = Role.RadioButton, onClick = { selected = model })
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = checked, onClick = null, modifier = Modifier.padding(end = 12.dp))
                                Column {
                                    Text(model.modelId)
                                    val role = ModelRole.entries.firstOrNull { it.name == model.role }
                                    Text(
                                        role?.let { roleLabel(it) } ?: model.role,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (target != null) {
                        dismiss()
                        if (connection) actions.onTestConnection(target.id) else actions.onProbe(target.id)
                    }
                },
                enabled = target != null && !state.loading,
                modifier = Modifier.testTag("provider.check.confirm"),
            ) {
                Text(stringResource(if (connection) R.string.ui_test_connection_00a680a7 else R.string.ui_run_probe_505e98f3))
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss, modifier = Modifier.testTag("provider.check.cancel")) {
                Text(stringResource(R.string.ui_cancel_998b9c48))
            }
        },
    )
}
