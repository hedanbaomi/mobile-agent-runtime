// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent.feature.providers

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun ProviderRemovalProgress(modifier: Modifier) {
    Column(
        modifier.fillMaxSize().testTag("provider.deleting"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Text(stringResource(R.string.provider_removing), Modifier.padding(top = 12.dp))
    }
}

@Composable
internal fun ProviderRemovalDialog(
    state: ProvidersUiState,
    actions: ProvidersActions,
    providerId: String?,
    modelId: String?,
    dismiss: () -> Unit,
) {
    val provider = state.providers.singleOrNull { it.id == providerId }
    val model = modelId?.let { id -> state.models.singleOrNull { it.id == id } }
    // Freeze the displayed owner and the corresponding callback. A refresh cannot adopt
    // a newer record behind this prompt, even if the visible names are identical.
    val shownProvider = remember { provider }
    val shownModel = remember { model }
    val remove = remember { if (modelId == null) actions.onDelete else actions.onDeleteModel }
    var submitted by remember { mutableStateOf(false) }
    if (provider == null || provider != shownProvider || state.selectedProviderId != providerId ||
        model != shownModel || (modelId != null && model == null) || state.loading || state.editorOpen
    ) {
        LaunchedEffect(Unit) { dismiss() }
        return
    }
    val checking = model == null && !state.deletePreviewReady
    val referenced = model == null && (state.deleteModelCount > 0 || state.deleteSnapshotCount > 0 ||
        state.models.isNotEmpty() || provider.modelCount > 0)
    ProviderAlertDialog(
        onDismissRequest = dismiss,
        title = {
            Text(stringResource(if (model != null) R.string.ui_delete_model_metadata_c109a272
                else R.string.ui_delete_provider_b27fe928))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(provider.name, style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("provider.delete.owner"))
                when {
                    model != null -> {
                        Text(model.modelId, modifier = Modifier.testTag("provider.delete.model"))
                        Text(stringResource(R.string.ui_this_removes_the_model_from_the_05f9aab4))
                    }
                    checking -> Text(stringResource(R.string.provider_remove_verifying))
                    else -> {
                        Text(stringResource(R.string.provider_remove_counts, state.deleteModelCount, state.deleteSnapshotCount))
                        Text(stringResource(if (referenced) R.string.provider_remove_blocked else R.string.provider_remove_consequences))
                    }
                }
            }
        },
        confirmButton = {
            if (checking) {
                TextButton(onClick = actions.onRefreshDeletePreview, modifier = Modifier.testTag("provider.delete.refresh")) {
                    Text(stringResource(R.string.provider_remove_refresh))
                }
            } else if (!referenced) {
                Button(
                    onClick = {
                        if (!submitted) {
                            submitted = true
                            dismiss()
                            remove(modelId ?: provider.id)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("provider.delete.confirm"),
                ) { Text(stringResource(R.string.ui_delete_5b875326)) }
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss, modifier = Modifier.testTag("provider.delete.cancel")) {
                Text(stringResource(if (referenced && !checking) R.string.provider_remove_close else R.string.ui_cancel_998b9c48))
            }
        },
    )
}
