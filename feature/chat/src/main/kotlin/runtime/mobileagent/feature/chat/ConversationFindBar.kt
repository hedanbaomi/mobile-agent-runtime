// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import android.view.KeyEvent.FLAG_EDITOR_ACTION
import android.view.KeyEvent.FLAG_SOFT_KEYBOARD
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Shared by the shell menu and the mounted transcript. Never save the query or search results. */
class ConversationFindState {
    internal var open by mutableStateOf(false)

    internal fun activeIn(state: ChatUiState): Boolean =
        open && !state.loading && state.pendingTool == null
}

/** In landscape reserve enough room for a match plus its original message. */
@Composable
internal fun shortTranscriptViewport(finding: Boolean): Boolean =
    (finding && LocalConfiguration.current.screenHeightDp < 480) || shortKeyboardViewport()

@Composable
internal fun ConversationFindBar(
    timeline: List<ChatTimelineItem>,
    citations: List<ChatCitationUi>,
    onClose: () -> Unit,
    onJump: suspend (Int) -> Unit,
): ConversationHit? {
    var input by remember { mutableStateOf(TextFieldValue()) }
    val query = input.text.trim()
    val rows by rememberUpdatedState(timeline)
    val sources by rememberUpdatedState(citations)
    var hits by remember(query) { mutableStateOf<List<ConversationHit>?>(null) }
    var selectedId by remember(query) { mutableStateOf<String?>(null) }
    var jump by remember { mutableIntStateOf(0) }
    LaunchedEffect(query) {
        if (query.isEmpty()) return@LaunchedEffect
        delay(120)
        // Finish each scan before reading the latest frame so streaming cannot starve results.
        var previous = emptyMap<String, Pair<ChatTimelineItem, ConversationHit?>>()
        var previousSources = emptyList<ChatCitationUi>()
        snapshotFlow { rows to sources }.collect { (items, bindings) ->
            val next = withContext(Dispatchers.Default) {
                val cache = previous.takeIf { previousSources == bindings }.orEmpty()
                items.associate { row ->
                    ensureActive()
                    val old = cache[row.message.id]
                    row.message.id to if (old != null && old.first == row) old
                        else row to row.findBody(query, bindings)
                }
            }
            previous = next
            previousSources = bindings
            val matches = next.values.mapNotNull { it.second }
            hits = matches
            selectedId = matches.getOrNull(matches.selectedIndex(selectedId))?.id
        }
    }
    val matches = hits.orEmpty()
    val index = matches.selectedIndex(selectedId)
    val active = matches.getOrNull(index)
    LaunchedEffect(active?.id, jump) {
        if (active != null) {
            val row = rows.indexOfFirst { it.message.id == active.id }
            if (row >= 0) onJump(row)
        }
    }

    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun close() {
        keyboard?.hide()
        manager.clearFocus()
        onClose()
    }
    fun move(step: Int) {
        input = input.copy(composition = null)
        keyboard?.hide()
        if (index >= 0) {
            selectedId = matches[(index + step + matches.size) % matches.size].id
            jump++
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler { close() }
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.chat_find_hint)
    val status = when {
        query.isEmpty() -> label
        hits == null -> stringResource(R.string.chat_find_busy)
        matches.isEmpty() -> stringResource(R.string.chat_find_none)
        else -> stringResource(R.string.chat_find_count, index + 1, matches.size)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = input, onValueChange = { input = it }, singleLine = true,
            // Search for the literal text, without the IME silently correcting names and IDs.
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSearch = { move(0) }),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(focus)
                .background(colors.surfaceVariant, RoundedCornerShape(16.dp))
                .semantics { contentDescription = label }.testTag("conversation.find.query")
                .onPreviewKeyEvent {
                    // A composing span can survive a committed word. Let the IME handle its own
                    // actions, but do not discard a physical shortcut delivered to the editor.
                    if (it.nativeKeyEvent.flags and (FLAG_SOFT_KEYBOARD or FLAG_EDITOR_ACTION) != 0) {
                        return@onPreviewKeyEvent false
                    }
                    when (it.key) {
                        Key.Escape -> { if (it.type == KeyEventType.KeyDown) close(); true }
                        Key.Enter, Key.NumPadEnter -> {
                            if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) {
                                move(if (it.isShiftPressed) -1 else 1)
                            }
                            true
                        }
                        else -> false
                    }
                },
            decorationBox = { inner ->
                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (input.text.isEmpty()) Text(stringResource(R.string.chat_find_title),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                        inner()
                    }
                    if (input.text.isNotEmpty()) IconButton(onClick = {
                        input = TextFieldValue()
                        focus.requestFocus()
                        keyboard?.show()
                    }, modifier = Modifier.testTag("conversation.find.clear")) {
                        Icon(Icons.Filled.Close, stringResource(R.string.chat_clear_search), Modifier.size(18.dp))
                    }
                }
            },
        )
        IconButton(onClick = { move(-1) }, enabled = matches.size > 1,
            modifier = Modifier.testTag("conversation.find.previous")) {
            Icon(painterResource(R.drawable.chat_arrow_up), stringResource(R.string.chat_find_previous))
        }
        IconButton(onClick = { move(1) }, enabled = matches.size > 1,
            modifier = Modifier.testTag("conversation.find.next")) {
            Icon(painterResource(R.drawable.chat_arrow_down), stringResource(R.string.chat_find_next))
        }
        IconButton(onClick = { close() }, modifier = Modifier.testTag("conversation.find.close")) {
            Icon(Icons.Filled.Close, stringResource(R.string.chat_find_close))
        }
    }
    Text(status, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("conversation.find.status"))
    return active
}

@Composable
internal fun FindExcerpt(hit: ConversationHit) {
    val colors = MaterialTheme.colorScheme
    val text = buildAnnotatedString {
        append(hit.excerpt.replace('\n', ' ').replace('\r', ' '))
        addStyle(SpanStyle(background = colors.primary, color = colors.onPrimary, fontWeight = FontWeight.Bold),
            hit.start, hit.start + hit.length)
    }
    Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.onSecondaryContainer,
        maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth()
            .background(colors.secondaryContainer, RoundedCornerShape(12.dp)).padding(8.dp)
            .testTag("conversation.find.hit.${hit.id}"))
}
