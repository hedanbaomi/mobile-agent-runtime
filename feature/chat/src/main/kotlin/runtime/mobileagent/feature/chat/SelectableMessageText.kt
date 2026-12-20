// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

@Composable
internal fun SelectableMessageText(
    role: String,
    text: String,
    userInk: Color,
    markers: Map<String, ReplyCitationMarker>,
    onCitation: (String) -> Unit,
) {
    // Choose selection ink for the actual outgoing surface, including the optional blue theme.
    val colors = if (role.equals("user", true)) {
        val background = when {
            userInk.luminance() > 0.5f -> Color(0xFF497493)
            userInk == Color(0xFF003B52) -> Color(0xFFB9EBFF)
            else -> Color(0xFF708BB0)
        }
        TextSelectionColors(handleColor = MaterialTheme.colorScheme.primary, backgroundColor = background)
    } else LocalTextSelectionColors.current

    CompositionLocalProvider(LocalTextSelectionColors provides colors) {
        SelectionContainer {
            val modifier = if (role.equals("user", true)) Modifier else Modifier.padding(top = 4.dp)
            if (role.equals("assistant", true)) MarkdownText(text, modifier, markers, onCitation)
            else Text(text, modifier, color = if (role.equals("user", true)) userInk else Color.Unspecified,
                style = MaterialTheme.typography.bodyLarge)
        }
    }
}
