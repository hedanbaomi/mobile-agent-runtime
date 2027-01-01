// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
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
    DirectoryHeading(R.string.sett_phone_optional)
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
internal fun OverviewRow(title: Int, summary: String?, tag: String, step: Int? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .testTag(tag)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (step != null) {
            Box(Modifier.padding(end = 12.dp).sizeIn(minWidth = 30.dp, minHeight = 30.dp)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f), CircleShape),
                contentAlignment = Alignment.Center) {
                Text(step.toString(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.sett_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
