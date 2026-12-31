// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.agents

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource

internal class AgentFormSubmission(
    val scroll: ScrollState,
    val feedback: String?,
    private val attempts: Int,
    private val hostError: String?,
    val submit: () -> Unit,
) {
    // Called inside the fields so a dialog clears its own focus and IME, not the Activity's.
    @Composable
    fun RevealFeedback() {
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(attempts, hostError) {
            if (feedback != null) {
                focus.clearFocus()
                keyboard?.hide()
                scroll.scrollTo(0)
            }
        }
    }
}

@Composable
internal fun rememberAgentFormSubmission(
    editor: AgentEditorUi,
    error: String?,
    save: () -> Unit,
): AgentFormSubmission {
    val scroll = rememberScrollState()
    var attempts by rememberSaveable(editor.id, editor.editSession) { mutableIntStateOf(0) }
    val problem = if (attempts > 0) editor.modelProblem() else null
    val message = if (editor.characterCardRead == CharacterCardRead.FAILED) {
        stringResource(R.string.agent_card_failed)
    } else error
    return AgentFormSubmission(scroll, problem?.let { stringResource(it) } ?: message, attempts, message) {
        attempts++
        if (editor.modelProblem() == null) save()
    }
}
