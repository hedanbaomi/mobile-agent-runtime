// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun ImageReviewButton(count: Int, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 64.dp).testTag("conversation.images.review"),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        Text(stringResource(R.string.chat_review_images, count), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun ImageReviewDialog(
    images: List<ChatPendingImageUi>,
    actions: ChatActions,
    editable: Boolean,
    onClose: () -> Unit,
) {
    val preview = actions.onPreviewPendingImage ?: return
    var selected by remember { mutableStateOf(images.first().id) }
    val index = images.indexOfFirst { it.id == selected }
    if (index < 0) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val image = images[index]
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.chat_image_position, index + 1, images.size),
                        Modifier.weight(1f).testTag("conversation.images.position"),
                        style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onClose, modifier = Modifier.testTag("conversation.images.done")) {
                        Text(stringResource(R.string.chat_image_done))
                    }
                }
                key(image.id) {
                    val detail by produceState<Bitmap?>(null) { value = preview(image.id) }
                    val bitmap = detail ?: image.thumbnail
                    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()
                        .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                        if (bitmap != null) ZoomablePreview(bitmap, index + 1)
                        else Text(stringResource(R.string.chat_no_preview))
                    }
                }
                Text(
                    stringResource(R.string.chat_image_info, image.mediaType.substringAfter('/').uppercase(),
                        (image.byteLength + 1023) / 1024),
                    Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (images.size > 1) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        ImageStep(R.string.chat_image_previous, "previous", index > 0) { selected = images[index - 1].id }
                        ImageStep(R.string.chat_image_next, "next", index < images.lastIndex) { selected = images[index + 1].id }
                    }
                    val move = actions.onMovePendingImage
                    if (editable && move != null) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ImageStep(R.string.chat_image_earlier, "earlier", index > 0, true) { move(image.id, -1) }
                            ImageStep(R.string.chat_image_later, "later", index < images.lastIndex, true) { move(image.id, 1) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ImageStep(label: Int, tag: String, enabled: Boolean, filled: Boolean = false, onClick: () -> Unit) {
    val modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("conversation.images.$tag")
    if (filled) FilledTonalButton(onClick, modifier, enabled) { Text(stringResource(label)) }
    else TextButton(onClick, modifier, enabled) { Text(stringResource(label)) }
}

@Composable
private fun ZoomablePreview(bitmap: Bitmap, position: Int) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val zoomLabel = stringResource(R.string.chat_image_zoom)
    fun toggleZoom() {
        scale = if (scale > 1f) 1f else 2.5f
        offset = Offset.Zero
    }
    Image(
        bitmap = remember(bitmap) { bitmap.asImageBitmap() },
        contentDescription = stringResource(R.string.chat_pending_image, position),
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().testTag("conversation.images.preview")
            .semantics { customActions = listOf(CustomAccessibilityAction(zoomLabel) { toggleZoom(); true }) }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { toggleZoom() }) }
            .pointerInput(bitmap) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val next = (scale * zoom).coerceIn(1f, 5f)
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val delta = centroid - center
                    val target = (offset - delta) * (next / scale) + delta + pan
                    val fit = minOf(size.width.toFloat() / bitmap.width, size.height.toFloat() / bitmap.height)
                    val x = ((bitmap.width * fit * next - size.width) / 2f).coerceAtLeast(0f)
                    val y = ((bitmap.height * fit * next - size.height) / 2f).coerceAtLeast(0f)
                    offset = Offset(target.x.coerceIn(-x, x), target.y.coerceIn(-y, y))
                    scale = next
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    )
}
