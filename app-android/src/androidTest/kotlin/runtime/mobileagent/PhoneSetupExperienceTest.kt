// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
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
}
