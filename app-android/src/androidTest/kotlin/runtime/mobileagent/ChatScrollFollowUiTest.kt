// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.semantics.SemanticsProperties
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.chat.ChatActions
import runtime.mobileagent.feature.chat.ChatMessageUi
import runtime.mobileagent.feature.chat.ChatUiState
import runtime.mobileagent.feature.chat.ConversationScreen

/**
 * Compose regression coverage for "read history without being pulled to the bottom".
 */
class ChatScrollFollowUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    private var messages by mutableStateOf<List<ChatMessageUi>>(emptyList())

    private fun longAssistant(id: String, lines: Int) = ChatMessageUi(
        id = id,
        role = "assistant",
        text = (1..lines).joinToString("\n") { "第 $it 行：守密人描述了旅馆走廊与门后的声响。" },
    )

    private fun content(modifier: @androidx.compose.runtime.Composable () -> Modifier = { Modifier }) {
        compose.setContent {
            MaterialTheme {
                ConversationScreen(
                    state = ChatUiState(
                        selectedSessionId = "session-1",
                        messages = messages,
                        language = "zh-CN",
                    ),
                    actions = ChatActions(),
                    modifier = modifier(),
                    showGlobalMenu = false,
                )
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("conversation.list").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun aLateLoadedPageStartsAtTheNewestTurnAndCanJumpBackAcrossManyRows() {
        var loading by mutableStateOf(true)
        val rows = List(300) { ChatMessageUi("m$it", if (it % 2 == 0) "user" else "assistant", "Turn $it") }
        compose.setContent {
            MaterialTheme {
                ConversationScreen(ChatUiState(loading = loading, selectedSessionId = "late", hasMoreMessages = true,
                    messages = if (loading) emptyList() else rows), headerInShell = true)
            }
        }
        compose.runOnIdle { loading = false }
        val jump = compose.onNodeWithTag("conversation.scroll.latest")
        compose.onNodeWithTag("conversation.message.m299").assertIsDisplayed()
        jump.assertDoesNotExist()
        compose.onNodeWithTag("conversation.list").performScrollToIndex(4)
        jump.assertIsDisplayed().performClick()
        compose.onNodeWithTag("conversation.message.m299").assertIsDisplayed()
        jump.assertDoesNotExist()
    }

    @Test fun tallLastMessageScrolledUpStaysPutWhenNewContentArrives() {
        messages = listOf(
            ChatMessageUi(id = "u1", role = "user", text = "我推门进入。"),
            longAssistant("a1", 90),
        )
        content()
        // Start at the bottom, then drag the (taller-than-viewport) last message upward:
        // the last visible index is still lastIndex, but its bottom edge is no longer visible.
        compose.onNodeWithTag("conversation.list").performTouchInput { swipeDown() }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("conversation.scroll.latest").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("conversation.scroll.latest").assertIsDisplayed()
        compose.waitForIdle()
        val before = compose.onNodeWithTag("conversation.list").fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()

        // New message + streaming-sized growth must not yank the reader to the bottom.
        compose.runOnIdle {
            messages = messages + ChatMessageUi(id = "u2", role = "user", text = "我继续往里走。")
        }
        compose.waitForIdle()
        compose.onNodeWithTag("conversation.scroll.latest").assertIsDisplayed()
        val after = compose.onNodeWithTag("conversation.list").fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertEquals("New content moved the reading position", before, after, 0.1f)
    }

    @Test fun keyboardAndDraftResizePinOnlyAReaderWhoWasAlreadyFollowing() {
        var viewport by mutableStateOf(500.dp)
        messages = listOf(longAssistant("answer", 90))
        content { Modifier.height(viewport) }
        val jump = compose.onNodeWithTag("conversation.scroll.latest")
        val list = compose.onNodeWithTag("conversation.list")
        jump.assertDoesNotExist()
        compose.runOnIdle { viewport = 290.dp }
        compose.waitForIdle()
        jump.assertDoesNotExist()
        list.performTouchInput { swipeDown() }
        compose.waitForIdle()
        jump.assertIsDisplayed()
        fun position() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val reading = position()
        compose.runOnIdle { viewport = 235.dp }
        compose.waitForIdle()
        jump.assertIsDisplayed()
        assertEquals("A viewport change moved the reader", reading, position(), 0.1f)
    }

    @Test fun revealingTheBottomByResizingDoesNotResumeAutomaticFollowing() {
        var viewport by mutableStateOf(265.dp)
        messages = listOf(longAssistant("answer", 90))
        content { Modifier.height(viewport) }
        val jump = compose.onNodeWithTag("conversation.scroll.latest")
        val list = compose.onNodeWithTag("conversation.list")
        val delta = with(compose.density) { 68.dp.toPx() }
        list.performTouchInput {
            down(center)
            moveBy(Offset(0f, delta), delayMillis = 140)
            advanceEventTime(200)
            up()
        }
        compose.waitForIdle()
        jump.assertIsDisplayed()
        compose.runOnIdle { viewport = 480.dp }
        compose.waitForIdle()
        jump.assertDoesNotExist()
        compose.runOnIdle { viewport = 265.dp }
        compose.waitForIdle()
        jump.assertIsDisplayed()
        compose.runOnIdle { messages = messages + ChatMessageUi("new", "user", "下一条消息") }
        compose.waitForIdle()
        jump.assertIsDisplayed()
        jump.performClick()
        compose.waitForIdle()
        jump.assertDoesNotExist()
    }

    @Test fun followingKeepsTallLastMessageBottomPinnedWhileTextGrows() {
        messages = listOf(
            ChatMessageUi(id = "u1", role = "user", text = "我推门进入。"),
            longAssistant("a1", 90),
        )
        content()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("conversation.scroll.latest").fetchSemanticsNodes().isEmpty()
        }
        repeat(5) { index ->
            compose.runOnIdle {
                messages = messages.dropLast(1) + messages.last().copy(
                    text = messages.last().text + "\n第 ${index + 91} 行：门后传来新的脚步声。",
                )
            }
            compose.waitForIdle()
            // A growing message must keep the viewport at its bottom instead of exposing the
            // "jump to latest" affordance.
            compose.onNodeWithTag("conversation.scroll.latest").assertDoesNotExist()
        }
    }
}
