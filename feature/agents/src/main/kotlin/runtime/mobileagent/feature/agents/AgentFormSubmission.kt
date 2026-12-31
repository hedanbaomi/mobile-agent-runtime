// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.agents

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource

internal class AgentFormSubmission(
    val scroll: ScrollState,
    val feedback: String?,
    private val attempts: Int,
    private val hostError: String?,
    val submit: () -> Unit,
) {
    @Composable
    fun Feedback() {
        val message = feedback ?: return
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        Text(
            message,
            Modifier.testTag("agents.editor.error").focusRequester(focus).focusable(),
            color = MaterialTheme.colorScheme.error,
        )
        // Older dialogs can return focus to the name field when focus is just cleared.
        // A changing validation message while typing must not interrupt the correction.
        LaunchedEffect(attempts, hostError) {
            focus.requestFocus()
            keyboard?.hide()
            scroll.scrollTo(0)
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
