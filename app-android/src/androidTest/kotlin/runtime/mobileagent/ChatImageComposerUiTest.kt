// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import runtime.mobileagent.feature.chat.CHAT_MAX_PENDING_IMAGES
import runtime.mobileagent.feature.chat.ChatActions
import runtime.mobileagent.feature.chat.ChatPendingImageUi
import runtime.mobileagent.feature.chat.ChatSessionUi
import runtime.mobileagent.feature.chat.ChatUiState
import runtime.mobileagent.feature.chat.ConversationScreen

@RunWith(AndroidJUnit4::class)
class ChatImageComposerUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    private fun state(images: Int, streaming: Boolean = false) = ChatUiState(
        sessions = listOf(ChatSessionUi("session", "会话")),
        selectedSessionId = "session",
        streaming = streaming,
        pendingImages = (1..images).map { ChatPendingImageUi("image-$it", "image/png", 100) },
    )

    @Test
    fun imageOnlyDraftCanBeSentAndEachImageRemoved() {
        var picks = 0
        var sends = 0
        val removed = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                ConversationScreen(
                    state = state(images = 2),
                    actions = ChatActions(onSend = { sends++ }, onPickImages = { picks++ }, onRemovePendingImage = { removed += it }),
                )
            }
        }
        compose.onNodeWithTag("conversation.composer.pendingImages").assertIsDisplayed()
        val input = compose.onNodeWithTag("conversation.composer.input").fetchSemanticsNode().boundsInRoot
        val attach = compose.onNodeWithTag("conversation.composer.attachImage").fetchSemanticsNode().boundsInRoot
        val send = compose.onNodeWithTag("conversation.composer.send").fetchSemanticsNode().boundsInRoot
        assertTrue("Image button must be right of input", input.right <= attach.left)
        assertTrue("Image button must be left of send", attach.right <= send.left)
        java.io.File(compose.activity.cacheDir, "chat-composer-right.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.onNodeWithContentDescription(compose.activity.getString(runtime.mobileagent.feature.chat.R.string.chat_pending_image, 1)).assertIsDisplayed()
        compose.onNodeWithTag("conversation.composer.send").assertIsEnabled().performClick()
        compose.onNodeWithTag("conversation.composer.attachImage").assertIsEnabled().performClick()
        compose.onNodeWithTag("conversation.composer.removeImage.image-2").performClick()
        assertEquals(1, sends)
        assertEquals(1, picks)
        assertEquals(listOf("image-2"), removed)
    }

    @Test
    fun reviewUsesImageIdentityWhenMovingAndNeverSends() {
        var current by mutableStateHolder(state(2))
        var sends = 0
        val bitmap = android.graphics.Bitmap.createBitmap(120, 80, android.graphics.Bitmap.Config.ARGB_8888)
        compose.setContent {
            MaterialTheme {
                ConversationScreen(state = current, actions = ChatActions(
                    onPreviewPendingImage = { bitmap },
                    onMovePendingImage = { id, delta ->
                        val order = current.pendingImages.toMutableList()
                        val source = order.indexOfFirst { it.id == id }
                        order.add(source + delta, order.removeAt(source))
                        current = current.copy(pendingImages = order)
                    },
                    onSend = { sends++ },
                ))
            }
        }
        compose.onNodeWithTag("conversation.images.review").performClick()
        compose.onNodeWithTag("conversation.images.preview").assertIsDisplayed().performTouchInput { doubleClick() }
        compose.onNodeWithTag("conversation.images.earlier").assertIsNotEnabled()
        compose.onNodeWithTag("conversation.images.later").performClick()
        compose.onNodeWithTag("conversation.images.later").assertIsNotEnabled()
        compose.onNodeWithTag("conversation.images.previous").performClick()
        compose.onNodeWithTag("conversation.images.earlier").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(listOf("image-2", "image-1"), current.pendingImages.map { it.id })
            assertEquals(0, sends)
            current = current.copy(streaming = true)
        }
        compose.onNodeWithTag("conversation.images.later").assertDoesNotExist()
        compose.onNodeWithTag("conversation.images.done").performClick()
        compose.onNodeWithTag("conversation.images.preview").assertDoesNotExist()
    }

    @Test
    fun shortKeyboardViewportKeepsAttachmentsAndControlsReachable() {
        val removed = mutableListOf<String>()
        var sendCount = 0
        compose.setContent {
            MaterialTheme {
                ConversationScreen(
                    state = state(3).copy(input = "First\nSecond\nThird\nFourth"),
                    modifier = Modifier.height(112.dp),
                    headerInShell = true,
                    actions = ChatActions(onSend = { sendCount++ }, onPickImages = {}, onRemovePendingImage = { removed += it },
                        onPreviewPendingImage = { null }),
                )
            }
        }
        val row = compose.onNodeWithTag("conversation.composer.pendingImages").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val input = compose.onNodeWithTag("conversation.composer.input").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Attachments must not take the last line from the editor", row.right <= input.left)
        compose.onNodeWithTag("conversation.composer.pendingCount").assertIsDisplayed()
        val remove = compose.onNodeWithTag("conversation.composer.removeImage.image-1").assertIsDisplayed()
        val minSize = with(compose.density) { 48.dp.toPx() } - 1
        for (target in listOf(remove, compose.onNodeWithTag("conversation.composer.send"))) {
            val box = target.fetchSemanticsNode().boundsInRoot
            assertTrue(box.width >= minSize && box.height >= minSize)
            target.performClick()
        }
        assertEquals(listOf("image-1"), removed)
        compose.onNodeWithTag("conversation.images.review").performScrollTo().performClick()
        compose.onNodeWithTag("conversation.images.done").assertIsDisplayed().performClick()
        assertEquals(1, sendCount)
    }

    @Test
    fun attachIsDisabledAtTheLimitAndWhileStreaming() {
        var current by mutableStateHolder(state(images = CHAT_MAX_PENDING_IMAGES))
        compose.setContent {
            MaterialTheme { ConversationScreen(state = current, actions = ChatActions(onPickImages = {})) }
        }
        compose.onNodeWithTag("conversation.composer.attachImage").assertIsNotEnabled()
        current = state(images = 1, streaming = true)
        compose.waitForIdle()
        compose.onNodeWithTag("conversation.composer.attachImage").assertIsNotEnabled()
        compose.onNodeWithTag("conversation.composer.removeImage.image-1").assertDoesNotExist()
    }

    @Test
    fun hostWithoutUploadSupportHidesAttachButton() {
        compose.setContent { MaterialTheme { ConversationScreen(state = state(images = 0), actions = ChatActions()) } }
        compose.onNodeWithTag("conversation.composer.attachImage").assertDoesNotExist()
        compose.onNodeWithTag("conversation.composer.send").assertIsNotEnabled()
    }
}

private fun <T> mutableStateHolder(value: T) = androidx.compose.runtime.mutableStateOf(value)
