// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import runtime.mobileagent.R
import runtime.mobileagent.domain.trpg.TrpgResource

/** Apply edits to the sheet draft only. The display maximum is not a clamp. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrpgResourceValueDialog(
    resource: TrpgResource,
    writable: Boolean,
    chinese: Boolean,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit,
) {
    var raw by remember(resource) { mutableStateOf(resource.current.toString()) }
    var delta by remember(resource) { mutableStateOf(false) }
    var rejected by remember(resource) { mutableStateOf(false) }
    val preview = resolveTrpgResourceValue(resource.current, raw, delta)
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val language = if (chinese) "zh-CN" else "en-US"

    fun changeMode(next: Boolean) {
        if (delta == next) return
        delta = next
        raw = if (next) "0" else resource.current.toString()
        rejected = false
    }

    TrpgRecordDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("trpg.sheet.res.value.dialog"),
        text = {
            AppLocalizedResources(language) {
                val keyboard = LocalSoftwareKeyboardController.current
                val focus = LocalFocusManager.current
                // Keep the title in the scrollable area so long names cannot push the error,
                // input or action buttons off a short landscape screen.
                Column(
                    Modifier.fillMaxWidth().verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (rejected) {
                        Text(
                            stringResource(R.string.trpg_value_invalid),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("trpg.sheet.res.value.error"),
                        )
                    }
                    Text(
                        stringResource(R.string.trpg_value_title, resource.name),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    val maximum = resource.maximum?.let { "/$it" }.orEmpty()
                    Text(
                        if (preview == null || preview == resource.current) {
                            stringResource(R.string.trpg_value_current, "${resource.current}$maximum")
                        } else {
                            stringResource(R.string.trpg_value_preview, "${resource.current}$maximum", "$preview$maximum")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("trpg.sheet.res.value.preview"),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !delta, onClick = { changeMode(false) }, enabled = writable,
                            label = { Text(stringResource(R.string.trpg_value_set)) },
                            modifier = Modifier.testTag("trpg.sheet.res.value.mode.set"),
                        )
                        FilterChip(
                            selected = delta, onClick = { changeMode(true) }, enabled = writable,
                            label = { Text(stringResource(R.string.trpg_value_adjust)) },
                            modifier = Modifier.testTag("trpg.sheet.res.value.mode.delta"),
                        )
                    }
                    OutlinedTextField(
                        value = raw,
                        onValueChange = { raw = it; rejected = false },
                        isError = rejected,
                        enabled = writable,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { keyboard?.hide(); focus.clearFocus() }),
                        label = { Text(stringResource(if (delta) R.string.trpg_value_delta else R.string.trpg_value_absolute)) },
                        modifier = Modifier.fillMaxWidth().testTag("trpg.sheet.res.value.input"),
                    )
                }
            }
        },
        confirmButton = {
            val keyboard = LocalSoftwareKeyboardController.current
            val focus = LocalFocusManager.current
            Button(
                onClick = {
                    val next = resolveTrpgResourceValue(resource.current, raw, delta)
                    if (next == null) {
                        keyboard?.hide()
                        focus.clearFocus(force = true)
                        rejected = true
                        scope.launch { scroll.scrollTo(0) }
                    } else {
                        onApply(next)
                    }
                },
                enabled = writable,
                modifier = Modifier.testTag("trpg.sheet.res.value.apply"),
            ) {
                AppLocalizedResources(language) { Text(stringResource(R.string.trpg_value_apply)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("trpg.sheet.res.value.cancel")) {
                AppLocalizedResources(language) { Text(stringResource(R.string.trpg_value_cancel)) }
            }
        },
    )
}
