// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

// Keep each selectable passage small enough to read and render, even in an unbroken reply.
internal fun replyPassages(body: String): List<String> = buildList {
    for (paragraph in body.replace("\r\n", "\n").replace('\r', '\n').split("\n\n")) {
        var start = 0
        while (start < paragraph.length) {
            var end = minOf(start + 800, paragraph.length)
            if (end < paragraph.length) {
                val boundary = (end - 1 downTo start + 400).firstOrNull { paragraph[it] in "\n 。！？" }
                if (boundary != null) end = boundary + 1
                if (paragraph[end - 1].isHighSurrogate()) end--
            }
            val part = paragraph.substring(start, end).trim('\n')
            if (part.isNotBlank()) add(part)
            start = end
        }
    }
}

internal fun prependQuote(passages: List<String>, draft: String): String =
    passages.joinToString("\n>\n") { passage ->
        passage.lineSequence().joinToString("\n") { "> $it" }
    } + "\n\n" + draft

@Composable
internal fun rememberQuoteAction(
    state: ChatUiState, actions: ChatActions, input: () -> String,
): ((List<String>) -> Unit)? {
    if (state.streaming || state.loading || state.selectedSessionArchived || state.pendingTool != null) return null
    val read by rememberUpdatedState(input)
    val edit by rememberUpdatedState(actions.onInput)
    return remember(state.selectedSessionId, state.selectedAgentId) {
        { parts -> edit(prependQuote(parts, read())) }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ReplyActions(
    toolCount: Int,
    id: String,
    zh: Boolean,
    text: String,
    onQuote: ((List<String>) -> Unit)?,
    onTools: () -> Unit,
) {
    var choosing by remember(id, text, onQuote) { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (text.isNotBlank()) {
            CopyReplyButton(id, zh, text)
            if (onQuote != null) {
                IconButton(onClick = { choosing = true }, modifier = Modifier.testTag("conversation.quote.$id")) {
                    Icon(painterResource(R.drawable.chat_quote), stringResource(R.string.chat_quote_action),
                        modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (toolCount > 0) ToolDetailsButton(id, toolCount, zh, onTools)
    }
    if (choosing && onQuote != null) {
        QuotePicker(text, dismiss = { choosing = false }) {
            choosing = false
            onQuote(it)
        }
    }
}

@Composable
private fun QuotePicker(text: String, dismiss: () -> Unit, insert: (List<String>) -> Unit) {
    val passages = remember(text) { replyPassages(text) }
    val selected = remember(text) { mutableStateMapOf<Int, Unit>().apply { if (passages.size == 1) put(0, Unit) } }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.chat_quote_action)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("quote.list")) {
                item { Text(stringResource(R.string.chat_quote_help), style = MaterialTheme.typography.bodySmall) }
                itemsIndexed(passages) { index, passage ->
                    val picked = index in selected
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quote.part.$index")
                            .toggleable(picked, role = Role.Checkbox) {
                                if (it) selected[index] = Unit else selected.remove(index)
                            }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Checkbox(checked = picked, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                        Text(passage, style = MaterialTheme.typography.bodyMedium)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { insert(selected.keys.sorted().map(passages::get)) },
                enabled = selected.isNotEmpty(),
                modifier = Modifier.testTag("quote.insert"),
            ) { Text(stringResource(R.string.chat_quote_insert, selected.size)) }
        },
        dismissButton = {
            TextButton(onClick = dismiss, modifier = Modifier.testTag("quote.cancel")) {
                Text(stringResource(R.string.chat_quote_cancel))
            }
        },
    )
}
