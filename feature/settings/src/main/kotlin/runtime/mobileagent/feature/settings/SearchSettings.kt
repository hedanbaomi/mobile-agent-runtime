// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import runtime.mobileagent.domain.WebSearchProvider

enum class SearchSaveFeedback(val label: Int?, val problem: Boolean = false) {
    NONE(null),
    SAVING(R.string.search_saving),
    UPDATING(R.string.search_updating),
    PROVIDER_FAILED(R.string.search_provider_failed, true),
    ENABLED(R.string.search_enabled),
    DISABLED(R.string.search_disabled),
    REMOVED(R.string.search_removed),
    UPDATE_FAILED(R.string.search_update_failed, true),
    SAVED(R.string.search_saved),
    CHANGED(R.string.search_changed, true),
    INVALID(R.string.search_invalid, true),
    FAILED(R.string.search_failed, true);

    val busy get() = this == SAVING || this == UPDATING
}

@Composable
internal fun SearchSettings(state: SettingsUiState, actions: SettingsActions,
    apiKey: String, editKey: (String) -> Unit) {
    Card(Modifier.fillMaxWidth().testTag("settings.web_search")) {
        val saving = state.searchSaveFeedback.busy
        val ready = state.searchReady && !saving
        var providerMenu by remember { mutableStateOf(false) }
        val providerName = WebSearchProvider.fromId(state.webSearchProviderId)?.displayName.orEmpty()
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectorRow(
                stringResource(R.string.search_provider_label),
                providerName.ifBlank { stringResource(R.string.search_select) },
                { providerMenu = true },
                enabled = !saving,
            ) {
                DropdownMenu(providerMenu, { providerMenu = false }) {
                    WebSearchProvider.entries.forEach { provider ->
                        DropdownMenuItem(text = { Text(provider.displayName) }, onClick = {
                            providerMenu = false
                            if (provider.id != state.webSearchProviderId) actions.onWebSearchProvider(provider.id)
                        }, modifier = Modifier.testTag("settings.web_search.provider.${provider.id}"))
                    }
                }
            }
            Text(
                stringResource(R.string.sett_search_key_help),
                style = MaterialTheme.typography.bodySmall,
            )
            if (state.webSearchProviderId == WebSearchProvider.DEEPSEEK.id) {
                Text(stringResource(R.string.sett_search_deepseek_help), style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = apiKey,
                enabled = !saving,
                onValueChange = editKey,
                modifier = Modifier.fillMaxWidth().testTag("settings.web_search.key"),
                label = { Text("$providerName API Key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            state.searchSaveFeedback.label?.let {
                Text(stringResource(it), Modifier.testTag("settings.web_search.feedback"),
                    color = if (state.searchSaveFeedback.problem) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary)
            }
            ActionRow {
                Button(onClick = { actions.onSaveWebSearch(state.webSearchProviderId, apiKey) }, enabled = ready && apiKey.isNotBlank(),
                    modifier = Modifier.testTag("settings.web_search.save")) {
                    Text(stringResource(R.string.sett_search_save_enable))
                }
                if (state.webSearchConfigured) {
                    OutlinedButton(enabled = ready, onClick = { actions.onClearWebSearch(state.webSearchProviderId) }) { Text(stringResource(R.string.sett_search_remove_key)) }
                }
            }
            SettingSwitch(
                stringResource(R.string.search_enable),
                state.webSearchEnabled,
                { actions.onWebSearchEnabled(state.webSearchProviderId, it) },
                enabled = ready && state.webSearchConfigured,
            )
            Text(
                stringResource(
                    when {
                        apiKey.isNotEmpty() && !saving -> R.string.search_unsaved
                        state.webSearchConfigured -> R.string.search_configured
                        else -> R.string.search_unconfigured
                    },
                    providerName,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
