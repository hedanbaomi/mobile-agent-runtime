// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import runtime.mobileagent.feature.chat.ChatUiState
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import runtime.mobileagent.QuickStartStep
import runtime.mobileagent.R

/**
 * Immutable UI state representing the onboarding quick-start card.
 */
@Immutable
internal data class QuickStartUiState(
    val step: QuickStartStep? = null,
    val collapsed: Boolean = false,
    val visible: Boolean = false,
) {
    val stepId: String? get() = step?.name
}

/** Setup replaces the empty transcript. A standing banner should never take space from a reply. */
internal fun chatLanding(
    progress: QuickStartUiState,
    chat: ChatUiState,
    onSetup: (String) -> Unit,
    onCollapse: (Boolean) -> Unit,
    onChoose: (String) -> Unit,
): (@Composable () -> Unit)? {
    if (!progress.visible || chat.selectedSessionArchived) return null
    // A previously completed installation may no longer have any agents.
    val step = if (progress.step == QuickStartStep.COMPLETE && chat.selectedAgentId == null && chat.selectedSessionId == null)
        QuickStartStep.AGENT else progress.step
    if (step == null || step == QuickStartStep.COMPLETE) return null
    // The current agent is already shown and switchable in the header. A ready chat
    // does not need a second selector, even before the first successful model response.
    if (step == QuickStartStep.MESSAGE && (chat.selectedSessionId != null ||
            chat.agents.any { it.id == chat.selectedAgentId })) return null
    return {
        var choosing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        if (choosing) {
            AlertDialog(
                onDismissRequest = { choosing = false },
                title = { Text(stringResource(R.string.chat_setup_message_action)) },
                text = {
                    androidx.compose.foundation.lazy.LazyColumn {
                        items(chat.agents.size, key = { chat.agents[it].id }) { index ->
                            val agent = chat.agents[index]
                            TextButton(
                                onClick = { choosing = false; onChoose(agent.id) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) { Text(agent.label) }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { choosing = false }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                },
            )
        }
        QuickStartCard(
            state = progress.copy(step = step),
            onStepClick = { id ->
                if (step == QuickStartStep.MESSAGE && chat.agents.isNotEmpty()) choosing = true
                else onSetup(id)
            },
            onDismiss = { onCollapse(true) },
            onResume = { onCollapse(false) },
        )
    }
}

@Composable
internal fun QuickStartCard(
    state: QuickStartUiState,
    onStepClick: (stepId: String) -> Unit,
    onDismiss: () -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.visible) return
    val current = state.step ?: return
    val (title, detail, action) = when (current) {
        QuickStartStep.MODEL -> Triple(R.string.chat_setup_model_title, R.string.chat_setup_model_detail, R.string.chat_setup_model_action)
        QuickStartStep.AGENT -> Triple(R.string.chat_setup_agent_title, R.string.chat_setup_agent_detail, R.string.chat_setup_agent_action)
        QuickStartStep.MESSAGE -> Triple(R.string.chat_setup_message_title, R.string.chat_setup_message_detail, R.string.chat_setup_message_action)
        QuickStartStep.COMPLETE -> return
    }
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.widthIn(max = 380.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp)
            .testTag("chat.setup"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(if (state.collapsed) R.string.quick_start_title else title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        if (state.collapsed) {
            TextButton(onClick = onResume) { Text(stringResource(R.string.quick_start_resume)) }
            return@Column
        }
        Text(
            stringResource(detail), color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp, bottom = 20.dp),
        )
        if (current == QuickStartStep.MESSAGE) {
            TextButton(onClick = { onStepClick(current.name) }, modifier = Modifier.testTag("chat.setup.next")) {
                Text(stringResource(action))
            }
        } else {
            Button(
                onClick = { onStepClick(current.name) },
                colors = ButtonDefaults.buttonColors(containerColor = colors.onSurface, contentColor = colors.surface),
                modifier = Modifier.heightIn(min = 48.dp).testTag("chat.setup.next"),
            ) { Text(stringResource(action)) }
        }
        TextButton(
            onClick = onDismiss,
            colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant),
        ) { Text(stringResource(R.string.quick_start_later)) }
    }
}

/**
 * Backwards-compatible content adapter preserving existing device test signatures.
 */
@Composable
internal fun QuickStartContent(
    current: QuickStartStep,
    collapsed: Boolean,
    onCollapsed: (Boolean) -> Unit,
    onChooseAgent: () -> Unit,
    onNavigate: (String) -> Unit,
) {
    QuickStartCard(
        state = QuickStartUiState(
            step = current,
            collapsed = collapsed,
            visible = current != QuickStartStep.COMPLETE,
        ),
        onStepClick = { stepId ->
            when (stepId) {
                QuickStartStep.MESSAGE.name -> onChooseAgent()
                QuickStartStep.MODEL.name -> onNavigate(AppRoutes.PROVIDERS)
                QuickStartStep.AGENT.name -> onNavigate(AppRoutes.AGENTS)
                else -> onNavigate(AppRoutes.CHAT)
            }
        },
        onDismiss = { onCollapsed(true) },
        onResume = { onCollapsed(false) },
    )
}
