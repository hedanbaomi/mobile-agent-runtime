// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.domain.CapabilityGrant
import runtime.mobileagent.domain.CapabilityId
import runtime.mobileagent.domain.GrantLifetime
import runtime.mobileagent.domain.WorkspaceBackendType
import runtime.mobileagent.domain.WorkspaceScope
import runtime.mobileagent.feature.agents.AgentEditorUi
import runtime.mobileagent.feature.agents.AgentGrantDraftUi
import runtime.mobileagent.feature.agents.AgentModelOptionUi
import runtime.mobileagent.feature.agents.AgentGrantUi
import runtime.mobileagent.feature.agents.AgentTestTags
import runtime.mobileagent.feature.agents.AgentTrustedSkillUi
import runtime.mobileagent.feature.agents.AgentWorkspaceUi
import runtime.mobileagent.feature.agents.AgentWorkspaceAccessPreset
import runtime.mobileagent.feature.agents.AgentWorkspaceGrantPresetUi
import runtime.mobileagent.feature.agents.AgentWorkspaceAccessUi
import runtime.mobileagent.feature.agents.AgentsActions
import runtime.mobileagent.feature.agents.AgentsScreen
import runtime.mobileagent.feature.agents.AgentsUiState
import runtime.mobileagent.feature.agents.R as AgentsR
import runtime.mobileagent.integration.WorkspaceAccessItem
import runtime.mobileagent.integration.WorkspaceAccessStatus
import runtime.mobileagent.skills.tooling.ToolErrorCode
import runtime.mobileagent.ui.workspaceToolErrorMessage
import runtime.mobileagent.ui.selectDurablyAuthorizedWorkspace

/** UI seam checks for the grant editor; these render no Application or repository internals. */
class AgentsGrantUiTest {
    @Test
    fun workspaceBrowserErrorsUseSafeActionableCopyWithoutRawCodes() {
        assertEquals(
            "文件太大，无法作为文本读取。",
            workspaceToolErrorMessage(ToolErrorCode.FILE_TOO_LARGE, chinese = true),
        )
        assertEquals(
            "目录内容已发生变化，请从第一页重新打开。",
            workspaceToolErrorMessage(ToolErrorCode.INVALID_CURSOR, chinese = true),
        )
        assertFalse(
            workspaceToolErrorMessage(ToolErrorCode.INTERNAL_ERROR, chinese = true)
                .contains(ToolErrorCode.INTERNAL_ERROR.name),
        )
    }

    @get:Rule
    val composeRule = createAndroidComposeRule<ComposeTestHostActivity>()

    @Test
    fun unavailableGrantPortFailsClosedInsteadOfSilentlySaving() {
        val failure = runCatching {
            AgentGrantPort.EMPTY.saveGrant(
                CapabilityGrant(
                    grantId = "grant.empty",
                    agentId = "agent.one",
                    capability = CapabilityId(CapabilityId.FILE_LIST),
                ),
            )
        }.exceptionOrNull()

        assertEquals("授权存储未就绪；请稍后重试。", failure?.message)
        assertNull(runCatching { AgentGrantPort.EMPTY.bindSnapshot(fixtureBinding()) }.getOrNull())
    }

    @Test
    fun contextFreeEditorRejectsTaskAndSessionBeforeAnyGrantPortWrite() {
        listOf(GrantLifetime.TASK, GrantLifetime.SESSION).forEach { lifetime ->
            val port = RecordingGrantPort()
            val editor = fixtureEditor().copy(
                grantDraft = AgentGrantDraftUi(lifetime = lifetime),
            )
            val failure = runCatching {
                saveAgentGrantDraft(
                    editor = editor,
                    agentId = "agent.one",
                    grantPort = port,
                    createdAt = "2026-08-30T00:00:00Z",
                )
            }.exceptionOrNull()

            assertEquals(AgentEditorIssue.GRANT_CONTEXT, (failure as AgentInputFailure).issue)
            assertEquals(0, port.policyReads)
            assertEquals(0, port.saveCalls)
        }
    }

