// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.agents.AgentEditorUi
import runtime.mobileagent.feature.agents.AgentsActions
import runtime.mobileagent.feature.agents.AgentsScreen
import runtime.mobileagent.feature.agents.AgentsUiState
import runtime.mobileagent.feature.settings.SearchSaveFeedback
import runtime.mobileagent.feature.settings.SettingsActions
import runtime.mobileagent.feature.settings.SettingsScreen
import runtime.mobileagent.feature.settings.SettingsUiState

class WebSearchConfigurationUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    @Test fun reselectingTheSameProviderPreservesTheDraftAndBusyPreventsDoubleSave() {
        val state = mutableStateOf(SettingsUiState())
        var selections = 0
        val drafts = runtime.mobileagent.feature.settings.SettingsEditDrafts()
        lateinit var shell: runtime.mobileagent.ui.ShellDraftState
        val route = runtime.mobileagent.ui.AppRoutes.SETTINGS
        compose.setContent {
            shell = runtime.mobileagent.ui.rememberShellDraftState()
            runtime.mobileagent.ui.WatchSettingsWrite(shell, drafts)
            SettingsScreen(
                state.value, SettingsActions(onWebSearchProvider = { selections++ }),
                drafts = drafts, onDraftChanged = { dirty, close -> shell.register(route, dirty, close, route) },
                onRequestClose = { shell.requestClose(route) },
            )
        }
        compose.onNodeWithTag("settings.open.search").performScrollTo().performClick()
        val field = compose.onNodeWithTag("settings.web_search.key")
        val save = compose.onNodeWithTag("settings.web_search.save")
        field.performScrollTo().performTextInput("test-only")
        compose.onNodeWithText("Brave").performScrollTo().performClick()
        compose.onNodeWithTag("settings.web_search.provider.brave").performClick()
        save.assertIsEnabled()
        compose.runOnIdle {
            assertEquals(0, selections)
            assertEquals(true, drafts.beginWrite())
            assertFalse(drafts.beginWrite())
            state.value = state.value.copy(searchSaveFeedback = SearchSaveFeedback.SAVING)
            shell.requestClose(route)
            shell.requestRoute(runtime.mobileagent.ui.AppRoutes.CHAT, route) { error("left while saving") }
            assertFalse(shell.unsavedDialog)
        }
        field.assertIsNotEnabled()
        save.assertIsNotEnabled()
        compose.onNodeWithTag("settings.web_search.feedback").assertExists()
        compose.runOnIdle {
            state.value = state.value.copy(searchSaveFeedback = SearchSaveFeedback.FAILED)
            drafts.endWrite()
            shell.requestClose(route)
            assertEquals(true, shell.unsavedDialog)
            shell.keepEditing()
        }
        field.assertIsEnabled()
        save.assertIsEnabled()
    }

    @Test fun changingProviderClearsUnsavedKeyAndSavesOnlyTheSelectedService() {
        val state = mutableStateOf(SettingsUiState())
        val saved = mutableListOf<Pair<String, String>>()
        compose.setContent {
            // The production shell resolves string resources against the SettingsUiState
            // language; a direct SettingsScreen call must keep the same contract.
            runtime.mobileagent.ui.AppLocalizedResources(state.value.language) {
                MaterialTheme {
                    SettingsScreen(state.value, SettingsActions(
                        onWebSearchProvider = { state.value = state.value.copy(webSearchProviderId = it) },
                        onSaveWebSearch = { provider, key -> saved += provider to key },
                    ))
                }
            }
        }
        compose.onNodeWithTag("settings.open.search").performScrollTo().performClick()
        compose.onNodeWithTag("settings.web_search.key").performScrollTo().performTextInput("discarded-draft")
        compose.onNodeWithText("Brave").performScrollTo().performClick()
        compose.onNodeWithTag("settings.web_search.provider.tavily").performClick()
        compose.onNodeWithTag("settings.web_search.key").assertTextEquals("Tavily API Key", "")
        compose.onNodeWithTag("settings.web_search.key").performTextInput("fixture-tavily")
        compose.onNodeWithText("保存并启用").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("tavily" to "fixture-tavily"), saved) }
        compose.runOnUiThread { state.value = state.value.copy(language = "en-US") }
        compose.onNodeWithText("Tavily").performScrollTo().performClick()
        compose.onNodeWithTag("settings.web_search.provider.exa").performClick()
        compose.onNodeWithTag("settings.web_search.key").performTextInput("fixture-exa")
        compose.onNodeWithText("Save and enable").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("exa" to "fixture-exa", saved.last()) }
        compose.onNodeWithText("Exa").performScrollTo().performClick()
        compose.onNodeWithTag("settings.web_search.provider.deepseek").performClick()
        compose.onNodeWithTag("settings.web_search.key").assertTextEquals("DeepSeek API Key", "")
        compose.onNodeWithText("DeepSeek supports Search and Fetch with one API key. The model chooses whether to search or read a public page. Queries and page URLs are sent to DeepSeek; both operations may incur charges.").assertExists()
        compose.onNodeWithTag("settings.web_search.key").performTextInput("fixture-deepseek")
        compose.onNodeWithText("Save and enable").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("deepseek" to "fixture-deepseek", saved.last()) }
        compose.runOnUiThread { state.value = state.value.copy(language = "zh-CN") }
        compose.onNodeWithText("DeepSeek 的 Search 和 Fetch 共用一个 API Key，模型可按需搜索或读取公开网页。查询词和网页地址会发送给 DeepSeek，两种操作都可能收费。").assertExists()
    }

    @Test fun agentSearchOptInIsSeparateFromSkippingOtherToolConfirmations() {
        val state = mutableStateOf(AgentsUiState(editor = AgentEditorUi(name = "Fixture"), editorOpen = true))
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(state.value.language) {
                MaterialTheme {
                    AgentsScreen(state.value, AgentsActions(onEditorChange = {
                        state.value = state.value.copy(editor = it)
                    }), renderEditorAsPage = true)
                }
            }
        }
        compose.onNodeWithTag("agents.editor.web_search").performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.runOnIdle { assertFalse(state.value.editor!!.skipToolConfirmations) }
        compose.runOnUiThread { state.value = state.value.copy(language = "en-US") }
        compose.onNodeWithText("Allow web search").assertExists()
        compose.onNodeWithTag("agents.editor.web_search").performScrollTo().performClick().assertIsOff()
    }
}
