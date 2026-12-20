// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.then
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import runtime.mobileagent.feature.chat.ChatActions
import runtime.mobileagent.feature.chat.ChatScreen
import runtime.mobileagent.feature.chat.ChatSessionUi
import runtime.mobileagent.feature.chat.ChatToolApprovalUi
import runtime.mobileagent.feature.chat.ChatUiState
import runtime.mobileagent.feature.chat.ToolApprovalChoice
import runtime.mobileagent.feature.chat.ConversationScreen
import runtime.mobileagent.feature.chat.PhoneApprovalAction
import runtime.mobileagent.feature.chat.PhoneToolApproval

@RunWith(AndroidJUnit4::class)
class ChatToolApprovalDetailUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    @Test
    fun shellApprovalShowsStructuredDetailsAndKeepsFixedActions() {
        val choices = mutableListOf<ToolApprovalChoice>()
        compose.setContent {
            MaterialTheme {
                ChatScreen(
                    state = ChatUiState(
                        sessions = listOf(ChatSessionUi("session", "Tool confirmation")),
                        selectedSessionId = "session",
                        pendingTool = ChatToolApprovalUi(
                            id = "call-1",
                            name = "shell_exec",
                            summary = (1..80).joinToString("\n") { "additional bounded detail line $it" },
                            command = "cat /tmp/example.txt",
                            cwd = "/tmp",
                            authority = "SHIZUKU (revalidated at approval)",
                            dangerousMode = "ENABLED_CONFIRM_HIGH_RISK (revalidated at approval)",
                            highRisk = true,
                        ),
                        language = "en-US",
                    ),
                    actions = ChatActions(onToolApproval = { choices += it }),
                )
            }
        }

        val details = compose.onNodeWithTag("chat.approval.details", useUnmergedTree = true)
        details.assert(hasScrollAction())
        compose.onNodeWithText("cat /tmp/example.txt", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("/tmp", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("SHIZUKU (revalidated at approval)", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("ENABLED_CONFIRM_HIGH_RISK (revalidated at approval)", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("High risk: reconfirmation required", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        details.performTouchInput { swipeUp() }
        compose.onNodeWithTag("chat.approval.approve").assertIsDisplayed().performClick()
        compose.onNodeWithTag("chat.approval.reject").assertIsDisplayed().performClick()
        assertEquals(listOf(ToolApprovalChoice.APPROVE, ToolApprovalChoice.REJECT), choices)
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun phoneDetailsRemainReadableWithLargeTypeInAShortWindow() {
        val decisions = mutableListOf<ToolApprovalChoice>()
        val phone = PhoneToolApproval(PhoneApprovalAction.SCROLL_BACKWARD, 159, true,
            "synthetic arguments ".repeat(50), "Short instructions")
        val prompt = ChatToolApprovalUi("phone", "device_act", "tool", externalEffect = true, phone = phone)
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 190.dp)) then DeviceConfigurationOverride.FontScale(2f),
            ) {
                runtime.mobileagent.ui.AppLocalizedResources("en-US") {
                    MaterialTheme {
                        Box(Modifier.width(320.dp).height(190.dp)) {
                            ConversationScreen(ChatUiState(pendingTool = prompt, streaming = true),
                                ChatActions(onToolApproval = { decisions += it }), headerInShell = true)
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("chat.approval.phone.title", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("chat.approval.details", useUnmergedTree = true).assert(hasScrollAction())
        compose.onNodeWithTag("chat.approval.phone.verify", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("chat.approval.phone.effect", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("chat.approval.phone.arguments", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("chat.approval.phone.help").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("chat.approval.approve").assertIsDisplayed()
        compose.onNodeWithTag("chat.approval.reject").assertIsDisplayed().performClick()
        assertEquals(listOf(ToolApprovalChoice.REJECT), decisions)
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun shellApprovalActionsRemainReachableAtLargeFontAndImeLikeViewport() {
        val choices = mutableListOf<ToolApprovalChoice>()
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 260.dp)) then DeviceConfigurationOverride.FontScale(2f),
            ) {
                Box(Modifier.width(320.dp).height(260.dp)) {
                    MaterialTheme {
                        ChatScreen(
                            state = ChatUiState(
                                sessions = listOf(ChatSessionUi("session", "Tool confirmation")),
                                selectedSessionId = "session",
                                pendingTool = ChatToolApprovalUi(
                                    id = "call-1",
                                    name = "shell_exec",
                                    summary = (1..80).joinToString("\n") { "additional bounded detail line $it" },
                                    command = "cat /tmp/example.txt",
                                    cwd = "/tmp",
                                    authority = "SHIZUKU (revalidated at approval)",
                                    dangerousMode = "ENABLED_CONFIRM_HIGH_RISK (revalidated at approval)",
                                    highRisk = true,
                                ),
                                language = "en-US",
                            ),
                            actions = ChatActions(onToolApproval = { choices += it }),
                        )
                    }
                }
            }
        }

        val details = compose.onNodeWithTag("chat.approval.details", useUnmergedTree = true)
        details.assert(hasScrollAction())
        compose.onNodeWithText("cat /tmp/example.txt", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("/tmp", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("SHIZUKU (revalidated at approval)", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("ENABLED_CONFIRM_HIGH_RISK (revalidated at approval)", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("High risk: reconfirmation required", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("chat.approval.approve").assertIsDisplayed().performClick()
        compose.onNodeWithTag("chat.approval.reject").assertIsDisplayed().performClick()
        assertEquals(listOf(ToolApprovalChoice.APPROVE, ToolApprovalChoice.REJECT), choices)
    }
}