    @Test
    fun contextFreeEditorPersistsOnlyOnceOrPersistentWithoutOwnerIdentity() {
        listOf(GrantLifetime.ONCE, GrantLifetime.PERSISTENT).forEach { lifetime ->
            val port = RecordingGrantPort()
            val persisted = saveAgentGrantDraft(
                editor = fixtureEditor().copy(grantDraft = AgentGrantDraftUi(lifetime = lifetime)),
                agentId = "agent.one",
                grantPort = port,
                createdAt = "2026-08-30T00:00:00Z",
            )

            assertEquals(lifetime, persisted.lifetime)
            assertNull(persisted.taskId)
            assertNull(persisted.sessionId)
            assertNull(persisted.pathScope)
            assertNull(persisted.packageHash)
            assertEquals(1, port.policyReads)
            assertEquals(1, port.saveCalls)
        }
    }

    @Test
    fun workspacePresetPersistsTheCompleteReadableToolSetInOneAction() {
        val port = RecordingGrantPort()
        val editor = fixtureEditor().copy(
            grants = emptyList(),
            workspaceGrantPreset = AgentWorkspaceGrantPresetUi(
                workspaceId = "workspace.one",
                access = AgentWorkspaceAccessPreset.READ_ONLY,
            ),
        )

        val persisted = saveAgentWorkspaceGrantPreset(
            editor = editor,
            agentId = "agent.one",
            grantPort = port,
            createdAt = "2026-08-31T00:00:00Z",
        )

        assertEquals(
            setOf(
                CapabilityId.WORKSPACE_ENUMERATE,
                CapabilityId.FILE_LIST,
                CapabilityId.FILE_STAT,
                CapabilityId.FILE_READ_TEXT,
            ),
            persisted.map { it.capability.value }.toSet(),
        )
        assertTrue(persisted.all { it.workspaceId == "workspace.one" })
        assertTrue(persisted.all { it.lifetime == GrantLifetime.PERSISTENT })
        assertEquals(4, port.saveCalls)
    }

