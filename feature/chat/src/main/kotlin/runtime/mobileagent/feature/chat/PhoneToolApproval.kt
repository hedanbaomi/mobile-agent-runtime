// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class PhoneApprovalAction(val label: Int) {
    OBSERVE(R.string.chat_observe_screen), WAIT(R.string.chat_wait_screen),
    CLICK(R.string.chat_phone_click), LONG_CLICK(R.string.chat_phone_long_click),
    SET_TEXT(R.string.chat_phone_set_text), SCROLL_FORWARD(R.string.chat_phone_forward),
    SCROLL_BACKWARD(R.string.chat_phone_backward), BACK(R.string.chat_phone_back),
    HOME(R.string.chat_phone_home), RECENTS(R.string.chat_phone_recents),
}

data class PhoneApprovalTarget(val packageName: String, val caption: String?)

/** Local display only. Arguments are the already redacted text, never an execution request. */
data class PhoneToolApproval(
    val action: PhoneApprovalAction,
    val nodeIndex: Int?,
    val readsAfter: Boolean,
    val arguments: String,
    val description: String,
    val target: PhoneApprovalTarget? = null,
)

@Composable
internal fun PhoneApprovalTitle(phone: PhoneToolApproval, compact: Boolean) {
    val title = if (phone.nodeIndex == null) stringResource(phone.action.label)
        else stringResource(phone.action.label, phone.nodeIndex)
    Text(title, style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = if (compact) 2.dp else 6.dp).testTag("chat.approval.phone.title"))
}

@Composable
internal fun PhoneApprovalSummary(phone: PhoneToolApproval) {
    phone.target?.let { target ->
        Text(stringResource(R.string.chat_phone_previous, target.packageName),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp).testTag("chat.approval.phone.package"))
        target.caption?.let { caption ->
            Text(stringResource(R.string.chat_phone_caption, caption), fontWeight = FontWeight.Medium,
                style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp)
                    .testTag("chat.approval.phone.caption"))
        }
    }
    if (phone.nodeIndex != null && phone.target?.caption == null) {
        Text(stringResource(R.string.chat_phone_verify), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp)
                .testTag("chat.approval.phone.verify"))
    }
    val readsOnly = phone.action == PhoneApprovalAction.OBSERVE || phone.action == PhoneApprovalAction.WAIT
    val explanation = when {
        readsOnly -> R.string.chat_phone_read_notice
        phone.readsAfter -> R.string.chat_phone_read_after
        else -> R.string.chat_phone_change_notice
    }
    Text(stringResource(explanation), style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 6.dp).testTag("chat.approval.phone.effect"))
}

@Composable
internal fun PhoneApprovalParameters(phone: PhoneToolApproval, toolName: String) {
    Text(stringResource(R.string.chat_phone_parameters, toolName), style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
    // The complete preview stays visible in the scrollable sheet. Model text is never Markdown.
    Text(phone.arguments, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(12.dp).testTag("chat.approval.phone.arguments"))
    if (phone.description.isNotBlank()) {
        var expanded by remember(phone) { mutableStateOf(false) }
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("chat.approval.phone.help")) {
            Text(stringResource(if (expanded) R.string.chat_phone_less else R.string.chat_phone_more))
        }
        if (expanded) Text(phone.description, style = MaterialTheme.typography.bodySmall)
    }
}
