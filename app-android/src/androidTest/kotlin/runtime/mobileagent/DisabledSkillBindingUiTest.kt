// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.agents.AgentBindingHint
import runtime.mobileagent.feature.agents.AgentCardUi
import runtime.mobileagent.feature.agents.AgentCompactPane
import runtime.mobileagent.feature.agents.AgentEditorUi
import runtime.mobileagent.feature.agents.AgentNotice
import runtime.mobileagent.feature.agents.AgentResourceBindingUi
import runtime.mobileagent.feature.agents.AgentsActions
import runtime.mobileagent.feature.agents.AgentsScreen
import runtime.mobileagent.feature.agents.AgentsUiState
import runtime.mobileagent.feature.agents.withResourceSelection

class DisabledSkillBindingUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComposeTestHostActivity>()

    @Test
    fun oneIdInThreeResourceTypesCanBeSelectedIndependentlyAndLocalizedInPlace() {
        var language by mutableStateOf("en-US")
        val knowledge = AgentResourceBindingUi("same", "Example", "knowledge", false, AgentBindingHint.KNOWLEDGE)
        val paused = knowledge.copy(type = "skill", enabled = true, available = false, hint = AgentBindingHint.PAUSED)
        val book = knowledge.copy(type = "worldbook", hint = AgentBindingHint.WORLD_BOOK)
        var editor by mutableStateOf(AgentEditorUi(id = "local", resourceBindings = listOf(knowledge, paused, book)))
        composeRule.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(language) {
                MaterialTheme {
                    AgentsScreen(
                        state = AgentsUiState(editor = editor, editorOpen = true, language = language),
                        actions = AgentsActions(onToggleResource = { target, enabled ->
                            editor = editor.withResourceSelection(target, enabled)
                        }),
                        renderEditorAsPage = true,
                    )
                }
            }
        }
        val knowledgeBox = composeRule.onNodeWithTag("agents.resource.checkbox.knowledge.same")
        val bookBox = composeRule.onNodeWithTag("agents.resource.checkbox.worldbook.same")
        val skillBox = composeRule.onNodeWithTag("agents.resource.checkbox.skill.same")
        composeRule.onNodeWithText("Skill · Paused.", substring = true).performScrollTo().assertIsDisplayed()
        knowledgeBox.performScrollTo().performClick().assertIsOn()
        bookBox.assertIsOff()
        skillBox.assertIsOff().assertIsNotEnabled()
        composeRule.runOnIdle { language = "zh-CN" }
        composeRule.onNodeWithText("技能 · 技能已暂停", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("Skill · Paused.", substring = true).assertCountEquals(0)
        composeRule.onNodeWithTag("agents.resource.unbind.skill.same").performScrollTo().performClick()
        composeRule.onNodeWithText("技能恢复可用后", substring = true).performScrollTo().assertIsDisplayed()
        knowledgeBox.assertIsOn()
        bookBox.assertIsOff()
        skillBox.assertIsOff().assertIsNotEnabled()
        composeRule.onNodeWithTag("agents.resource.unbind.skill.same").assertDoesNotExist()
    }

    @Test
    fun agentCardAndSaveNoticeUseTheCurrentLanguageWithoutChangingNames() {
        var language by mutableStateOf("en-US")
        val agent = AgentCardUi("demo", "原名", 3, null, 2, 1)
        composeRule.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(language) {
                MaterialTheme {
                    AgentsScreen(
                        state = AgentsUiState(agents = listOf(agent), status = AgentNotice.SAVED, language = language),
                        compactPane = AgentCompactPane.LIST,
                    )
                }
            }
        }
        composeRule.onNodeWithText("Knowledge bases 2 · Active skills 1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Model unavailable").assertExists()
        composeRule.onNodeWithText("Agent saved.", substring = true).assertExists()
        composeRule.runOnIdle { language = "zh-CN" }
        composeRule.onNodeWithText("知识库 2 个 · 可用技能 1 个").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("模型不可用").assertExists()
        composeRule.onNodeWithText("已保存智能体。", substring = true).assertExists()
        composeRule.onNodeWithText("原名").assertExists()
        composeRule.onAllNodesWithText("Model unavailable").assertCountEquals(0)
    }

    @Test
    fun pausedAssociationIsUncheckedAndCanBeUnlinkedWithoutEnabling() {
        var editor by mutableStateOf(AgentEditorUi(
            id = "agent.paused", name = "Paused skill agent",
            resourceBindings = listOf(AgentResourceBindingUi(
                id = "paused", name = "Paused skill", type = "skill", enabled = true,
                available = false, selectable = true,
                hint = AgentBindingHint.PAUSED,
            )),
        ))
        composeRule.setContent {
            MaterialTheme {
                AgentsScreen(
                    state = AgentsUiState(editor = editor, editorOpen = true),
                    actions = AgentsActions(onToggleResource = { resource, enabled ->
                        editor = editor.withResourceSelection(resource, enabled)
                    }),
                    renderEditorAsPage = true,
                )
            }
        }
        composeRule.onNodeWithTag("agents.resource.checkbox.skill.paused")
            .performScrollTo().assertIsOff().assertIsNotEnabled()
        composeRule.onNodeWithTag("agents.resource.unbind.skill.paused").performClick()
        composeRule.runOnIdle { assertFalse(editor.resourceBindings.single().enabled) }
        composeRule.onNodeWithTag("agents.resource.unbind.skill.paused").assertDoesNotExist()
        composeRule.onNodeWithTag("agents.resource.checkbox.skill.paused").assertIsOff().assertIsNotEnabled()
    }
}
