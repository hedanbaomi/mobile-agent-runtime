// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.settings.SettingsActions
import runtime.mobileagent.feature.settings.SettingsScreen
import runtime.mobileagent.feature.settings.SettingsUiState
import runtime.mobileagent.ui.AppLocalizedResources

class ScreenObservationSettingsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    private fun showSettings(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { AppLocalizedResources("en-US", content) }
    }

    @Test fun connectedScreenStillRequiresAChannelAndNeverSelectsItImplicitly() {
        var changes = 0
        val state = androidx.compose.runtime.mutableStateOf(SettingsUiState(language = "en-US",
            screenObservationConnected = true, screenObservationEnabled = true, screenActionsEnabled = true))
        showSettings { SettingsScreen(state.value, SettingsActions(onSelectAuthority = { changes++ })) }
        compose.onNodeWithTag("settings.phone.screen").performScrollTo().performClick()
        compose.onNodeWithTag("settings.screen_observation.status").assertTextEquals("Connected")
        compose.onNodeWithTag("settings.screen_observation.channel").performScrollTo().performClick()
        compose.onNodeWithTag("settings.authority.selected").assertExists()
        compose.onNodeWithTag("settings.section.back").performScrollTo().performClick()
        compose.onNodeWithTag("settings.screen_observation.settings").assertExists()
        compose.runOnIdle { state.value = state.value.copy(screenActionChannelReady = true) }
        compose.onNodeWithTag("settings.screen_observation.channel_hint").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(screenActionsSupported = false, screenActionsEnabled = false) }
        compose.onNodeWithTag("settings.screen_observation.actions").assertIsNotEnabled()
        assertEquals(0, changes)
    }

    @Test fun shortcutBackCancelsPendingPairingWithoutAuthorizingOrChangingChannels() {
        var cancelled = 0
        var changes = 0
        val page = androidx.compose.runtime.mutableStateOf<runtime.mobileagent.feature.settings.PhoneControlPage?>(
            runtime.mobileagent.feature.settings.PhoneControlPage.CHANNEL)
        showSettings {
            SettingsScreen(
                SettingsUiState(language = "en-US",
                    wiredPairing = runtime.mobileagent.feature.settings.WiredPairingUiState(hasToken = true)),
                SettingsActions(
                    onCancelWiredPairing = { cancelled++ },
                    onSelectAuthority = { changes++ },
                    onScreenObservationEnabled = { changes++ },
                    onScreenActionsEnabled = { changes++ },
                ),
                phoneShortcut = page.value,
                onPhoneNavigation = { page.value = it },
            )
        }
        compose.onNodeWithTag("settings.section.back").performScrollTo().performClick()
        compose.onNodeWithTag("settings.screen_observation.enabled").assertExists()
        compose.onNodeWithTag("settings.section.back").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(1, cancelled)
            assertEquals(0, changes)
            assertEquals(null, page.value)
        }
    }

    @Test fun actionsHaveSeparateOptInAndCannotEnableBeforeObservationConsent() {
        var actionsAllowed = false
        val observation = androidx.compose.runtime.mutableStateOf(false)
        showSettings { SettingsScreen(SettingsUiState(language = "en-US", screenObservationEnabled = observation.value),
            SettingsActions(onScreenActionsEnabled = { actionsAllowed = it })) }
        compose.onNodeWithTag("settings.phone.screen").performScrollTo().performClick()
        compose.onNodeWithTag("settings.screen_observation.actions").performScrollTo().assertIsNotEnabled()
        compose.runOnUiThread { observation.value = true }
        compose.onNodeWithTag("settings.screen_observation.actions").assertIsEnabled().performClick()
        compose.onNodeWithText("Allow assisted control?").assertIsDisplayed()
        assertFalse(actionsAllowed)
        compose.onNodeWithText("Allow actions", useUnmergedTree = true).performClick()
        assertTrue(actionsAllowed)
    }

    @Test fun enablingRequiresDisclosureAndSystemSettingsIsAnExplicitAction() {
        var consent = false
        var settingsOpened = false
        showSettings { SettingsScreen(SettingsUiState(language = "en-US"), SettingsActions(
            onScreenObservationEnabled = { consent = it }, onOpenAccessibilitySettings = { settingsOpened = true },
        )) }
        compose.onNodeWithTag("settings.phone.screen").performScrollTo().performClick()
        compose.onNodeWithTag("settings.screen_observation.enabled").performScrollTo().performClick()
        compose.onNodeWithText("Allow screen content requests?").assertIsDisplayed()
        assertFalse(consent)
        compose.onNodeWithText("Allow requests", useUnmergedTree = true).performClick()
        assertTrue(consent)
        assertFalse(settingsOpened)
        compose.onNodeWithTag("settings.screen_observation.settings").performScrollTo().performClick()
        assertTrue(settingsOpened)
    }
}
