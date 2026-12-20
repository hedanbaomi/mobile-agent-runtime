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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
        compose.onNodeWithTag("provider.modelId").performScrollTo().performTextReplacement("chat-model")
        compose.onNodeWithTag("provider.role").performScrollTo().performClick()
        compose.onNodeWithTag("provider.role.VISION").performClick()
        // The popup exits in its own window. A tap on the underlying editor before
        // that transition ends can dismiss the menu without hitting Advanced.
        compose.waitUntil(5_000) {
            state.draft.role == "VISION" &&
                compose.onAllNodesWithTag("provider.role.VISION").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("provider.contextLimit.title").assertDoesNotExist()
        compose.onNodeWithTag("provider.advanced").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("provider.contextWindowValue").performScrollTo().performTextReplacement("16000")
        compose.onNodeWithTag("provider.advanced").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("provider.contextWindowValue").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("p", state.draft.id)
            assertEquals("chat-model", state.draft.modelId)
            assertEquals("VISION", state.draft.role)
            assertEquals("16000", state.draft.contextWindowValue)
            assertEquals(0, calls)
        }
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
