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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.agents.AgentEditorUi
import runtime.mobileagent.feature.agents.AgentModelOptionUi
import runtime.mobileagent.feature.agents.AgentsActions
import runtime.mobileagent.feature.agents.AgentsScreen
import runtime.mobileagent.feature.agents.AgentsUiState
import runtime.mobileagent.feature.providers.ProviderCardUi
import runtime.mobileagent.feature.providers.ProviderDraft as UiDraft
import runtime.mobileagent.feature.providers.ProvidersActions
import runtime.mobileagent.feature.providers.ProvidersScreen
import runtime.mobileagent.feature.providers.ProvidersUiState
import runtime.mobileagent.ui.AppLocalizedResources

class SetupSimplicityTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    @Test fun existingProviderCanAddItsFirstModelWithoutProbingOrSaving() {
        val provider = ProviderCardUi("p", "Example", "https://example.invalid", "OPENAI_COMPATIBLE")
        var state by mutableStateOf(ProvidersUiState(providers = listOf(provider), selectedProviderId = provider.id))
        var calls = 0
        compose.setContent {
            MaterialTheme {
                ProvidersScreen(
                    state = state,
                    actions = ProvidersActions(
                        onOpenEditor = { id ->
                            state = state.copy(editorOpen = true, draft = UiDraft(id = id, name = provider.name, baseUrl = provider.baseUrl))
                        },
                        onDraftChange = { state = state.copy(draft = it) },
                        onSave = { calls++ },
                        onProbe = { calls++ },
                        onTestConnection = { calls++ },
                    ),
                    renderEditorAsPage = true,
                )
            }
        }
        compose.onNodeWithTag("provider.testConnection").assertIsNotEnabled()
        compose.onNodeWithTag("provider.capabilityProbe").assertIsNotEnabled()
        compose.onNodeWithTag("provider.addModel").performScrollTo().performClick()
        enterAndFinish("provider.modelId", "chat-model")
        tapProviderControl("provider.role")
        val vision = compose.onNodeWithTag("provider.role.VISION")
        compose.waitUntil(5_000) { vision.isDisplayed() }
        vision.assertIsDisplayed().performClick()
        // The popup exits in its own window. A tap on the underlying editor before
        // that transition ends can dismiss the menu without hitting Advanced.
        compose.waitUntil(5_000) {
            state.draft.role == "VISION" &&
                compose.onAllNodesWithTag("provider.role.VISION").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("provider.contextLimit.title").assertDoesNotExist()
        tapProviderControl("provider.advanced")
        enterAndFinish("provider.contextWindowValue", "16000")
        tapProviderControl("provider.advanced")
        compose.onNodeWithTag("provider.contextWindowValue").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("p", state.draft.id)
            assertEquals("chat-model", state.draft.modelId)
            assertEquals("VISION", state.draft.role)
            assertEquals("16000", state.draft.contextWindowValue)
            assertEquals(0, calls)
        }
    }

    @Test fun outputWarningFollowsTheVisibleContextSourceAndDoneDoesNotSubmit() {
        val provider = ProviderCardUi("p", "Example", "https://example.invalid", "OPENAI_COMPATIBLE")
        var state by mutableStateOf(ProvidersUiState(
            providers = listOf(provider), selectedProviderId = provider.id, editorOpen = true,
            draft = UiDraft(
                id = provider.id, name = provider.name, baseUrl = provider.baseUrl, modelId = "text",
                contextLimit = "32768", contextWindowValue = "4096", outputLimitMode = "MANUAL", outputLimit = "8192",
            ),
        ))
        var calls = 0
        compose.setContent {
            MaterialTheme {
                ProvidersScreen(
                    state = state,
                    actions = ProvidersActions(
                        onDraftChange = { state = state.copy(draft = it) },
                        onSave = { calls++ }, onProbe = { calls++ }, onTestConnection = { calls++ },
                    ),
                    renderEditorAsPage = true,
                )
            }
        }
        val output = compose.onNodeWithTag("provider.outputLimit")
        val warning = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)
        val valid = SemanticsMatcher.keyNotDefined(SemanticsProperties.Error)
        // The hidden manual value (32768) must not hide a violation of the declared window (4096).
        // Match the original editable field by value, independently of any newly added test tag.
        compose.onNode(hasSetTextAction() and hasText("8192")).performScrollTo().assertIsDisplayed().assert(warning)
        compose.onNodeWithTag("provider.contextWindowValue").assert(valid)
        compose.onNodeWithTag("provider.save").assertIsNotEnabled()
        enterAndFinish("provider.outputLimit", "2048")
        output.assert(valid)
        tapProviderControl("provider.contextLimitMode.manual")
        enterAndFinish("provider.contextLimit", "1024")
        output.performScrollTo().assert(warning)
        enterAndFinish("provider.outputLimit", "1024")
        output.assert(valid)
        compose.runOnIdle {
            assertEquals("1024", state.draft.contextLimit)
            assertEquals("1024", state.draft.outputLimit)
            assertEquals("4096", state.draft.contextWindowValue)
            assertEquals(0, calls)
        }
    }

    private fun enterAndFinish(tag: String, value: String) {
        val field = compose.onNodeWithTag(tag)
        field.performScrollTo().performClick().performTextReplacement(value)
        field.performImeAction()
        field.assertIsNotFocused().assertTextContains(value)
    }

    private fun tapProviderControl(tag: String) {
        // IME insets can change after Compose has settled. Restore visibility if
        // the control was moved out of view, then issue exactly one click.
        val control = compose.onNodeWithTag(tag).performScrollTo()
        var bounds = control.fetchSemanticsNode().boundsInWindow
        var stable = android.os.SystemClock.uptimeMillis()
        compose.waitUntil(5_000) {
            if (!control.isDisplayed()) control.performScrollTo()
            val next = control.fetchSemanticsNode().boundsInWindow
            val now = android.os.SystemClock.uptimeMillis()
            if (next != bounds || next.isEmpty) {
                bounds = next
                stable = now
            }
            !next.isEmpty && now - stable >= 250
        }
        control.assertIsDisplayed().performClick()
    }

    @Test fun smallAgentEditorKeepsExplicitSelectionsAcrossLanguageAndAdvancedControls() {
        var language by mutableStateOf("en-US")
        var draft by mutableStateOf(AgentEditorUi(name = "Test"))
        compose.setContent {
            AppLocalizedResources(language) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f)) {
                    MaterialTheme {
                        Box(Modifier.size(320.dp, 640.dp)) {
                            AgentsScreen(
                                AgentsUiState(editor = draft, editorOpen = true, language = language),
                                AgentsActions(onEditorChange = { draft = it }),
                                renderEditorAsPage = true,
                            )
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("First add a chat model in Providers.", substring = true).assertIsDisplayed()
        compose.runOnIdle { draft = draft.copy(modelOptions = listOf(AgentModelOptionUi("vision", "Vision", "VISION"))) }
        compose.onNodeWithText("First add a chat model in Providers.", substring = true).assertIsDisplayed()
        compose.runOnIdle { draft = draft.copy(modelOptions = listOf(AgentModelOptionUi("model", "Example model", "CHAT"))) }
        compose.onNodeWithTag("agents.model.chat").assertIsDisplayed().performClick()
        compose.onNodeWithText("Example model").performClick()
        compose.onNodeWithTag("agents.model.vision").assertDoesNotExist()
        compose.onNodeWithTag("agents.editor.moreModels").performScrollTo().performClick()
        compose.onNodeWithTag("agents.model.vision").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { language = "zh-CN" }
        compose.onNodeWithText("收起更多模型与参数").performScrollTo().performClick()
        compose.onNodeWithTag("agents.editor.retrieval").performScrollTo().performClick()
        compose.onNodeWithTag("agents.editor.retrieval.automatic").performClick()
        compose.runOnIdle {
            assertEquals(AgentEditorUi(
                name = "Test",
                modelOptions = listOf(AgentModelOptionUi("model", "Example model", "CHAT")),
                chatModelId = "model",
                retrievalMode = "automatic",
            ), draft)
        }
    }
}
