// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.providers

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import java.net.URI
import java.text.Normalizer
import java.util.Locale

private fun searchKey(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        .filterNot { it.isWhitespace() || it == '-' || it == '_' }

// Keep only display data in the finder. URLs can include private paths or query parameters.
internal class ProviderEntry(card: ProviderCardUi, modelIds: List<String>, val protocol: String, val ordinal: Int) {
    val id = card.id
    val name = card.name
    val host = runCatching {
        val uri = URI(card.baseUrl)
        uri.host?.let { if (uri.port == -1) it else "$it:${uri.port}" }
    }.getOrNull()
    private val keys = listOfNotNull(name, host, protocol, card.apiFormat).map(::searchKey)
    private val models = modelIds.map { it to searchKey(it) }

    fun find(key: String): ProviderHit? {
        val model = models.firstOrNull { key in it.second }
        if (key.isNotEmpty() && model == null && keys.none { key in it }) return null
        return ProviderHit(this, model?.first ?: models.firstOrNull()?.first)
    }
}

internal data class ProviderHit(val entry: ProviderEntry, val model: String?)

internal fun findProviders(entries: List<ProviderEntry>, query: String): List<ProviderHit> {
    val key = searchKey(query)
    if (key.isEmpty() && query.isNotBlank()) return emptyList()
    return entries.mapNotNull { it.find(key) }
}

@Composable
internal fun rememberProviderList(providers: List<ProviderCardUi>, selectedId: String?): LazyListState {
    val index = providers.indexOfFirst { it.id == selectedId }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = index.coerceAtLeast(0))
    // A newly saved provider need not be near the beginning. Do not disturb manual scrolling.
    LaunchedEffect(selectedId, index) {
        if (index < 0) return@LaunchedEffect
        val layout = list.layoutInfo
        val row = layout.visibleItemsInfo.firstOrNull { it.key == selectedId }
        if (row == null || row.offset < layout.viewportStartOffset ||
            row.offset + row.size > layout.viewportEndOffset) {
            list.requestScrollToItem(index)
        }
    }
    return list
}

@Composable
internal fun ProviderFinder(
    providers: List<ProviderCardUi>,
    models: Map<String, List<String>>,
    selectedId: String?,
    formatLabel: (String) -> String,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = { open = true },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("provider.find"),
    ) { Text(stringResource(R.string.provider_find_open)) }
    if (!open) return

    // Deliberately do not save the query to app preferences or the navigation state.
    var query by remember { mutableStateOf(TextFieldValue()) }
    val entries = remember(providers, models, formatLabel) {
        providers.mapIndexed { index, card ->
            ProviderEntry(card, models[card.id].orEmpty(), formatLabel(card.apiFormat), index + 1)
        }
    }
    val results = remember(entries, query.text) { findProviders(entries, query.text) }
    val titleFocus = remember { FocusRequester() }
    ProviderAlertDialog(
        onDismissRequest = { open = false },
        title = {
            Text(
                stringResource(R.string.provider_find_title),
                Modifier.focusRequester(titleFocus).focusable().semantics { heading() },
            )
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FinderQuery(query, titleFocus) { query = it }
                if (results.isEmpty()) {
                    Text(stringResource(R.string.provider_find_empty), modifier = Modifier.testTag("provider.find.empty"))
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp).testTag("provider.find.list")) {
                        items(results, key = { it.entry.id }) { hit ->
                            ProviderResult(hit, selectedId == hit.entry.id) {
                                open = false
                                onPick(hit.entry.id)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false }, modifier = Modifier.testTag("provider.find.cancel")) {
                Text(stringResource(R.string.ui_cancel_998b9c48))
            }
        },
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FinderQuery(query: TextFieldValue, titleFocus: FocusRequester, onChange: (TextFieldValue) -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    fun finish() {
        keyboard?.hide()
        // In hardware keyboard mode, clearing focus can immediately refocus the first field.
        titleFocus.requestFocus()
    }
    fun finishOnEnter(event: androidx.compose.ui.input.key.KeyEvent): Boolean {
        // Leave composing text to the IME, including Enter used to commit a candidate.
        if (query.composition != null || (event.key != Key.Enter && event.key != Key.NumPadEnter)) return false
        if (event.type == KeyEventType.KeyUp) finish()
        return true
    }
    OutlinedTextField(
        value = query,
        onValueChange = { raw ->
            // Some IMEs commit the keypad Enter as text rather than an editor action.
            val line = raw.text.filterNot { it == '\r' || it == '\n' }
            onChange(raw.copy(text = line.take(160)))
            if (line.length != raw.text.length && line == query.text) finish()
        },
        modifier = Modifier.fillMaxWidth().testTag("provider.find.query")
            .onPreInterceptKeyBeforeSoftKeyboard(::finishOnEnter)
            .onPreviewKeyEvent(::finishOnEnter),
        label = { Text(stringResource(R.string.provider_find_query)) },
        supportingText = { Text(stringResource(R.string.provider_find_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { finish() }),
        trailingIcon = if (query.text.isEmpty()) null else {
            {
                TextButton(onClick = { onChange(TextFieldValue()) }, modifier = Modifier.testTag("provider.find.clear")) {
                    Text(stringResource(R.string.provider_find_clear))
                }
            }
        },
    )
}

@Composable
private fun ProviderResult(hit: ProviderHit, current: Boolean, onClick: () -> Unit) {
    val entry = hit.entry
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick)
            .testTag("provider.find.result.${entry.id}").padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (current) Text(stringResource(R.string.provider_find_current),
            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
        Text(
            stringResource(R.string.provider_find_number, entry.ordinal) + " " + entry.name,
            style = MaterialTheme.typography.titleSmall,
        )
        entry.host?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        hit.model?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Text(entry.protocol, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider()
}
