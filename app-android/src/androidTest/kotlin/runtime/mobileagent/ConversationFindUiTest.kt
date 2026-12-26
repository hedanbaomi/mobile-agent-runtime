// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.chat.*

class ConversationFindUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    private fun find(name: String) = compose.onNodeWithTag("conversation.find.$name")

    private fun expectHit(id: String) {
        compose.waitUntil(5_000) {
            find("hit.$id").isDisplayed() &&
                compose.onNodeWithTag("conversation.message.$id").isDisplayed()
        }
        find("hit.$id").assertIsDisplayed()
        compose.onNodeWithTag("conversation.message.$id").assertIsDisplayed()
    }

    @Test fun shellHeaderNeedsNoMessageCopiesAndSearchNeverLoadsAnotherPage() {
        var loads = 0
        val state = ChatUiState(selectedSessionId = "A", hasMoreMessages = true,
            messages = listOf(ChatMessageUi("user", "user", "One result")))
        compose.setContent {
            MaterialTheme {
                val find = remember { ConversationFindState() }
                val actions = ChatActions(onLoadEarlierMessages = { loads++ })
                Column {
                    ConversationTopBar(state.copy(messages = emptyList()), actions, {}, {}, find = find)
                    ConversationScreen(state, actions, find = find, headerInShell = true)
                }
            }
        }
        compose.onNodeWithTag("conversation.more").performClick()
        find("open").performClick()
        find("query").performTextInput("one")
        find("query").performImeAction()
        expectHit("user")
        find("previous").assertIsNotEnabled()
        find("next").assertIsNotEnabled()
        find("status").assertTextContains("1 / 1", substring = true)
        compose.runOnIdle { assertEquals(0, loads) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun hardwareKeyboardKeepsFocusAcrossJumpsAndEscapeClosesFind() {
        val state = ChatUiState(selectedSessionId = "keys",
            messages = List(3) { ChatMessageUi("m$it", "user", "needle $it") })
        compose.setContent { MaterialTheme { ConversationScreen(state) } }
        compose.onNodeWithTag("conversation.more").performClick()
        find("open").performClick()
        // Send hardware letters too. A software IME may leave injected text in composition.
        find("query").assertIsFocused().performKeyInput {
            for (key in listOf(Key.N, Key.E, Key.E, Key.D, Key.L, Key.E)) pressKey(key)
        }
        expectHit("m2")
        find("query").performKeyInput { pressKey(Key.Enter) }
        expectHit("m0")
        find("query").assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        expectHit("m2")
        find("query").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
        find("query").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun committedImeQueryCanBeNavigatedWithHardwareKeys() {
        navigateFromTextInput(submitImeAction = true)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun physicalEnterAdvancesWhenTheImeLeavesASuggestionSpan() {
        navigateFromTextInput(submitImeAction = false)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun navigateFromTextInput(submitImeAction: Boolean) {
        val state = ChatUiState(selectedSessionId = "ime",
            messages = List(3) { ChatMessageUi("m$it", "user", "needle $it") })
        compose.setContent { MaterialTheme { ConversationScreen(state) } }
        compose.onNodeWithTag("conversation.more").performClick()
        find("open").performClick()
        find("query").performTextInput("needle")
        expectHit("m2")
        if (submitImeAction) {
            find("query").performImeAction()
            expectHit("m2")
        }
        find("query").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        expectHit("m0")
        find("query").assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        expectHit("m2")
        find("query").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
        find("query").assertDoesNotExist()
    }

    @Test fun navigationPreservesDraftAndSelectedRowWhileStreamingAndClosesOnSwitch() {
        val rows = List(100) { index ->
            ChatMessageUi("m$index", if (index % 2 == 0) "user" else "assistant",
                if (index == 1 || index == 91) "AnswER $index" else "row $index")
        }
        var state by mutableStateOf(ChatUiState(selectedSessionId = "A", input = "Draft", messages = rows,
            hasMoreMessages = true))
        var edits = 0
        var sends = 0
        compose.setContent {
            MaterialTheme {
                ConversationScreen(state, ChatActions(onInput = { edits++ }, onSend = { sends++ }))
            }
        }
        compose.onNodeWithTag("conversation.more").performClick()
        find("open").performClick()
        find("previous").assertIsNotEnabled()
        find("query").performTextInput("answer")
        find("query").performImeAction()
        expectHit("m91")
        find("previous").performClick()
        expectHit("m1")
        compose.runOnIdle {
            state = state.copy(streaming = true, messages = rows +
                ChatMessageUi("live", "user", "answer"))
        }
        expectHit("m1")
        find("next").performClick()
        expectHit("m91")
        find("clear").performClick()
        find("next").assertIsNotEnabled()
        find("query").performTextInput("no such message")
        find("query").performImeAction()
        find("close").performClick()
        find("query").assertDoesNotExist()
        compose.onNodeWithTag("conversation.more").performClick()
        find("open").performClick()
        find("query").performTextInput("answer")
        compose.runOnIdle { state = ChatUiState(selectedSessionId = "B", messages = rows.take(3)) }
        find("query").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(0, sends)
            assertEquals(0, edits)
        }
    }
}
