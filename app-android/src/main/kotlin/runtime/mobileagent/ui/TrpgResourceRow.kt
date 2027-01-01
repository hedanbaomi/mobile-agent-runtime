// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import runtime.mobileagent.R
import runtime.mobileagent.domain.trpg.TrpgResource
import runtime.mobileagent.domain.trpg.TrpgState

// Let the whole action group wrap before squeezing a name or an eight-digit value.
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrpgStatControls(
    resource: TrpgResource,
    writable: Boolean,
    onEdit: () -> Unit,
    onAdjust: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    val name = resource.name
    val value = "${resource.current}${resource.maximum?.let { "/$it" }.orEmpty()}"
    val editLabel = stringResource(R.string.trpg_stat_edit, name, value)
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            name, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.CenterVertically).testTag("trpg.sheet.res.name.$name"),
        )
        TextButton(
            onClick = onEdit, enabled = writable, contentPadding = PaddingValues(horizontal = 6.dp),
            modifier = Modifier.align(Alignment.CenterVertically).heightIn(min = 48.dp)
                .testTag("trpg.sheet.res.value.$name")
                .semantics { contentDescription = editLabel },
        ) {
            Text(value, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.align(Alignment.CenterVertically)) {
            StatAction("−1", "dec", R.string.trpg_stat_decrease, name, writable) { onAdjust(-1) }
            StatAction("+1", "inc", R.string.trpg_stat_increase, name, writable) { onAdjust(1) }
            StatAction("✕", "remove", R.string.trpg_stat_remove, name, writable, onRemove)
        }
    }
}

@Composable
private fun StatAction(
    text: String,
    tag: String,
    @StringRes label: Int,
    name: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val description = stringResource(label, name)
    IconButton(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.size(48.dp).testTag("trpg.sheet.res.$tag.$name")
            .semantics { contentDescription = description },
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

// A dialog can finish resizing after the text field has already requested focus.
// Recheck only on focus or IME changes so typing and manual scrolling stay undisturbed.
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.revealFocusedInput(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    if (focused) {
        val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
        LaunchedEffect(keyboard) {
            if (keyboard > 0) {
                withFrameNanos { }
                requester.bringIntoView()
            }
        }
    }
    return bringIntoViewRequester(requester).onFocusChanged { focused = it.hasFocus }
}

internal enum class TrpgInputIssue(@StringRes val message: Int) {
    NAME(R.string.trpg_new_missing),
    DUPLICATE(R.string.trpg_new_duplicate),
    CURRENT(R.string.trpg_new_invalid_current),
    MAXIMUM(R.string.trpg_new_invalid_max),
    FULL(R.string.trpg_new_full),
    OTHER(R.string.trpg_new_failure),
}

internal data class TrpgResourceInput(
    val name: String = "",
    val current: String = "10",
    val maximum: String = "10",
) {
    val pending: Boolean get() = name.isNotEmpty() || current != "10" || maximum != "10"

    // Called only after addTrpgResource rejected the entire proposed sheet.
    // The domain validator remains authoritative, including the combined byte limit.
    fun explainRejection(state: TrpgState): TrpgInputIssue = when {
        state.resources.size >= 32 -> TrpgInputIssue.FULL
        name.isBlank() -> TrpgInputIssue.NAME
        state.resources.any { it.name == name.trim() } -> TrpgInputIssue.DUPLICATE
        current.trim().toIntOrNull()?.let { it in -1_000_000..1_000_000 } != true -> TrpgInputIssue.CURRENT
        maximum.isNotBlank() && maximum.trim().toIntOrNull()?.let { it in 0..1_000_000 } != true -> TrpgInputIssue.MAXIMUM
        else -> TrpgInputIssue.OTHER
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrpgResourceRow(
    input: TrpgResourceInput,
    issue: TrpgInputIssue?,
    writable: Boolean,
    hasRoom: Boolean,
    onChange: (TrpgResourceInput) -> Unit,
    onAdd: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    fun finish() {
        keyboard?.hide()
        focus.clearFocus(force = true)
    }
    val done = KeyboardActions(onDone = { finish() })
    val options = KeyboardOptions(imeAction = ImeAction.Done)
    val canEdit = writable && (hasRoom || input.pending)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = input.name,
            onValueChange = { onChange(input.copy(name = it.take(64))) },
            keyboardOptions = options,
            keyboardActions = done,
            isError = issue == TrpgInputIssue.NAME || issue == TrpgInputIssue.DUPLICATE,
            enabled = canEdit,
            singleLine = true,
            label = { Text(stringResource(R.string.trpg_new_name)) },
            modifier = Modifier.fillMaxWidth().revealFocusedInput().testTag("trpg.sheet.res.new_name"),
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Leave room for the optional maximum label and both ends of the valid range.
            val gap = 8.dp
            val minimum = 132.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val fields: @Composable (Modifier) -> Unit = { area ->
                // Some number pads have no minus key. Negative current values are valid.
                OutlinedTextField(
                    value = input.current,
                    onValueChange = { onChange(input.copy(current = it)) },
                    isError = issue == TrpgInputIssue.CURRENT,
                    keyboardOptions = options,
                    keyboardActions = done,
                    enabled = canEdit,
                    singleLine = true,
                    label = { Text(stringResource(R.string.trpg_new_current)) },
                    modifier = area.revealFocusedInput().testTag("trpg.sheet.res.new_cur"),
                )
                OutlinedTextField(
                    value = input.maximum,
                    onValueChange = { onChange(input.copy(maximum = it)) },
                    isError = issue == TrpgInputIssue.MAXIMUM,
                    keyboardOptions = options.copy(keyboardType = KeyboardType.Number),
                    keyboardActions = done,
                    enabled = canEdit,
                    singleLine = true,
                    label = { Text(stringResource(R.string.trpg_new_max)) },
                    modifier = area.revealFocusedInput().testTag("trpg.sheet.res.new_max"),
                )
            }
            if (maxWidth >= minimum * 2 + gap) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) { fields(Modifier.weight(1f)) }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(gap)) { fields(Modifier.fillMaxWidth()) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { finish(); onAdd() },
                enabled = writable && hasRoom,
                modifier = Modifier.testTag("trpg.sheet.res.add"),
            ) { Text(stringResource(R.string.trpg_new_plus)) }
            if (input.pending) TextButton(
                onClick = { finish(); onChange(TrpgResourceInput()) },
                enabled = writable,
                modifier = Modifier.testTag("trpg.sheet.res.clear"),
            ) { Text(stringResource(R.string.trpg_new_clear)) }
        }
    }
}
