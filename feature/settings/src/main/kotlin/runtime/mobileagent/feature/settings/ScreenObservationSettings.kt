// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.settings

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

/** App consent, Android service connectivity and assisted actions are independent controls. */
@Composable
internal fun ScreenObservationCard(
    state: SettingsUiState,
    actions: SettingsActions,
    channelSummary: String,
    onChannel: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    var confirmingActions by remember(state.screenObservationEnabled) { mutableStateOf(false) }
    val tone = MaterialTheme.colorScheme.onSurfaceVariant
    val help = MaterialTheme.typography.bodyMedium
    Card(Modifier.fillMaxWidth().testTag("settings.screen_observation")) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SettingSwitch(stringResource(R.string.sett_observation_allow), state.screenObservationEnabled,
                { if (it) confirming = true else actions.onScreenObservationEnabled(false) },
                labelClickable = true, modifier = Modifier.testTag("settings.screen_observation.enabled"))
            Text(stringResource(R.string.sett_observation_help), style = help, color = tone)
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sett_observation_title), Modifier.weight(1f))
                Text(stringResource(if (state.screenObservationConnected) R.string.sett_observation_connected
                    else R.string.sett_observation_waiting),
                    modifier = Modifier.testTag("settings.screen_observation.status"), style = help, color = tone)
            }
            if (!state.screenObservationConnected) {
                Text(stringResource(R.string.sett_observation_setup), style = help, color = tone)
            }
            OutlinedButton(onClick = actions.onOpenAccessibilitySettings,
                modifier = Modifier.heightIn(min = 48.dp).testTag("settings.screen_observation.settings")) {
                Text(stringResource(R.string.sett_observation_open_settings))
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
            SettingSwitch(stringResource(R.string.sett_observation_actions_allow), state.screenActionsEnabled,
                { if (it) confirmingActions = true else actions.onScreenActionsEnabled(false) },
                labelClickable = true,
                enabled = state.screenObservationEnabled && (state.screenActionsSupported || state.screenActionsEnabled),
                modifier = Modifier.testTag("settings.screen_observation.actions"))
            Text(stringResource(R.string.sett_observation_actions_help), style = help, color = tone)
            if (!state.screenActionsSupported || (state.screenActionsEnabled && !state.screenActionChannelReady)) {
                Text(stringResource(if (state.screenActionsSupported) R.string.sett_screen_channel_help
                    else R.string.sett_screen_unsupported), style = help, color = tone,
                    modifier = Modifier.testTag("settings.screen_observation.channel_hint"))
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
        val needsChannel = state.screenActionsSupported && state.screenActionsEnabled && !state.screenActionChannelReady
        OverviewRow(if (needsChannel) R.string.sett_screen_choose_channel else R.string.sett_channel,
            channelSummary, "settings.screen_observation.channel", onClick = onChannel)
    }
    if (confirming) ConsentDialog(
        title = stringResource(R.string.sett_observation_disclosure_title),
        message = stringResource(R.string.sett_observation_disclosure),
        confirm = stringResource(R.string.sett_observation_confirm),
        cancel = stringResource(R.string.ui_cancel_998b9c48),
        dismiss = { confirming = false },
        allow = { actions.onScreenObservationEnabled(true) },
    )
    if (confirmingActions) ConsentDialog(
        title = stringResource(R.string.sett_observation_actions_title),
        message = stringResource(R.string.sett_observation_actions_disclosure),
        confirm = stringResource(R.string.sett_observation_actions_confirm),
        cancel = stringResource(R.string.ui_cancel_998b9c48),
        dismiss = { confirmingActions = false },
        allow = { actions.onScreenActionsEnabled(true) },
    )
}

// Resolve all four strings in the settings page's language before creating a separate window.
@Composable
private fun ConsentDialog(
    title: String,
    message: String,
    confirm: String,
    cancel: String,
    dismiss: () -> Unit,
    allow: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { dismiss(); allow() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(cancel) } },
    )
}
