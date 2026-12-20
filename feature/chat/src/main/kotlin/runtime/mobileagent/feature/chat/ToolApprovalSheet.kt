// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ToolApprovalSheet(pending: ChatToolApprovalUi, onChoice: (ToolApprovalChoice) -> Unit) {
    // Keep the actual conversation visible behind the blocking sheet.
    // The full-size scrim intercepts touches on the underlying content.
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.30f))
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        // Keep the touch blocker separate so it cannot merge all the sheet text into
        // one unlabeled clickable accessibility node.
        Spacer(Modifier.matchParentSize().clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null,
        ) {}.clearAndSetSemantics {})
        val compactApproval = maxHeight < 360.dp
        key(pending) {
            ApprovalCard(
                approval = pending,
                onChoice = onChoice,
                detailMaxHeight = when {
                    pending.phone != null && compactApproval -> (maxHeight - 96.dp).coerceIn(48.dp, 330.dp)
                    pending.phone != null -> (maxHeight - 184.dp).coerceIn(48.dp, 330.dp)
                    compactApproval -> 48.dp
                    else -> 168.dp
                },
                compact = compactApproval,
            )
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ApprovalCard(
    approval: ChatToolApprovalUi,
    onChoice: (ToolApprovalChoice) -> Unit,
    detailMaxHeight: androidx.compose.ui.unit.Dp,
    compact: Boolean,
) {
    val confirmation = stringResource(R.string.ui_confirmation_required_b2fc4b04)
    val phone = approval.phone
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().semantics { paneTitle = confirmation },
    ) {
        Column(Modifier.padding(if (compact) 12.dp else 20.dp)) {
            if (!compact) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(width = 38.dp, height = 4.dp)
                    .background(MaterialTheme.colorScheme.outline, CircleShape))
                Spacer(Modifier.height(12.dp))
            }
            Text(
                confirmation,
                style = if (compact || phone != null) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (phone != null) {
                if (!compact) PhoneApprovalTitle(phone, compact = false)
            } else Text(
                approval.name,
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = detailMaxHeight)
                    .verticalScroll(rememberScrollState())
                    .testTag("chat.approval.details"),
            ) {
                approval.command?.let {
                    Text(stringResource(R.string.ui_command_9cfdf51b), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                    Text(it)
                }
                approval.cwd?.let {
                    Text(stringResource(R.string.ui_working_directory_a7efee9a), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    Text(it)
                }
                approval.authority?.let {
                    Text(stringResource(R.string.ui_authority_b04ffce4), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    Text(it)
                }
                approval.dangerousMode?.let {
                    Text(stringResource(R.string.ui_dangerous_mode_de499d98), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    Text(it)
                }
                if (approval.highRisk) {
                    Text(stringResource(R.string.ui_high_risk_reconfirmation_required_0a28d24e), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                }
                if (phone != null) {
                    // A wrapped title must not squeeze out the scrollable preview or buttons.
                    if (compact) PhoneApprovalTitle(phone, compact = true)
                    PhoneApprovalSummary(phone)
                } else Text(approval.summary, Modifier.padding(top = 4.dp))
                if (approval.externalEffect) {
                    Text(
                        stringResource(R.string.ui_this_request_may_leave_the_device_de053073),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Text(
                    stringResource(R.string.ui_allows_this_invocation_only_it_does_a84a39e1),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (phone != null) PhoneApprovalParameters(phone, approval.name)
            }
            if (compact || phone != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = if (compact) 4.dp else 10.dp).testTag("chat.approval.actions"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = { onChoice(ToolApprovalChoice.REJECT) },
                        modifier = Modifier.weight(1f).testTag("chat.approval.reject"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(stringResource(R.string.ui_reject_52e8be4e),
                            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                            maxLines = if (compact) 1 else 2)
                    }
                    Button(
                        onClick = { onChoice(ToolApprovalChoice.APPROVE) },
                        modifier = Modifier.weight(1f).testTag("chat.approval.approve"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(stringResource(R.string.ui_allow_once_5c4277ed),
                            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                            maxLines = if (compact) 1 else 2)
                    }
                }
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("chat.approval.actions"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onChoice(ToolApprovalChoice.REJECT) },
                        modifier = Modifier.testTag("chat.approval.reject"),
                    ) { Text(stringResource(R.string.ui_reject_52e8be4e)) }
                    Button(
                        onClick = { onChoice(ToolApprovalChoice.APPROVE) },
                        modifier = Modifier.testTag("chat.approval.approve"),
                    ) { Text(stringResource(R.string.ui_allow_once_5c4277ed)) }
                }
            }
        }
    }
}