    @Test
    fun readOnlyWorkspaceExplainsTheNextStepWhenLanguageChangesWithoutReplayingTheWrite() {
        val port = RecordingGrantPort()
        val editor = fixtureEditor().copy(
            chatModelId = "chat",
            modelOptions = listOf(AgentModelOptionUi("chat", "Example", "CHAT")),
            grants = emptyList(),
            workspaceGrantPreset = AgentWorkspaceGrantPresetUi("workspace.one", AgentWorkspaceAccessPreset.READ_WRITE),
        )
        var state by mutableStateOf(AgentsUiState(editor = editor, editorOpen = true))
        var language by mutableStateOf("en-US")
        var attempts = 0
        composeRule.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(language) {
                MaterialTheme {
                    AgentsScreen(
                        state = presentAgentEditor(state, language, CharacterCardImportState()),
                        actions = AgentsActions(onSave = {
                            attempts++
                            val failure = runCatching { saveAgentWorkspaceGrantPreset(editor, "agent.one", port) }.exceptionOrNull()
                            state = state.copy(error = (failure as AgentInputFailure).agentIssue(AgentEditorIssue.SAVE))
                        }),
                        renderEditorAsPage = true,
                    )
                }
            }
        }
        val english = "This workspace is read-only. Choose read-only tools or a writable workspace."
        val chinese = "此工作区只允许读取。请改选只读工具，或选择可写的工作区。"
        composeRule.onNodeWithTag(AgentTestTags.SAVE).performClick()
        composeRule.onNodeWithText(english).performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { language = "zh-CN" }
        composeRule.onNodeWithText(chinese).performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText(english).assertCountEquals(0)
        composeRule.onNodeWithTag(AgentTestTags.NAME).assertTextContains(editor.name)
        composeRule.onAllNodesWithText(AgentEditorIssue.WORKSPACE_READ_ONLY.code).assertCountEquals(0)
        composeRule.runOnIdle { state = state.copy(grantStoreError = AgentEditorIssue.GRANT_READ.code) }
        composeRule.onNodeWithText("读取授权失败。请重新打开智能体，查看现有权限。").performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { language = "en-US" }
        composeRule.onNodeWithText("Could not load permissions. Reopen the agent to check the current grants.")
            .performScrollTo().assertIsDisplayed()
        assertEquals(1, attempts)
        assertEquals(0, port.saveCalls)
    }

    @Test
    fun hiddenContextLimitCanBeCorrectedWithoutMarkingEveryFieldOrChangingMode() {
        val original = fixtureEditor()
        var editor by mutableStateOf(original.copy(
            contextPolicyDraft = original.contextPolicyDraft.copy(
                modelAwareCompaction = true, maxHistoryMessages = "0",
                maxHistoryTurns = "10001", maxModelRoundsPerSegment = "1",
            ),
        ))
        var language by mutableStateOf("en-US")
        composeRule.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(language) {
                MaterialTheme {
                    AgentsScreen(
                        state = AgentsUiState(editor = editor, editorOpen = true, language = language),
                        actions = AgentsActions(onEditorChange = { editor = it }),
                        renderEditorAsPage = true,
                    )
                }
            }
        }
        val english = "Set max history messages to a whole number from 1 to 50000."
        composeRule.onNodeWithText(english).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(AgentTestTags.CONTEXT_POLICY_ADVANCED).performScrollTo().performClick()
        val field = composeRule.onNodeWithTag(AgentTestTags.CONTEXT_POLICY_HISTORY_MESSAGES)
        field.performScrollTo().assertIsDisplayed().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        composeRule.onNodeWithTag(AgentTestTags.CONTEXT_POLICY_SOFT_LIMIT)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        composeRule.runOnIdle { language = "zh-CN" }
        val chinese = "最大历史消息数需为 1 到 50000 之间的整数。"
        composeRule.onNodeWithText(chinese, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        field.performScrollTo().performTextReplacement("3")
        field.performTextReplacement("30")
        field.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        val turns = composeRule.onNodeWithTag(AgentTestTags.CONTEXT_POLICY_HISTORY_TURNS)
        turns.performScrollTo().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        turns.performTextReplacement("9")
        val rounds = composeRule.onNodeWithTag(AgentTestTags.CONTEXT_POLICY_ROUNDS)
        rounds.performScrollTo().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        rounds.performTextReplacement("4")
        rounds.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        composeRule.onAllNodesWithText(chinese, useUnmergedTree = true).assertCountEquals(0)
        composeRule.runOnIdle {
            assertEquals("30", editor.contextPolicyDraft.maxHistoryMessages)
            assertEquals("9", editor.contextPolicyDraft.maxHistoryTurns)
            assertEquals("4", editor.contextPolicyDraft.maxModelRoundsPerSegment)
            assertTrue(editor.contextPolicyDraft.modelAwareCompaction)
            assertEquals(original.contextPolicyDraft.pythonModelRunTokens, editor.contextPolicyDraft.pythonModelRunTokens)
        }
    }

    @Test
    fun workspacePresetRejectsWriteAccessWhenProviderIsReadOnlyBeforeWriting() {
        val port = RecordingGrantPort()
        val editor = fixtureEditor().copy(
            grants = emptyList(),
            workspaceGrantPreset = AgentWorkspaceGrantPresetUi(
                workspaceId = "workspace.one",
                access = AgentWorkspaceAccessPreset.READ_WRITE,
            ),
        )

        val failure = runCatching {
            saveAgentWorkspaceGrantPreset(editor, "agent.one", port)
        }.exceptionOrNull()

        assertEquals(AgentEditorIssue.WORKSPACE_READ_ONLY, (failure as AgentInputFailure).issue)
        assertEquals(0, port.saveCalls)
    }

    @Test
    fun explicitSaveReackCreatesFreshGrantWithoutBroadeningOrExtendingIt() {
        val port = RecordingGrantPort().apply { policyVersion = 9L }
        val old = CapabilityGrant(
            grantId = "grant.stale-session",
            agentId = "agent.one",
            capability = CapabilityId(CapabilityId.FILE_WRITE_TEXT),
            workspaceId = "workspace.one",
            pathScope = "docs",
            lifetime = GrantLifetime.SESSION,
            policyVersion = 8L,
            createdAt = "2026-08-30T00:00:00Z",
            expiresAt = "2099-01-01T00:00:00Z",
            sessionId = "session.one",
        )
        port.storedGrants += old

        val saved = reauthorizeStaleAgentGrant(
            pending = AgentGrantUi(old, policyStale = true, enabled = true),
            agentId = "agent.one",
            grantPort = port,
            createdAt = "2026-09-30T00:00:00Z",
        )

        assertNotEquals(old.grantId, saved.grantId)
        assertEquals(9L, saved.policyVersion)
        assertEquals(old.capability, saved.capability)
        assertEquals(old.workspaceId, saved.workspaceId)
        assertEquals(old.pathScope, saved.pathScope)
        assertEquals(old.lifetime, saved.lifetime)
        assertEquals(old.sessionId, saved.sessionId)
        assertEquals(old.expiresAt, saved.expiresAt)
        assertFalse(saved.revoked)
        assertFalse(saved.consumed)
        assertTrue(port.storedGrants.single { it.grantId == old.grantId }.revoked)
        assertEquals(1, port.revokeCalls)
    }

    @Test
    fun reackRejectsRevokedConsumedExpiredOrUnselectedStaleGrantWithoutWrites() {
        val base = CapabilityGrant(
            grantId = "grant.stale",
            agentId = "agent.one",
            capability = CapabilityId(CapabilityId.FILE_READ_TEXT),
            policyVersion = 8L,
            createdAt = "2026-08-30T00:00:00Z",
        )
        val cases = listOf(
            AgentGrantUi(base.copy(revokedAt = "2026-09-01T00:00:00Z"), policyStale = true, enabled = true),
            AgentGrantUi(
                base.copy(lifetime = GrantLifetime.ONCE, consumedAt = "2026-09-01T00:00:00Z"),
                policyStale = true,
                enabled = true,
            ),
            AgentGrantUi(
                base.copy(expiresAt = "2000-01-01T00:00:00Z"),
                expired = true,
                policyStale = true,
                enabled = true,
            ),
            AgentGrantUi(base, policyStale = true, enabled = false),
        )

        cases.forEach { pending ->
            val port = RecordingGrantPort().apply {
                policyVersion = 9L
                storedGrants += pending.grant
            }
            assertTrue(runCatching {
                reauthorizeStaleAgentGrant(pending, "agent.one", port)
            }.isFailure)
            assertEquals(0, port.saveCalls)
            assertEquals(0, port.revokeCalls)
        }
    }

    @Test
    fun defaultWorkspaceSelectionDoesNotRequireManualAdvancedGrantDraft() {
        val noPersistentGrant = fixtureEditor().copy(defaultWorkspaceId = "workspace.one")
        validateAgentWorkspaceDefaultDraft(noPersistentGrant)
    }

    @Test
    fun workspaceDefaultSelectorIsSeparateFromQuickGrantAndCanBeCleared() {
        var editor by mutableStateOf(fixtureEditor())
        val selectedDefaults = mutableListOf<String?>()
        composeRule.setContent {
            MaterialTheme {
                AgentsScreen(
                    state = AgentsUiState(
                        selectedAgentId = "agent.one",
                        summary = editor,
                        editor = editor,
                        editorOpen = true,
                    ),
                    actions = AgentsActions(
                        onEditorChange = { editor = it },
                        onSetDefaultWorkspace = {
                            selectedDefaults += it
                            editor = editor.copy(defaultWorkspaceId = it)
                        },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_DEFAULT, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_DEFAULT_SELECTOR, useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("Documents（只读）", useUnmergedTree = true)
            .performClick()
        assertEquals("workspace.one", editor.defaultWorkspaceId)
        assertEquals(listOf("workspace.one"), selectedDefaults)
        composeRule.onNodeWithText("只读", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_DEFAULT_SELECTOR, useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("不设置默认（新会话不绑定）", useUnmergedTree = true)
            .performClick()
        assertNull(editor.defaultWorkspaceId)
        assertEquals(listOf("workspace.one", null), selectedDefaults)
        composeRule.onNodeWithText(
            composeRule.activity.getString(AgentsR.string.ui_advanced_permissions_e86be370),
            useUnmergedTree = true,
        )
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun grantEditorOffersSimpleWorkspacePresetBeforeAdvancedSingleGrantFlow() {
        var editor by mutableStateOf(fixtureEditor())
        composeRule.setContent {
            MaterialTheme {
                AgentsScreen(
                    state = AgentsUiState(
                        selectedAgentId = "agent.one",
                        summary = editor,
                        editor = editor,
                        editorOpen = true,
                    ),
                    actions = AgentsActions(onEditorChange = { editor = it }),
                )
            }
        }

        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_PRESET, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_PRESET_READ_ONLY, useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        assertEquals(AgentWorkspaceAccessPreset.READ_ONLY, editor.workspaceGrantPreset?.access)
        composeRule.onNodeWithText(
            composeRule.activity.getString(AgentsR.string.ui_start_a_new_conversation_with_this_a6054013),
            useUnmergedTree = true,
        )
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun grantEditorRemainsReachableOnSmallScreen() {
        var editor by mutableStateOf(fixtureEditor())
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 1.55f)) {
                Box(Modifier.width(320.dp).height(640.dp)) {
                    MaterialTheme {
                        AgentsScreen(
                            state = AgentsUiState(
                                selectedAgentId = "agent.one",
                                summary = editor,
                                editor = editor,
                                editorOpen = true,
                            ),
                            actions = AgentsActions(onEditorChange = { editor = it }),
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag(AgentTestTags.EDITOR, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag(AgentTestTags.GRANTS, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag(AgentTestTags.GRANT_ADD, useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        assertNotNull(editor.grantDraft)
        composeRule.onNodeWithTag(AgentTestTags.GRANT_SCOPE, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("${AgentTestTags.GRANT_LIFETIME}.once", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun shellGrantUsesHighRiskCopyAtLargeFontWithoutDevicePath() {
        val editor = fixtureEditor().copy(
            grantDraft = AgentGrantDraftUi(capability = CapabilityId(CapabilityId.SHELL_EXECUTE)),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 2f)) {
                MaterialTheme {
                    AgentsScreen(
                        state = AgentsUiState(
                            selectedAgentId = "agent.one",
                            summary = editor,
                            editor = editor,
                            editorOpen = true,
                        ),
                    )
                }
            }
        }

        composeRule.onNodeWithTag(AgentTestTags.GRANT_SHELL, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(
            composeRule.activity.getString(AgentsR.string.ui_use_a_workspace_relative_scope_never_ccc95195),
            useUnmergedTree = true,
        )
            .performScrollTo()
            .assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("content://", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("a".repeat(64), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun workspaceAccessCardExposesOnlySafeActionsAndKeepsFullDeviceExplicit() {
        var safChosen = false
        var privilegedChosen = false
        var fullDeviceEnabled = false
        val editor = fixtureEditor().copy(
            workspaceAccess = AgentWorkspaceAccessUi(
                selectedWorkspaceName = "Documents",
                selectedBackendLabel = "用户授权文件",
                availableWorkspaceCount = 2,
                canChooseSaf = true,
                canBrowsePrivileged = true,
                fullDeviceFilesEligible = true,
            ),
        )
        composeRule.setContent {
            Box(Modifier.width(320.dp).height(640.dp)) {
                MaterialTheme {
                    AgentsScreen(
                        state = AgentsUiState(
                            selectedAgentId = "agent.one",
                            summary = editor,
                            editor = editor,
                            editorOpen = true,
                        ),
                        actions = AgentsActions(
                            onChooseSafWorkspace = { safChosen = true },
                            onBrowsePrivilegedWorkspace = { privilegedChosen = true },
                            onToggleFullDeviceFiles = { fullDeviceEnabled = it },
                        ),
                    )
                }
            }
        }

        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_ACCESS, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_ACCESS_SAF, useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_ACCESS_PRIVILEGED, useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_ACCESS_FULL_DEVICE, useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        assertTrue(safChosen)
        assertTrue(privilegedChosen)
        assertTrue(fullDeviceEnabled)
        assertTrue(
            composeRule.onAllNodesWithText("content://", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun rootOnlyWorkspaceBindingDoesNotReportAMissingOrdinaryWorkspace() {
        val editor = fixtureEditor().copy(
            workspaces = listOf(
                AgentWorkspaceUi(
                    id = "workspace.root",
                    displayName = "/data/local/tmp",
                    backendType = WorkspaceBackendType.PRIVILEGED,
                    readable = true,
                    writable = false,
                    quotaBytes = null,
                    maxFileBytes = 1024,
                    enabled = true,
                    revision = 1,
                    isRoot = true,
                ),
            ),
        )
        composeRule.setContent {
            MaterialTheme {
                AgentsScreen(
                    state = AgentsUiState(
                        selectedAgentId = "agent.one",
                        summary = editor,
                        editor = editor,
                        editorOpen = true,
                    ),
                )
            }
        }

        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_PRESET, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        assertTrue(
            "A Root-only Agent must not be reported as having no workspace at all",
            composeRule.onAllNodesWithText(
                composeRule.activity.getString(AgentsR.string.ui_no_workspace_is_available_choose_a_67498e4c),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().isEmpty(),
        )
        composeRule.onNodeWithText(
            composeRule.activity.getString(AgentsR.string.root_workspace_only, "/data/local/tmp"),
            useUnmergedTree = true,
        )
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun privilegedEntryNamesRootDirectoryAttachWhenARootChannelIsSelected() {
        val editor = fixtureEditor().copy(
            workspaceAccess = AgentWorkspaceAccessUi(
                canChooseSaf = true,
                canBrowsePrivileged = true,
                privilegedEntryIsRoot = true,
            ),
        )
        composeRule.setContent {
            MaterialTheme {
                AgentsScreen(
                    state = AgentsUiState(
                        selectedAgentId = "agent.one",
                        summary = editor,
                        editor = editor,
                        editorOpen = true,
                    ),
                )
            }
        }

        composeRule.onNodeWithText(composeRule.activity.getString(AgentsR.string.root_workspace_attach), useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun failedRootDirectoryAttachKeepsTheDraftUntilSuccessfulAttachment() {
        var enabled by mutableStateOf(true)
        var resetKey by mutableStateOf<String?>(null)
        var submitted = ""
        composeRule.setContent {
            MaterialTheme {
                runtime.mobileagent.feature.agents.RootDirectorySelectionCard(
                    enabled = enabled, chinese = false, draftResetKey = resetKey,
                    onConfirm = { path, _, _, _ -> submitted = path; enabled = false },
                )
            }
        }
        val path = "/data/user/0/example"
        composeRule.onNode(hasSetTextAction()).performTextInput(path)
        composeRule.onNodeWithText(composeRule.activity.getString(AgentsR.string.root_workspace_confirm)).performClick()
        composeRule.runOnIdle { assertEquals(path, submitted); enabled = true }
        composeRule.onNode(hasSetTextAction()).assertTextContains(path)
        composeRule.runOnIdle { resetKey = "attached-workspace" }
        assertTrue(composeRule.onAllNodesWithText(path).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun fullDeviceAuthorizationRemainsVisibleAndRevocableWhileAuthorityIsOffline() {
        var requested: Boolean? = null
        val editor = fixtureEditor().copy(
            workspaceAccess = AgentWorkspaceAccessUi(
                selectedWorkspaceName = "Documents",
                selectedBackendLabel = "ADB 级目录",
                availableWorkspaceCount = 2,
                canChooseSaf = true,
                canBrowsePrivileged = false,
                fullDeviceFilesEnabled = true,
                fullDeviceFilesEligible = false,
                status = "完整设备访问授权已保留；当前连接不可用，连接恢复后继续生效。",
            ),
        )
        composeRule.setContent {
            MaterialTheme {
                AgentsScreen(
                    state = AgentsUiState(
                        selectedAgentId = "agent.one",
                        summary = editor,
                        editor = editor,
                        editorOpen = true,
                    ),
                    actions = AgentsActions(onToggleFullDeviceFiles = { requested = it }),
                )
            }
        }

        composeRule.onNodeWithText("完整设备访问授权已保留；当前连接不可用，连接恢复后继续生效。")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag(AgentTestTags.WORKSPACE_ACCESS_FULL_DEVICE, useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        assertEquals(false, requested)
    }

    @Test
    fun disconnectedAdbWorkspaceRemainsSelectedFromDurableAuthorization() {
        val offlineWorkspace = WorkspaceAccessItem(
            workspaceId = "workspace.offline",
            displayName = "ADB 目录",
            backendType = WorkspaceBackendType.PRIVILEGED,
            scope = WorkspaceScope.SELECTED_DIRECTORY,
            readable = false,
            writable = false,
            status = WorkspaceAccessStatus.UNAVAILABLE,
            durablyAuthorized = true,
            grantedCapabilities = setOf(CapabilityId(CapabilityId.FILE_READ_TEXT)),
            grantRevision = 7L,
        )

        assertEquals(
            offlineWorkspace,
            selectDurablyAuthorizedWorkspace(
                listOf(offlineWorkspace),
                WorkspaceScope.SELECTED_DIRECTORY,
            ),
        )
    }

    @Test
    fun staleScopedLifetimeDraftShowsContextErrorAndNoScopedLifetimeControls() {
        val editor = fixtureEditor().copy(
            grantDraft = AgentGrantDraftUi(lifetime = GrantLifetime.SESSION),
        )
        composeRule.setContent {
            MaterialTheme {
                AgentsScreen(
                    state = AgentsUiState(
                        selectedAgentId = "agent.one",
                        summary = editor,
                        editor = editor,
                        editorOpen = true,
                    ),
                )
            }
        }

        composeRule.onNodeWithTag(AgentTestTags.GRANT_LIFETIME_CONTEXT, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithTag("${AgentTestTags.GRANT_LIFETIME}.task", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        assertTrue(
            composeRule.onAllNodesWithTag("${AgentTestTags.GRANT_LIFETIME}.session", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        composeRule.onNodeWithTag("${AgentTestTags.GRANT_LIFETIME}.once", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("${AgentTestTags.GRANT_LIFETIME}.persistent", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    private class RecordingGrantPort : AgentGrantPort {
        override val available = true
        var policyReads = 0
        var saveCalls = 0
        var revokeCalls = 0
        var policyVersion = 9L
        val storedGrants = mutableListOf<CapabilityGrant>()

        override fun currentPolicyVersion(): Long {
            policyReads += 1
            return policyVersion
        }

        override fun listGrants(agentId: String, includeRevoked: Boolean): List<CapabilityGrant> =
            storedGrants.filter { it.agentId == agentId && (includeRevoked || !it.revoked) }

        override fun saveGrant(grant: CapabilityGrant): CapabilityGrant {
            saveCalls += 1
            storedGrants += grant
            return grant
        }

        override fun revokeGrant(grantId: String, expectedRevision: Long): CapabilityGrant {
            revokeCalls += 1
            val current = storedGrants.first { it.grantId == grantId }
            check(current.revision == expectedRevision)
            val revoked = current.copy(revokedAt = "2026-09-30T00:00:00Z", revision = current.revision + 1L)
            storedGrants[storedGrants.indexOf(current)] = revoked
            return revoked
        }
    }

    private fun fixtureEditor(): AgentEditorUi {
        val grant = CapabilityGrant(
            grantId = "grant.one",
            agentId = "agent.one",
            capability = CapabilityId(CapabilityId.FILE_READ_TEXT),
            workspaceId = "workspace.one",
            pathScope = "docs",
            // Existing scoped grants need their concrete runtime owner even when merely displayed.
            lifetime = GrantLifetime.SESSION,
            sessionId = "session.one",
            policyVersion = 4,
            createdAt = "2026-08-30T00:00:00Z",
        )
        return AgentEditorUi(
            id = "agent.one",
            name = "Review agent",
            prompt = "Use the selected workspace.",
            grants = listOf(AgentGrantUi(grant, workspaceName = "Documents")),
            trustedSkills = listOf(
                AgentTrustedSkillUi(
                    installId = "skill.one",
                    packageHash = "a".repeat(64),
                    name = "Trusted Skill",
                    enabled = true,
                    trusted = true,
                    capabilities = setOf(CapabilityId.FILE_READ_TEXT),
                    grantRevision = 2,
                ),
            ),
            workspaces = listOf(
                AgentWorkspaceUi(
                    id = "workspace.one",
                    displayName = "Documents",
                    backendType = WorkspaceBackendType.INTERNAL,
                    readable = true,
                    writable = false,
                    quotaBytes = 1024,
                    maxFileBytes = 1024,
                    enabled = true,
                    revision = 1,
                ),
            ),
        )
    }

    private fun fixtureBinding() = runtime.mobileagent.domain.SnapshotGrantBinding(
        snapshotId = "snapshot.one",
        grantId = "grant.empty",
        capability = CapabilityId(CapabilityId.FILE_LIST),
    )
}
