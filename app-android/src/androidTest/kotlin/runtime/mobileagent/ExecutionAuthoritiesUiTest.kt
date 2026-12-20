// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertTrue
import runtime.mobileagent.domain.DangerousMode
import runtime.mobileagent.feature.settings.AuthorityUiState
import runtime.mobileagent.feature.settings.SettingsActions
import runtime.mobileagent.feature.settings.SettingsScreen
import runtime.mobileagent.feature.settings.SettingsUiState
import runtime.mobileagent.feature.settings.WiredPairingUiState
import runtime.mobileagent.feature.settings.R as SettingsR

class ExecutionAuthoritiesUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComposeTestHostActivity>()

    @Test
    fun settingsShowsPeerAuthoritiesAndHidesExcludedPositiveRows() {
        composeRule.setContent {
            SettingsScreen(SettingsUiState(language = "zh-CN"))
        }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()

        composeRule.onNodeWithTag("settings.authorities").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings.authority.selected").assertIsDisplayed()
        composeRule.onNodeWithText("已启用（逐次确认）").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Shizuku").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("有线 ADB（设备常驻）").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(
            composeRule.activity.getString(SettingsR.string.ui_trust_s_ce4bb255, "未配置"),
        ).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(
            composeRule.activity.getString(SettingsR.string.ui_user_authorized_files_saf_070a3e28),
        ).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings.dangerous_mode").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings.dangerous_mode.fail_closed").assertIsDisplayed()
        assertNoText("外部命令运行时")
        assertNoText("无线 ADB shell")
        assertNoText("设备策略（DPC）")
        assertNoText("打开开发者选项")
    }

    @Test
    fun compactSettingsScrollReachesSafAndDangerousModeControls() {
        composeRule.setContent {
            SettingsScreen(SettingsUiState(language = "zh-CN"))
        }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()

        composeRule.onNodeWithTag("settings.screen").assertIsDisplayed()
        // The action row is horizontally scrollable inside the settings' vertical scroll.
        // Scroll the stable vertical container first so the leaf button has real bounds.
        composeRule.onNodeWithTag("settings.workspace.saf").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings.saf.authorize").assertIsDisplayed()
        composeRule.onNodeWithTag("settings.dangerous_mode").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings.dangerous_mode.selector").assertIsDisplayed()
    }

    @Test
    fun settingsExplainsTheOneStepShizukuAndSafToAgentGrantFlow() {
        composeRule.setContent {
            SettingsScreen(
                SettingsUiState(
                    language = "zh-CN",
                    buildType = "debug",
                    shizukuAuthority = runtime.mobileagent.feature.settings.AuthorityUiState(
                        authority = "SHIZUKU",
                        availability = "READY",
                    ),
                    safWorkspace = runtime.mobileagent.feature.settings.SafWorkspaceUiState(
                        configured = true,
                        readGranted = true,
                        writeGranted = true,
                        persisted = true,
                        status = "ACTIVE",
                    ),
                ),
                SettingsActions(),
            )
        }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()

        composeRule.onNodeWithTag("settings.authority.shizuku.enable")
            .performScrollTo()
            .assertIsEnabled()
            .assertHasClickAction()
        composeRule.onNodeWithText(
            composeRule.activity.getString(SettingsR.string.ui_this_records_user_intent_selects_shizuku_d1e33de1),
        )
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("目录已授权给应用；还需到智能体页选择“只读”或“读写”，再用该智能体新建会话。")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("当前为 Debug 构建，危险模式被安全禁用；请安装 Review 构建进行核验。")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun debugBuildExplainsThatDangerousModeRequiresReviewInEnglish() {
        composeRule.setContent {
            SettingsScreen(
                SettingsUiState(
                    language = "en-US",
                    buildType = "debug",
                    dangerousModeBuildKnown = true,
                    dangerousModeBuildAllowed = false,
                ),
            )
        }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()

        composeRule.onNodeWithText(
            "Dangerous Mode is safely disabled in Debug builds; install a Review build to verify it.",
        ).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun lostSafGrantKeepsExplicitReauthorizationAndRevokeAvailable() {
        composeRule.setContent {
            SettingsScreen(
                SettingsUiState(
                    language = "zh-CN",
                    safWorkspace = runtime.mobileagent.feature.settings.SafWorkspaceUiState(
                        configured = false,
                        readGranted = true,
                        persisted = false,
                        status = "GRANT_LOST",
                    ),
                ),
            )
        }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()

        composeRule.onNodeWithTag("settings.saf.reauthorize").performScrollTo().assertIsEnabled()
        composeRule.onNodeWithTag("settings.saf.revoke").performScrollTo().assertIsEnabled()
    }

    @Test
    fun dangerousModeRequiresRiskConfirmationAndKeepsShellUnavailableVisible() {
        var selected: String? = null
        var state by mutableStateOf(
            SettingsUiState(
                language = "zh-CN",
                selectedAuthority = "SHIZUKU",
                shizukuAuthority = AuthorityUiState(
                    authority = "SHIZUKU",
                    platformGrant = "GRANTED",
                    availability = "TEMPORARILY_UNAVAILABLE",
                    connection = "DISCONNECTED",
                ),
                dangerousModeBuildAllowed = true,
            ),
        )
        composeRule.setContent {
            SettingsScreen(
                state,
                runtime.mobileagent.feature.settings.SettingsActions(
                    onSetDangerousMode = {
                        selected = it
                        state = state.copy(dangerousMode = it)
                    },
                ),
            )
        }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()

        composeRule.onNodeWithTag("settings.dangerous_mode.selector").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings.dangerous_mode.option.${DangerousMode.ENABLED_AUTONOMOUS.name}").performClick()
        composeRule.onNodeWithTag("settings.dangerous_mode.risk_dialog").assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(SettingsR.string.ui_enable_8eeb2a71)).performClick()
        assert(selected == DangerousMode.ENABLED_AUTONOMOUS.name)
        val expected = composeRule.activity.getString(
            SettingsR.string.sett_dangerous_mode_enabled_shell_state,
            composeRule.activity.getString(SettingsR.string.sett_root_shell_state_unavailable),
        )
        composeRule.onNodeWithText(expected).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun nonRootShellStateRequiresDangerousModeForBothPeerChannels() {
        val readyShizuku = AuthorityUiState(
            "SHIZUKU", userIntentEnabled = true, platformGrant = "GRANTED",
            availability = "READY", connection = "CONNECTED", configured = true,
        )
        var state by mutableStateOf(SettingsUiState(
            language = "zh-CN", selectedAuthority = "SHIZUKU",
            shizukuAuthority = readyShizuku,
            wiredAdbAuthority = readyShizuku.copy(authority = "WIRED_ADB"),
            dangerousModeBuildAllowed = true,
        ))
        composeRule.setContent { SettingsScreen(state) }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()
        for (channel in listOf("SHIZUKU", "WIRED_ADB")) {
            for (mode in listOf(DangerousMode.DISABLED, DangerousMode.ENABLED_AUTONOMOUS)) {
                composeRule.runOnIdle {
                    state = state.copy(selectedAuthority = channel, dangerousMode = mode.name)
                }
                val expected = composeRule.activity.getString(
                    if (mode == DangerousMode.DISABLED) SettingsR.string.sett_root_shell_state_unavailable
                    else SettingsR.string.sett_root_shell_state_available,
                )
                composeRule.onNodeWithTag("settings.dangerous_mode.shell_state")
                    .performScrollTo().assertTextContains(expected, substring = true)
            }
        }
    }

    @Test
    fun rootShellStateUsesOwnConsentIndependentlyOfAdbDangerousMode() {
        val readyRoot = AuthorityUiState(
            "ROOT_DIRECT", userIntentEnabled = true, platformGrant = "GRANTED",
            availability = "READY", connection = "CONNECTED", configured = true,
        )
        var state by mutableStateOf(SettingsUiState(
            language = "zh-CN", selectedAuthority = "ROOT_DIRECT",
            rootDirectAuthority = readyRoot,
            shizukuRootAuthority = readyRoot.copy(authority = "SHIZUKU_ROOT"),
            dangerousModeBuildAllowed = true,
        ))
        composeRule.setContent { SettingsScreen(state) }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()
        for (channel in listOf("ROOT_DIRECT", "SHIZUKU_ROOT")) {
            for (consented in listOf(false, true)) {
                for (mode in listOf(DangerousMode.DISABLED, DangerousMode.ENABLED_AUTONOMOUS)) {
                    composeRule.runOnIdle {
                        state = state.copy(
                            selectedAuthority = channel, dangerousMode = mode.name,
                            rootDirectAuthority = readyRoot.copy(rootShellConsentEnabled = consented),
                            shizukuRootAuthority = readyRoot.copy(
                                authority = "SHIZUKU_ROOT", rootShellConsentEnabled = consented,
                            ),
                        )
                    }
                    val expected = composeRule.activity.getString(
                        if (consented) SettingsR.string.sett_root_shell_state_available
                        else SettingsR.string.sett_root_shell_state_unavailable,
                    )
                    composeRule.onNodeWithTag("settings.dangerous_mode.shell_state")
                        .performScrollTo().assertTextContains(expected, substring = true)
                }
            }
        }
    }

    @Test
    fun buildDeniedStillAllowsClearingDurableDangerousMode() {
        var disabled = false
        composeRule.setContent {
            SettingsScreen(
                SettingsUiState(
                    language = "zh-CN",
                    dangerousMode = DangerousMode.DISABLED.name,
                    dangerousModeDurable = DangerousMode.ENABLED_AUTONOMOUS.name,
                    dangerousModeBuildAllowed = false,
                    dangerousModeBuildKnown = true,
                ),
                SettingsActions(onDisableDangerousMode = { disabled = true }),
            )
        }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()

        composeRule.onNodeWithTag("settings.dangerous_mode.durable_fail_closed")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings.dangerous_mode.selector")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.onNodeWithTag("settings.dangerous_mode.option.DISABLED")
            .assertIsEnabled()
            .performClick()
        assertTrue(disabled)
    }

    @Test
    fun replacingSavedTrustRequiresSecondRiskConfirmation() {
        var replaceExistingTrust: Boolean? = null
        composeRule.setContent {
            SettingsScreen(
                SettingsUiState(
                    language = "zh-CN",
                    wiredAdbAuthority = AuthorityUiState(
                        authority = "WIRED_ADB",
                        availability = "READY",
                        configured = true,
                        trust = "TRUSTED",
                    ),
                ),
                SettingsActions(onRequestWiredPairing = { replaceExistingTrust = it }),
            )
        }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()

        // Scroll the stable vertical provider container before entering its
        // horizontally scrollable action row.
        composeRule.onNodeWithTag("settings.authority.wired_adb").performScrollTo()
        composeRule.onNodeWithTag("settings.authority.wired_adb.primary").performClick()
        // The dialog's text body is an independently scrollable node. Assert
        // presence by title, then assert the fixed action slot is reachable
        // before confirming the replacement.
        composeRule.onNodeWithText(
            composeRule.activity.getString(SettingsR.string.ui_confirm_replacing_saved_trust_5229aa78),
        ).assertExists()
        composeRule.onNodeWithTag("settings.wired_adb.replace.confirm").assertIsDisplayed()
        composeRule.onNodeWithTag("settings.wired_adb.replace.confirm").performClick()
        assertTrue(replaceExistingTrust == true)
    }

    @Test
    fun foregroundPairingShowsInstructionsAndKeepsTokenHiddenUntilRevealed() {
        val token = "abcdef0123456789".repeat(4)
        var completed = false
        var cancelled = false
        composeRule.setContent {
            SettingsScreen(
                SettingsUiState(
                    language = "zh-CN",
                    wiredPairing = WiredPairingUiState(
                        hasToken = true,
                        expiresAtEpochMs = System.currentTimeMillis() + 60_000L,
                        remainingAttempts = 3,
                    ),
                ),
                SettingsActions(
                    onCompleteWiredPairing = { completed = true },
                    onCancelWiredPairing = { cancelled = true },
                    onWiredPairingToken = { token },
                ),
            )
        }
        composeRule.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()

        composeRule.onNodeWithTag("settings.wired_adb.pairing")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings.wired_adb.pairing.instructions")
            .assertIsDisplayed()
            .assertTextContains("等待手机完成配对", substring = true)
        composeRule.onNodeWithTag("settings.wired_adb.usb.instructions")
            .performScrollTo().assertIsDisplayed()
            .assertTextContains(
                composeRule.activity.getString(SettingsR.string.ui_connect_a_usb_data_cable_enable_4dc371d0),
                substring = true,
            )
            .assertTextContains("start-wired-adb.bat", substring = true)
        composeRule.onNodeWithTag("settings.wired_adb.pairing").performScrollTo()
        composeRule.onNodeWithText(
            composeRule.activity.getString(SettingsR.string.ui_the_token_is_hidden_reveal_it_3d16c03e),
        ).performScrollTo().assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText(token, useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty(),
        )
        composeRule.onNodeWithTag("settings.wired_adb.pairing.reveal").performClick()
        composeRule.onNodeWithTag("settings.wired_adb.pairing.token").assertIsDisplayed()
        composeRule.onNodeWithTag("settings.wired_adb.pairing.copy").assertIsEnabled()
        composeRule.onNodeWithTag("settings.wired_adb.pairing.complete").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("settings.wired_adb.pairing.cancel").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(completed)
        assertTrue(cancelled)
    }

    private fun assertNoText(text: String) {
        assertTrue(
            "Unexpected excluded settings row: $text",
            composeRule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
    }
}
