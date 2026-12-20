// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** A conversation opens only this two-page path. Ordinary settings own their own stack. */
enum class PhoneControlPage { SCREEN, CHANNEL }

internal enum class SettingsSection(val title: Int) {
    CHANNEL(R.string.sett_channel),
    SCREEN(R.string.sett_screen),
    SEARCH(R.string.sett_search_title),
    PROMPT(R.string.sett_root_prompt_title),
    PRIVACY(R.string.sett_privacy_diagnostics),
    BACKUP(R.string.sett_data_backup),
    FEATURES(R.string.sett_feature_entry),
}

@Composable
internal fun PhoneControlOverview(
    state: SettingsUiState,
    channelSummary: String,
    navigate: (SettingsSection) -> Unit,
) {
    Text(
        stringResource(R.string.sett_phone_control),
        modifier = Modifier.semantics { heading() }.padding(top = 8.dp),
        style = MaterialTheme.typography.titleMedium,
    )
    Card(Modifier.fillMaxWidth()) {
        OverviewRow(R.string.sett_channel, channelSummary, "settings.phone.channel") { navigate(SettingsSection.CHANNEL) }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        val screenSummary = when {
            !state.screenObservationEnabled -> R.string.sett_screen_off
            !state.screenObservationConnected -> R.string.sett_screen_waiting
            !state.screenActionsEnabled -> R.string.sett_screen_connected
            !state.screenActionsSupported -> R.string.sett_screen_unsupported
            !state.screenActionChannelReady -> R.string.sett_screen_needs_channel
            else -> R.string.sett_screen_actions
        }
        OverviewRow(R.string.sett_screen, stringResource(screenSummary), "settings.phone.screen") {
            navigate(SettingsSection.SCREEN)
        }
    }
}

@Composable
internal fun SettingsDirectory(onSelect: (SettingsSection) -> Unit, onAbout: () -> Unit) {
    Card(Modifier.fillMaxWidth().testTag("settings.directory")) {
        listOf(SettingsSection.SEARCH, SettingsSection.PROMPT, SettingsSection.PRIVACY,
            SettingsSection.BACKUP, SettingsSection.FEATURES).forEach { section ->
            OverviewRow(section.title, null, "settings.open.${section.name.lowercase()}") { onSelect(section) }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
        OverviewRow(R.string.about_title, null, "settings.open_about", onAbout)
    }
}

@Composable
internal fun OverviewRow(title: Int, summary: String?, tag: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .testTag(tag)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.sett_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
