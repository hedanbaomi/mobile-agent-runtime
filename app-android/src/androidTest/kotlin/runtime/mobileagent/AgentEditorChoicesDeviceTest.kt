// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.agents.AgentEditorUi
import runtime.mobileagent.feature.agents.AgentModelOptionUi
import runtime.mobileagent.feature.agents.AgentsActions
import runtime.mobileagent.feature.agents.AgentsScreen
import runtime.mobileagent.feature.agents.AgentsUiState
import runtime.mobileagent.ui.AppLocalizedResources

class AgentEditorChoicesDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    private val chat = AgentModelOptionUi("c", "Local chat", "CHAT", setOf("image"))
    private val vision = AgentModelOptionUi("v", "Local vision", "VISION")
    private var draft by mutableStateOf(AgentEditorUi())
    private var language by mutableStateOf("en-US")
    private var failure by mutableStateOf<String?>(null)
    private val writes = mutableListOf<AgentEditorUi>()

    private fun show(editor: AgentEditorUi, page: Boolean = true) {
        draft = editor
        compose.setContent {
            AppLocalizedResources(language) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f)) {
                    MaterialTheme {
                        Box(Modifier.size(320.dp, 520.dp)) {
                            AgentsScreen(
                                AgentsUiState(editor = draft, editorOpen = true, language = language, error = failure),
                                AgentsActions(onEditorChange = { draft = it }, onSave = { writes += draft }),
                                renderEditorAsPage = page,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun button(tag: String) = compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
    private fun save() = compose.onNodeWithTag("agents.editor.save").assertIsDisplayed().performClick()

    @Test fun invalidSubmitReturnsToLocalizedFeedbackAndKeepsTheDraft() {
        show(AgentEditorUi(name = "  ", prompt = "Draft", modelOptions = listOf(chat, vision)))
        button("agents.editor.retrieval")
        save()
        compose.runOnIdle { assertEquals(0, writes.size) }
        compose.onNodeWithText("Enter an agent name.").assertIsDisplayed().assertIsFocused()
        compose.runOnIdle { language = "zh-CN" }
        compose.onNodeWithText("请填写智能体名称。").assertIsDisplayed()
        button("agents.editor.name").performSemanticsAction(SemanticsActions.RequestFocus)
            .performTextReplacement("Assistant")
        compose.onNodeWithTag("agents.editor.name").assertIsFocused()
        compose.onNodeWithText("请选择对话模型。").assertIsDisplayed()
        button("agents.model.chat").performClick()
        compose.onNodeWithText("Local vision").assertDoesNotExist()
        compose.onNodeWithText("Local chat").performClick()
        compose.onNodeWithTag("agents.editor.error").assertDoesNotExist()
        save()
        compose.runOnIdle {
            assertEquals("c", writes.single().chatModelId)
            assertEquals("Draft", writes.single().prompt)
            assertEquals("Assistant", writes.single().name)
        }
    }

    @Test fun dialogCanClearUnavailableOptionalBindingsWithoutClearingChat() {
        val original = AgentEditorUi(
            id = "a", name = "Test", chatModelId = "c", visionModelId = "c", rerankerModelId = "gone",
            modelOptions = listOf(chat, vision),
        )
        show(original, page = false)
        save()
        compose.runOnIdle { assertEquals(0, writes.size) }
        compose.onNodeWithTag("agents.editor.error").assertIsDisplayed()
        button("agents.model.reranker").assertTextContains("Model unavailable", substring = true).performClick()
        compose.onNodeWithTag("agents.model.reranker.clear").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(original.copy(rerankerModelId = null), draft) }
        button("agents.model.vision").performClick()
        compose.onNodeWithTag("agents.model.vision.clear").assertIsDisplayed().performClick()
        button("agents.model.chat").performClick()
        compose.onNodeWithTag("agents.model.chat.clear").assertDoesNotExist()
        compose.onNodeWithText("Local chat").performClick()
        save()
        compose.runOnIdle { assertEquals(original.copy(visionModelId = null, rerankerModelId = null), writes.single()) }
    }

    @Test fun dialogWithOnlyVisionOptionsReleasesItsOwnInputFocusOnEveryInvalidSubmit() {
        show(AgentEditorUi(name = "Assistant", modelOptions = listOf(vision)), page = false)
        repeat(2) {
            button("agents.editor.name").performClick()
            compose.onNodeWithTag("agents.editor.name").assertIsFocused()
            // Exercise the focused dialog without racing the keyboard animation.
            compose.onNodeWithTag("agents.editor.save").performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithTag("agents.editor.name").assertIsNotFocused()
            compose.onNodeWithTag("agents.editor.error")
                .assertTextContains("First add a chat model", substring = true).assertIsDisplayed().assertIsFocused()
        }
        compose.runOnIdle {
            assertEquals(0, writes.size)
            assertNull(draft.chatModelId)
        }
    }

    @Test fun changedModelRoleCannotSilentlyBecomeThePrimaryModel() {
        show(AgentEditorUi(name = "Assistant", chatModelId = "v", modelOptions = listOf(vision, chat)))
        button("agents.model.chat").assertTextContains("Model unavailable", substring = true)
        save()
        compose.onNodeWithText("This chat model is unavailable. Choose another model.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, writes.size) }
        button("agents.model.chat").performClick()
        compose.onNodeWithText("Local chat").performClick()
        save()
        compose.runOnIdle {
            assertEquals("c", writes.single().chatModelId)
            assertNull(writes.single().visionModelId)
        }
    }

    @Test fun longListFiltersWithinTheRoleAndCancellingLeavesEverySelectionUntouched() {
        val options = List(36) { AgentModelOptionUi("c$it", "Cloud / chat-$it", "CHAT") } +
            AgentModelOptionUi("v", "Cloud / vision-29", "VISION")
        val initial = AgentEditorUi(
            name = "Test", chatModelId = "c0", visionModelId = "v", modelOptions = options,
        )
        show(initial)
        button("agents.model.chat").performClick()
        val filter = compose.onNodeWithTag("agents.model.chat.filter")
        filter.performTextReplacement("nowhere")
        compose.onNodeWithText("No matching models.").assertIsDisplayed()
        compose.onNodeWithTag("agents.model.chat.cancel").performClick()
        compose.runOnIdle { assertEquals(initial, draft) }
        button("agents.model.chat").performClick()
        filter.performTextReplacement("cloud 29")
        compose.onNodeWithText("Cloud / vision-29").assertDoesNotExist()
        compose.onNodeWithText("Cloud / chat-0").assertDoesNotExist()
        compose.onNodeWithText("Cloud / chat-29").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(initial.copy(chatModelId = "c29"), draft)
            assertEquals(0, writes.size)
        }
    }

    @Test fun hostFailureReturnsToTheVisibleEditorWithoutResubmitting() {
        show(AgentEditorUi(name = "Assistant", chatModelId = "c", modelOptions = listOf(chat)))
        button("agents.editor.retrieval")
        save()
        compose.runOnIdle { failure = "Storage unavailable" }
        compose.onNodeWithText("Storage unavailable").assertIsDisplayed()
        compose.runOnIdle { assertEquals(draft, writes.single()) }
        button("agents.editor.retrieval")
        save()
        compose.onNodeWithText("Storage unavailable").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(draft, draft), writes) }
    }
}
