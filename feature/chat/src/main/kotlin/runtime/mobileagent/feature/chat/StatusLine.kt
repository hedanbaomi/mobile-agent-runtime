// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Keep both history and the composer reachable even for multi-line provider failures. */
@Composable
internal fun StatusLine(status: String, kind: String, interactive: Boolean) {
    val color = when (kind.lowercase()) {
        "failed", "error" -> MaterialTheme.colorScheme.error
        "waiting" -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    var truncated by remember(status) { mutableStateOf(false) }
    var expanded by remember(status, interactive) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(status, color = color, style = MaterialTheme.typography.bodySmall, maxLines = 2,
            overflow = TextOverflow.Ellipsis, onTextLayout = { truncated = it.hasVisualOverflow },
            modifier = Modifier.weight(1f).padding(vertical = 6.dp))
        if (truncated) TextButton(onClick = { expanded = true }, enabled = interactive,
            modifier = Modifier.testTag("conversation.status.expand.$kind")) {
            Text(stringResource(R.string.chat_status_details))
        }
    }
    if (interactive && expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text(stringResource(R.string.chat_status_details)) },
        text = {
            SelectionContainer(Modifier.verticalScroll(rememberScrollState())
                .testTag("conversation.status.detail")) { Text(status) }
        },
        confirmButton = {
            TextButton(onClick = { expanded = false }, modifier = Modifier.testTag("conversation.status.close")) {
                Text(stringResource(R.string.ui_close_6cf4a777))
            }
        },
    )
}
