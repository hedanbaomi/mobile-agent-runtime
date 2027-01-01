// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun chatKeyboardVisible(): Boolean {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    return remember(density, keyboard) { derivedStateOf { keyboard.getBottom(density) > 0 } }.value
}

/** A phone in landscape can have less than three touch targets left above the keyboard. */
@Composable
fun shortKeyboardViewport(): Boolean {
    val height = LocalConfiguration.current.screenHeightDp
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    return remember(height, density, keyboard) {
        derivedStateOf {
            val inset = keyboard.getBottom(density)
            inset > 0 && height - inset / density.density < 192
        }
    }.value
}

/** The draft is observed here only. IME composition and cursor state stay local to the selected chat. */
@Composable
internal fun Composer(state: ChatUiState, actions: ChatActions, input: () -> String) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
    ) {
        ComposerContents(state, actions, input, availableHeight = maxHeight)
    }
}

@Composable
private fun ComposerContents(
    state: ChatUiState,
    actions: ChatActions,
    input: () -> String,
    availableHeight: Dp,
) {
    val text = input()
    var field by remember(state.selectedSessionId, state.selectedAgentId) {
        mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    }
    val value = if (field.text == text) field else TextFieldValue(text, TextRange(text.length))
    SideEffect { if (field.text != text) field = value }
    val colors = MaterialTheme.colorScheme
    val short = availableHeight < 192.dp
    val hasImages = state.pendingImages.isNotEmpty()
    // Limit the visible height instead of maxLines. A one-line editor consumes hardware Enter.
    // Keep full lines visible and leave space to read the previous turn on a short display.
    val line = MaterialTheme.typography.bodyLarge.lineHeight
    val lineHeight = with(LocalDensity.current) { if (line.isSp) line.toDp() else 24.dp }
    val textArea = (availableHeight - if (hasImages) 72.dp else 0.dp) * 0.45f - 24.dp
    val visibleLines = if (short) 1 else (textArea / lineHeight).toInt().coerceIn(1, 5)
    val textHeight = lineHeight * visibleLines + 24.dp
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val editable = state.pendingTool == null && !state.selectedSessionArchived && !state.loading
    val ready = editable && !state.streaming && (text.isNotBlank() || state.pendingImages.isNotEmpty())
    val label = stringResource(R.string.chat_message)
    var review by remember(state.selectedSessionId, state.selectedAgentId, hasImages) { mutableStateOf(false) }
    val viewImages: (@Composable () -> Unit)? = if (hasImages && actions.onPreviewPendingImage != null) {
        { ImageReviewButton(state.pendingImages.size) {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
            review = true
        } }
    } else null
    if (review && hasImages) {
        ImageReviewDialog(state.pendingImages, actions, editable && !state.streaming) { review = false }
    }
    fun submit() {
        if (!ready) return
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        actions.onSend()
    }
    Column(
        Modifier.fillMaxWidth().padding(top = if (short) 0.dp else 6.dp, bottom = if (short) 4.dp else 10.dp),
    ) {
        if (hasImages && !short) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                viewImages?.invoke()
                PendingImageStrip(state.pendingImages, editable && !state.streaming, actions.onRemovePendingImage)
            }
        }
        val shape = RoundedCornerShape(26.dp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            if (hasImages && short) {
                Box(Modifier.width(72.dp).padding(end = 8.dp)) {
                    PendingImageStrip(state.pendingImages, editable && !state.streaming, actions.onRemovePendingImage, inline = true, trailing = viewImages)
                    if (state.pendingImages.size > 1) {
                        val count = state.pendingImages.size
                        val label = stringResource(R.string.chat_pending_count, count)
                        Surface(modifier = Modifier.align(Alignment.BottomStart), shape = CircleShape,
                            color = colors.inverseSurface, contentColor = colors.inverseOnSurface) {
                            Text(count.toString(), style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    .semantics { contentDescription = label }.testTag("conversation.composer.pendingCount"))
                        }
                    }
                }
            }
            Row(
                Modifier.weight(1f).background(colors.surfaceVariant, shape)
                    .border(1.dp, colors.onSurface.copy(alpha = 0.06f), shape)
                    .padding(start = 18.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = {
                        field = it
                        if (it.text != text) actions.onInput(it.text)
                    },
                    enabled = editable,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    maxLines = 5,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp, max = textHeight.coerceAtLeast(48.dp))
                        .onPreviewKeyEvent { event ->
                            if (event.key == Key.Enter && event.isCtrlPressed && ready && value.composition == null) {
                                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) submit()
                                true
                            } else false
                        }
                        .semantics { contentDescription = label }
                        .testTag("conversation.composer.input"),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                            if (text.isEmpty()) Text(stringResource(R.string.chat_message_hint),
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            inner()
                        }
                    },
                )
                actions.onPickImages?.let { pick ->
                    IconButton(
                        onClick = pick,
                        enabled = editable && !state.streaming && state.pendingImages.size < CHAT_MAX_PENDING_IMAGES,
                        modifier = Modifier.size(48.dp).testTag("conversation.composer.attachImage"),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.chat_add_images))
                    }
                }
                val stopping = state.streaming
                val aqua = colors.background == Color(0xFFF2F9FD)
                val ink = if (aqua) Color(0xFF003B52) else colors.surface
                val fill = when {
                    !ready && !stopping -> colors.onSurface.copy(alpha = 0.22f)
                    aqua -> Color(0xFF66CCFF)
                    else -> colors.onSurface
                }
                val stopLabel = stringResource(R.string.chat_stop)
                IconButton(
                    onClick = {
                        if (stopping) {
                            focusManager.clearFocus(force = true)
                            keyboard?.hide()
                            actions.onCancel()
                        } else submit()
                    },
                    enabled = stopping || ready,
                    modifier = Modifier.size(48.dp)
                        .testTag(if (stopping) "conversation.composer.cancel" else "conversation.composer.send"),
                ) {
                    Box(Modifier.size(36.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
                        if (stopping) {
                            Box(Modifier.size(14.dp).background(ink, RoundedCornerShape(3.dp))
                                .semantics { contentDescription = stopLabel })
                        } else Icon(painterResource(R.drawable.chat_arrow_up),
                            contentDescription = stringResource(R.string.chat_send), tint = ink)
                    }
                }
            }
        }
    }
}
