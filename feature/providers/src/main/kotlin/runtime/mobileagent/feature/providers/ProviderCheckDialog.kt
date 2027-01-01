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
import runtime.mobileagent.domain.ApiFormat
import runtime.mobileagent.domain.InputModality
import runtime.mobileagent.domain.ModelFeature
import runtime.mobileagent.domain.ModelOperation
import runtime.mobileagent.domain.ModelRole
import runtime.mobileagent.domain.OutputLimitMode
import runtime.mobileagent.domain.isGoogleNative
import runtime.mobileagent.provider.CapabilityCheck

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
    val numbers = rememberConfigurationNumbers(state.models)
    var selected by remember(provider.id, provider.baseUrl, provider.apiFormat, operation) {
        mutableStateOf(candidates.singleOrNull())
    }
    val target = candidates.singleOrNull { it == selected }
    val format = ApiFormat.entries.firstOrNull { it.name == provider.apiFormat }
    val zh = state.language.equals("zh-CN", true)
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
                if (candidates.any { it.outputLimit != null }) {
                    Text(stringResource(R.string.provider_check_limits), style = MaterialTheme.typography.bodySmall)
                }
                if (candidates.size == 1 && target != null) {
                    Text(target.modelId, modifier = Modifier.testTag("provider.check.target"))
                    CheckConfiguration(numbers[target.id], target, zh)
                    if (!connection) CheckScope(target, format, connection, zh)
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
                                    CheckConfiguration(numbers[model.id], model, zh)
                                    CheckScope(model, format, connection, zh)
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

// Use the same per-name numbering on the card and in both confirmation dialogs.
// A list reorder must not rename a target or reveal its private storage ID.
@Composable
internal fun rememberConfigurationNumbers(models: List<ProviderModelUi>): Map<String, Int> = remember(models) {
    buildMap {
        for (group in models.groupBy { it.modelId }.values) {
            if (group.size < 2) continue
            group.sortedBy { it.id }.forEachIndexed { index, model -> put(model.id, index + 1) }
        }
    }
}

@Composable
private fun CheckConfiguration(number: Int?, model: ProviderModelUi, zh: Boolean) {
    val label = number?.let { stringResource(R.string.provider_configuration, it) }
    val role = ModelRole.entries.firstOrNull { it.name == model.role }?.let { roleLabel(it) } ?: model.role
    val limit = if (model.outputLimit != null || model.outputLimitMode == OutputLimitMode.AUTO.name) {
        outputLimitLabel(model, zh)
    } else null
    Text(listOfNotNull(label, role, limit).joinToString(" · "), style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun CheckScope(model: ProviderModelUi, format: ApiFormat?, connection: Boolean, zh: Boolean) {
    // Gemini reads the flags directly. OpenAI adapters also honor chat endpoint declarations.
    val google = format?.isGoogleNative() == true
    val endpoint = model.endpoint?.takeIf { !google && it.operations.isNotEmpty() }
    val chat = ModelOperation.CHAT in endpoint?.operations.orEmpty() ||
        model.role == ModelRole.CHAT.name || model.role == ModelRole.VISION.name
    val labels = buildList {
        if (!connection && format == ApiFormat.OPENAI_COMPATIBLE) add(capabilityLabel(CapabilityCheck.METADATA, zh))
        if (!connection && format == ApiFormat.OPENAI_RESPONSES) add(stringResource(R.string.provider_text_check))
        if (google || chat) {
            if ("stream" in model.capabilities || ModelFeature.STREAMING in endpoint?.features.orEmpty()) {
                add(capabilityLabel(CapabilityCheck.STREAM, zh))
            }
            if ("tools" in model.capabilities || ModelFeature.TOOL_CALLING in endpoint?.features.orEmpty()) {
                add(capabilityLabel(CapabilityCheck.TOOLS, zh))
            }
            if ("image" in model.capabilities || InputModality.IMAGE in endpoint?.inputModalities.orEmpty() ||
                (!google && model.role == ModelRole.VISION.name)) {
                add(capabilityLabel(CapabilityCheck.IMAGE, zh))
            }
        }
    }
    val summary = if (labels.isEmpty()) stringResource(R.string.provider_check_no_features)
        else labels.joinToString(if (zh) "、" else ", ")
    Text(
        stringResource(if (connection) R.string.provider_configured_features else R.string.provider_possible_checks, summary),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
