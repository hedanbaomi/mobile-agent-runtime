// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performTextInput
import runtime.mobileagent.feature.settings.PromptWriteFeedback
import runtime.mobileagent.feature.settings.SettingsEditDrafts
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.settings.AuthorityUiState
import runtime.mobileagent.feature.settings.SettingsActions
import runtime.mobileagent.feature.settings.SettingsScreen
import runtime.mobileagent.feature.settings.SettingsUiState
import runtime.mobileagent.ui.AppLocalizedResources

class PhoneSetupExperienceTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    @Test fun findingKeysSeparatesWebSearchFromModelsAndRemembersTheFilterOnBack() {
        var providers = 0
        var agents = 0
        compose.setContent {
            AppLocalizedResources("zh-CN") {
                SettingsScreen(SettingsUiState(), SettingsActions(
                    onOpenProviders = { providers++ }, onOpenAgents = { agents++ },
                ))
            }
        }
        compose.onNodeWithTag("settings.agents").performScrollTo().performClick()
        compose.onNodeWithTag("settings.find").performTextReplacement("  APIkey ")
        compose.onNodeWithTag("settings.agents").assertDoesNotExist()
        compose.onNodeWithTag("settings.models").performScrollTo().performClick()
        compose.onNodeWithTag("settings.open.search").performScrollTo().performClick()
        compose.onNodeWithTag("settings.web_search.key").assertExists()
        compose.onNodeWithTag("settings.section.back").performScrollTo().performClick()
        compose.onNodeWithTag("settings.find").assertTextContains("APIkey", substring = true)
        compose.onNodeWithTag("settings.phone.channel").assertDoesNotExist()
        compose.onNodeWithTag("settings.find.clear").performClick()
        compose.onNodeWithTag("settings.phone.channel").assertExists()
        compose.runOnIdle {
            assertEquals(1, providers)
            assertEquals(1, agents)
        }
    }

    @Test fun pluralEnglishTermsOpenTheSpecificEntryInChinese() {
        var skills = 0
        compose.setContent {
            AppLocalizedResources("zh-CN") {
                SettingsScreen(SettingsUiState(), SettingsActions(onOpenSkills = { skills++ }))
            }
        }
        val find = compose.onNodeWithTag("settings.find")
        find.performTextReplacement("skills")
        compose.onNodeWithTag("settings.open.features").assertDoesNotExist()
        compose.onNodeWithTag("settings.skills").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, skills) }
        for (term in listOf("providers", "models", "API keys")) {
            find.performTextReplacement(term)
            compose.onNodeWithTag("settings.models").assertExists()
        }
        find.performTextReplacement("agents")
        compose.onNodeWithTag("settings.agents").assertExists()
    }

    @Test fun searchOnlyUsesDirectoryTextAndArchiveOpensDirectly() {
        var opened = 0
        compose.setContent {
            AppLocalizedResources("en-US") {
                SettingsScreen(SettingsUiState(language = "en-US", globalRootPrompt = "unlisted phrase"),
                    SettingsActions(onOpenArchivedConversations = { opened++ }))
            }
        }
        val find = compose.onNodeWithTag("settings.find")
        find.performTextReplacement("unlisted phrase")
        compose.onNodeWithTag("settings.find.empty").assertExists()
        find.performTextReplacement("dark")
        compose.onNodeWithTag("settings.appearance").assertExists()
        find.performTextReplacement("ARCHIVE")
        compose.runOnIdle { assertEquals(0, opened) }
        compose.onNodeWithTag("settings.archive").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun searchNarrowsIndividualControlsAndOpensMatchingDestinationsDirectly() {
        val destinations = mutableListOf<String>()
        val mcp = mutableStateOf(false)
        compose.setContent {
            AppLocalizedResources("en-US") {
                SettingsScreen(
                    SettingsUiState(language = "en-US", mcpEntryEnabled = mcp.value),
                    SettingsActions(
                        onOpenKnowledge = { destinations += "knowledge" },
                        onOpenSkills = { destinations += "skills" },
                        onOpenAnnouncements = { destinations += "news" },
                        onOpenMcpSettings = { destinations += "mcp" },
                    ),
                    notificationSettings = { androidx.compose.material3.Text("Notification controls") },
                )
            }
        }
        val find = compose.onNodeWithTag("settings.find")
        find.performTextReplacement("language")
        compose.onNodeWithText("Language").assertExists()
        compose.onNodeWithText("Theme").assertDoesNotExist()
        compose.onNodeWithText("Notification controls").assertDoesNotExist()
        find.performTextReplacement("主题")
        compose.onNodeWithText("Theme").assertExists()
        compose.onNodeWithText("Language").assertDoesNotExist()
        find.performTextReplacement("notification")
        compose.onNodeWithText("Notification controls").assertExists()
        compose.onNodeWithText("Theme").assertDoesNotExist()
        find.performTextReplacement("MCP")
        compose.onNodeWithTag("settings.mcp").performScrollTo().performClick()
        compose.onNodeWithTag("settings.feature_entry").assertExists()
        compose.runOnIdle { assertEquals(emptyList<String>(), destinations); mcp.value = true }
        compose.onNodeWithTag("settings.section.back").performScrollTo().performClick()
        for ((term, destination) in listOf(
            "knowledge" to "knowledge", "技能" to "skills", "news" to "news", "MCP" to "mcp",
        )) {
            find.performTextReplacement(term)
            compose.onNodeWithTag("settings.open.features").assertDoesNotExist()
            compose.onNodeWithTag("settings.$destination").performScrollTo().performClick()
        }
        compose.runOnIdle { assertEquals(listOf("knowledge", "skills", "news", "mcp"), destinations) }
    }

    @Test fun commonProviderSpellingsAndControlActionsFindTheRightSettingsWithoutGrantingAccess() {
        var requests = 0
        val language = mutableStateOf("en-US")
        compose.setContent {
            AppLocalizedResources(language.value) {
                SettingsScreen(
                    SettingsUiState(language = language.value),
                    SettingsActions(
                        onSelectAuthority = { requests++ },
                        onEnableShizuku = { requests++ },
                        onOpenAccessibilitySettings = { requests++ },
                        onScreenObservationEnabled = { requests++ },
                        onScreenActionsEnabled = { requests++ },
                    ),
                )
            }
        }
        val find = compose.onNodeWithTag("settings.find")
        for (locale in listOf("en-US", "zh-CN")) {
            compose.runOnIdle { language.value = locale }
            for (term in listOf("API-Key", "ＡＰＩ＿Ｋｅｙ", "API密钥")) {
                find.performTextReplacement(term)
                compose.onNodeWithTag("settings.models").assertExists()
                compose.onNodeWithTag("settings.open.search").assertExists()
            }
            for (term in listOf("base_url", "Vertex Express", "Google AI Studio", "OpenAI/Responses")) {
                find.performTextReplacement(term)
                compose.onNodeWithTag("settings.models").assertExists()
                compose.onNodeWithTag("settings.open.search").assertDoesNotExist()
            }
            find.performTextReplacement("---")
            compose.onNodeWithTag("settings.find.empty").assertExists()
            for (term in listOf("mouse click", "long press", "device_act", "控制手机", "模拟鼠标", "长按", "滚动")) {
                find.performTextReplacement(term)
                compose.onNodeWithTag("settings.phone.screen").assertExists()
            }
        }
        compose.onNodeWithTag("settings.phone.screen").performScrollTo().performClick()
        compose.onNodeWithTag("settings.screen_observation.enabled").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, requests) }
    }

    @Test fun phoneShortcutsOpenOnlyTheirPageAndNeverRequestAccess() {
        var requests = 0
        compose.setContent {
            SettingsScreen(
                SettingsUiState(),
                SettingsActions(
                    onSelectAuthority = { requests++ },
                    onEnableShizuku = { requests++ },
                    onOpenAccessibilitySettings = { requests++ },
                    onScreenObservationEnabled = { requests++ },
                    onScreenActionsEnabled = { requests++ },
                ),
            )
        }
        compose.onNodeWithTag("settings.phone.channel").assertIsDisplayed().performClick()
        compose.onNodeWithTag("settings.authority.selected").assertIsDisplayed()
        compose.onNodeWithTag("settings.section.back").performScrollTo().performClick()
        compose.onNodeWithTag("settings.phone.screen").performScrollTo().performClick()
        compose.onNodeWithTag("settings.screen_observation.enabled").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, requests) }
    }

    @Test fun directoryKeepsCredentialsOffTheHomePageAndOpensBackup() {
        compose.setContent { SettingsScreen(SettingsUiState()) }
        compose.onNodeWithTag("settings.web_search.key").assertDoesNotExist()
        compose.onNodeWithTag("settings.authorities").assertDoesNotExist()
        compose.onNodeWithTag("settings.open.backup").performScrollTo().performClick()
        compose.onNodeWithTag("settings.archived_conversations").assertIsDisplayed()
    }

    @Test fun changingLanguageNeedsNoPopupAndKeepsTheSearchEditable() {
        val chosen = mutableStateOf("system")
        val writes = mutableListOf<String>()
        compose.setContent {
            val locale = if (chosen.value == "zh-CN") "zh-CN" else "en-US"
            AppLocalizedResources(locale) {
                SettingsScreen(
                    SettingsUiState(language = locale, languagePreference = chosen.value),
                    SettingsActions(onLanguage = { chosen.value = it; writes += it }),
                )
            }
        }
        val query = compose.onNodeWithTag("settings.find")
        query.performTextReplacement("language")
        val system = compose.onNodeWithTag("settings.language.system")
        system.performScrollTo().assertIsSelected().performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        val chinese = compose.onNodeWithTag("settings.language.zh-CN")
        chinese.assertIsNotSelected().performScrollTo().performClick().assertIsSelected()
        system.assertTextContains("跟随系统").assertIsNotSelected()
        query.performTextReplacement("mouse")
        compose.onNodeWithTag("settings.phone.screen").assertExists()
        query.performTextReplacement("语言")
        compose.onNodeWithTag("settings.language.en-US").performScrollTo().performClick().assertIsSelected()
        system.assertTextContains("System").performScrollTo().performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(listOf("zh-CN", "en-US", "system"), writes) }
    }

    @Test fun systemSelectionFollowsTheCurrentResourceLanguage() {
        val locale = mutableStateOf("en-US")
        compose.setContent {
            AppLocalizedResources(locale.value) {
                SettingsScreen(SettingsUiState(language = locale.value, languagePreference = "system"))
            }
        }
        compose.onNodeWithText("System").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { locale.value = "zh-CN" }
        compose.onNodeWithText("跟随系统").performScrollTo().assertIsDisplayed()
    }

    @Test fun statusTracksConnectionConsentAndLocaleSeparately() {
        val state = mutableStateOf(SettingsUiState(language = "en-US"))
        compose.setContent {
            AppLocalizedResources(state.value.language) { SettingsScreen(state.value) }
        }
        val channel = compose.onNodeWithTag("settings.phone.channel")
        val screen = compose.onNodeWithTag("settings.phone.screen")
        channel.assertTextContains("Choose a channel", substring = true)
        screen.assertTextContains("Off", substring = true)
        compose.runOnIdle {
            state.value = state.value.copy(
                selectedAuthority = "SHIZUKU",
                shizukuAuthority = AuthorityUiState("SHIZUKU", platformGrant = "GRANTED"),
                screenObservationEnabled = true,
            )
        }
        channel.assertTextContains("Shizuku · Granted · Disconnected")
        screen.assertTextContains("Waiting for accessibility", substring = true)
        compose.runOnIdle {
            state.value = state.value.copy(
                language = "zh-CN",
                shizukuAuthority = state.value.shizukuAuthority.copy(connection = "CONNECTED"),
                screenObservationConnected = true,
            )
        }
        channel.assertTextContains("Shizuku · 已授权 · 已连接")
        screen.assertTextContains("服务已连接，辅助操作已关闭")
        compose.runOnIdle { state.value = state.value.copy(screenActionsEnabled = true) }
        screen.assertTextContains("已连接读屏，操作手机还需连接 Shizuku 或 ADB")
        compose.runOnIdle { state.value = state.value.copy(screenActionChannelReady = true) }
        screen.assertTextContains("服务已连接，已开启辅助操作")
        compose.runOnIdle { state.value = state.value.copy(screenActionsSupported = false, screenActionChannelReady = false) }
        screen.assertTextContains("当前版本仅支持读屏")
    }

    @Test fun promptWriteDoesNotOfferDiscardWhileWritingAndKeepsInputOnFailure() {
        val drafts = SettingsEditDrafts()
        lateinit var shell: runtime.mobileagent.ui.ShellDraftState
        val route = runtime.mobileagent.ui.AppRoutes.SETTINGS
        var submitted = ""
        compose.setContent {
            shell = runtime.mobileagent.ui.rememberShellDraftState()
            runtime.mobileagent.ui.WatchSettingsWrite(shell, drafts)
            AppLocalizedResources("zh-CN") {
                SettingsScreen(SettingsUiState(globalRootPromptUnlocked = true, promptFeedback = drafts.promptFeedback),
                    SettingsActions(onSaveRootPrompt = { submitted = it; drafts.beginPromptWrite() }),
                    drafts = drafts, onDraftChanged = { value, discard -> shell.register(route, value, discard, route) },
                    onRequestClose = { shell.requestClose(route) })
            }
        }
        compose.onNodeWithTag("settings.open.prompt").performScrollTo().performClick()
        val field = compose.onNodeWithTag("settings.root_prompt.input")
        field.performScrollTo().performTextInput("draft retained")
        compose.runOnIdle { assertEquals(true, shell.editorDirty) }
        val save = compose.onNodeWithText("保存覆盖")
        save.performScrollTo().performClick()
        save.assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(true, shell.saving)
            shell.requestClose(route)
            shell.requestRoute(runtime.mobileagent.ui.AppRoutes.CHAT, route) { error("left while writing") }
            assertEquals(false, shell.unsavedDialog)
            assertEquals("draft retained", submitted)
            drafts.finishPromptWrite(PromptWriteFeedback.FAILED)
            assertEquals(false, shell.saving)
            shell.requestClose(route)
            assertEquals(true, shell.unsavedDialog)
            shell.keepEditing()
        }
        field.assertTextContains("draft retained")
        save.assertIsEnabled()
        compose.runOnIdle { assertEquals(true, shell.editorDirty) }
        save.performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(true, shell.saving)
            drafts.finishPromptWrite(PromptWriteFeedback.SAVED)
            assertEquals(false, shell.saving)
        }
    }
}
