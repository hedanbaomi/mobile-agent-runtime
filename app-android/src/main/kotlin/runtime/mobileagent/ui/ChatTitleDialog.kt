// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import runtime.mobileagent.ChatTitleEditor
import runtime.mobileagent.R

@Composable
internal fun ChatTitleDialog(editor: ChatTitleEditor) {
    val draft = editor.draft ?: return
    AlertDialog(
        onDismissRequest = editor::dismiss,
        title = { Text(stringResource(runtime.mobileagent.feature.chat.R.string.chat_rename)) },
        text = {
            val focus = remember(draft.sessionId) { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            // Typing replaces the existing title. Never serialize unfinished titles into a Bundle.
            var input by remember(draft.sessionId) {
                val selection = if (draft.text == draft.original) TextRange(0, draft.text.length)
                    else TextRange(draft.text.length)
                mutableStateOf(TextFieldValue(draft.text, selection))
            }
            LaunchedEffect(focus) {
                if (!draft.saving) {
                    focus.requestFocus()
                    keyboard?.show()
                }
            }
            OutlinedTextField(
                value = input,
                onValueChange = { change ->
                    if (change.text != input.text) editor.change(change.text)
                    if (change.text == editor.draft?.text) input = change
                },
                enabled = !draft.saving,
                singleLine = true,
                label = { Text(stringResource(R.string.chat_title_label)) },
                isError = draft.failed || !draft.safe || draft.tooLong,
                supportingText = {
                    Text(stringResource(when {
                        draft.failed -> R.string.chat_title_conflict
                        !draft.safe -> R.string.chat_title_private
                        draft.tooLong -> R.string.chat_title_too_long
                        else -> R.string.chat_title_hint
                    }))
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { editor.confirm() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("chat.rename.input"),
            )
        },
        confirmButton = {
            TextButton(onClick = editor::confirm, enabled = draft.canSave,
                modifier = Modifier.testTag("chat.rename.save")) {
                Text(stringResource(R.string.chat_title_save))
            }
        },
        dismissButton = {
            TextButton(onClick = editor::dismiss, enabled = !draft.saving,
                modifier = Modifier.testTag("chat.rename.cancel")) {
                Text(stringResource(R.string.chat_title_cancel))
            }
        },
    )
}
