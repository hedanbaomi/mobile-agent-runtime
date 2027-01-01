// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import runtime.mobileagent.feature.providers.ConnectionCheckUi
import runtime.mobileagent.feature.providers.ProbeOperation
import runtime.mobileagent.feature.providers.ProbePhase
import runtime.mobileagent.feature.providers.ProbeCheckUi
import runtime.mobileagent.feature.providers.ProviderCardUi
import runtime.mobileagent.feature.providers.ProviderModelUi
import runtime.mobileagent.feature.providers.ProviderProbeUiState
import runtime.mobileagent.feature.providers.ProvidersActions
import runtime.mobileagent.feature.providers.ProvidersScreen
import runtime.mobileagent.feature.providers.ProvidersUiState
import runtime.mobileagent.feature.providers.ProviderDraft
import runtime.mobileagent.provider.CapabilityCheck
import runtime.mobileagent.provider.CapabilityCheckStatus

/**
 * Provider UI regression tests use only typed state.  They intentionally do
 * not construct a ViewModel or contact a real service provider.
 */
@RunWith(AndroidJUnit4::class)
class ProvidersTypedUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    @Test fun providerDeleteRequiresVerifiedReferencesAndNeverFollowsASelectionChange() {
        val initial = state(ProviderProbeUiState())
        val first = initial.providers.single().copy(modelCount = 0)
        val second = first.copy(id = "other")
        val current = mutableStateOf(initial.copy(
            providers = listOf(first, second), models = emptyList(), language = "en-US",
        ))
        val removed = mutableListOf<String>()
        var previews = 0
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(current.value.language) {
                MaterialTheme {
                    ProvidersScreen(current.value, ProvidersActions(
                        onDelete = { removed += it },
                        onRefreshDeletePreview = {
                            previews++
                            current.value = current.value.copy(deletePreviewReady = false)
                        },
                    ))
                }
            }
        }
        fun request() {
            compose.onNodeWithTag("provider.overflow").performScrollTo().performClick()
            compose.onNodeWithTag("provider.overflow.delete").performClick()
        }
        request()
        compose.onNodeWithTag("provider.delete.refresh").assertIsDisplayed()
        compose.onNodeWithTag("provider.delete.confirm").assertDoesNotExist()
        compose.runOnIdle {
            current.value = current.value.copy(deletePreviewReady = true, deleteSnapshotCount = 1)
        }
        compose.onNodeWithText("Conversation snapshots 1", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("provider.delete.confirm").assertDoesNotExist()
        compose.onNodeWithTag("provider.delete.cancel").performClick()
        request()
        compose.onNodeWithTag("provider.delete.confirm").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(2, previews)
            current.value = current.value.copy(deleteSnapshotCount = 0, deletePreviewReady = true)
        }
        compose.onNodeWithTag("provider.delete.confirm").assertIsDisplayed()
        compose.runOnIdle { current.value = current.value.copy(selectedProviderId = second.id) }
        compose.onNodeWithTag("provider.delete.confirm").assertDoesNotExist()
        compose.runOnIdle { assertTrue(removed.isEmpty()) }
        request()
        compose.onNodeWithTag("provider.delete.confirm").assertDoesNotExist()
        compose.runOnIdle { current.value = current.value.copy(deletePreviewReady = true) }
        compose.onNodeWithTag("provider.delete.confirm").performClick()
        compose.runOnIdle { assertEquals(listOf(second.id), removed) }
    }

    @Test fun modelDeleteNamesTheModelAndClosesWhenTheSameIdChanges() {
        val current = mutableStateOf(state(ProviderProbeUiState()))
        val removed = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                ProvidersScreen(current.value, ProvidersActions(onDeleteModel = { removed += it }))
            }
        }
        fun request() {
            compose.onNodeWithTag("provider.model.overflow.model").performScrollTo().performClick()
            compose.onNodeWithTag("provider.model.delete.model").performClick()
        }
        request()
        compose.onNodeWithTag("provider.delete.model").assertIsDisplayed()
        compose.runOnIdle {
            current.value = current.value.copy(models = listOf(current.value.models.single().copy(revision = 2)))
        }
        compose.onNodeWithTag("provider.delete.confirm").assertDoesNotExist()
        compose.runOnIdle { assertTrue(removed.isEmpty()) }
        request()
        compose.onNodeWithTag("provider.delete.confirm").performClick()
        compose.runOnIdle { assertEquals(listOf("model"), removed) }
    }

    @Test
    fun invalidVertexPlaceholderAndPastedAuthorizationBlockSaveUntilFixed() {
        val form = mutableStateOf(ProviderDraft(
            name = "Vertex", apiFormat = "GOOGLE_VERTEX_EXPRESS",
            baseUrl = "https://example.invalid/v1/projects/PROJECT_ID/locations/global/publishers/google",
            apiKey = "NOT_A_REAL_KEY",
        ))
        compose.setContent {
            MaterialTheme {
                ProvidersScreen(state = state(ProviderProbeUiState()).copy(editorOpen = true, draft = form.value),
                    actions = ProvidersActions(onDraftChange = { form.value = it }))
            }
        }
        val save = compose.onNodeWithTag("provider.save")
        save.assertIsNotEnabled()
        compose.onNodeWithTag("provider.baseUrl").performScrollTo()
            .performTextReplacement("https://example.invalid/v1/publishers/google")
        compose.runOnIdle { assertTrue(form.value.apiKey.isEmpty()) }
        save.assertIsNotEnabled()
        val key = compose.onNodeWithTag("provider.credential").performScrollTo()
        key.performTextReplacement("Bearer NOT_A_REAL_KEY")
        save.assertIsNotEnabled()
        key.performTextReplacement("NOT-A-REAL.TOKEN_+=/")
        save.assertIsEnabled()
    }

    @Test
    fun googleFormatsFillOfficialEndpointsAndExplainOAuthInBothLanguages() {
        val uiState = mutableStateOf(state(ProviderProbeUiState()).copy(editorOpen = true, language = "en-US",
            draft = ProviderDraft(name = "Google")))
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(uiState.value.language) {
                MaterialTheme { ProvidersScreen(state = uiState.value,
                    actions = ProvidersActions(onDraftChange = { uiState.value = uiState.value.copy(draft = it) })) }
            }
        }
        val studio = "GOOGLE_AI_STUDIO" to "https://generativelanguage.googleapis.com/v1beta"
        val express = "GOOGLE_VERTEX_EXPRESS" to "https://aiplatform.googleapis.com/v1/publishers/google"
        for ((format, base) in listOf(studio, express, studio, express)) {
            compose.runOnIdle {
                uiState.value = uiState.value.copy(draft = uiState.value.draft.copy(apiKey = "synthetic-unsaved-key"))
            }
            compose.onNodeWithTag("provider.apiFormat").performScrollTo().performClick()
            compose.onNodeWithTag("provider.apiFormat.$format").performClick()
            compose.runOnIdle {
                assertEquals(format, uiState.value.draft.apiFormat)
                assertEquals(base, uiState.value.draft.baseUrl)
                assertEquals("", uiState.value.draft.apiKey)
            }
        }
        compose.onNodeWithText("No project ID is required", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("API key", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { uiState.value = uiState.value.copy(language = "zh-CN") }
        compose.onNodeWithText("无需填写项目 ID", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("API 密钥", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        val custom = ProviderDraft(
            name = "Google",
            apiFormat = express.first,
            baseUrl = "https://aiplatform.googleapis.com/v1/projects/fixture/locations/global/publishers/google",
            apiKey = "synthetic-express-key",
            modelId = "google/gemini-fixture",
        )
        compose.runOnIdle { uiState.value = uiState.value.copy(draft = custom) }
        compose.onNodeWithTag("provider.apiFormat").performScrollTo().performClick()
        compose.onNodeWithTag("provider.apiFormat.GOOGLE_VERTEX_EXPRESS").performClick()
        compose.runOnIdle { assertEquals(custom, uiState.value.draft) }
        compose.runOnIdle { uiState.value = uiState.value.copy(draft = uiState.value.draft.copy(baseUrl = "https://custom.example.invalid/v1beta")) }
        compose.onNodeWithTag("provider.apiFormat").performScrollTo().performClick()
        compose.onNodeWithTag("provider.apiFormat.GOOGLE_AI_STUDIO").performClick()
        compose.runOnIdle {
            assertEquals("https://custom.example.invalid/v1beta", uiState.value.draft.baseUrl)
            assertEquals("", uiState.value.draft.apiKey)
        }
    }

    @Test
    fun httpEditorExplainsPlaintextCredentialsInBothLanguages() {
        val uiState = mutableStateOf(state(ProviderProbeUiState()).copy(editorOpen = true, language = "zh-CN",
            draft = ProviderDraft(name = "Proxy", baseUrl = "http://192.168.1.20:8080/v1")))
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(uiState.value.language) {
                MaterialTheme { ProvidersScreen(state = uiState.value) }
            }
        }
        compose.onNodeWithText("HTTP 会以明文传输 API Key 和内容。请使用可信反代与网络；可用时优先选择 HTTPS。", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        compose.runOnIdle { uiState.value = uiState.value.copy(language = "en-US") }
        compose.onNodeWithText("HTTP sends the API key and content without encryption. Use a trusted proxy and network; prefer HTTPS when available.", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
    }

    @Test
    fun outputOnlyDifferencesMatchCardsAndDispatchTheChosenProfileAcrossReordering() {
        val small = ProviderModelUi("a", "same", capabilities = setOf("stream"), outputLimit = 16)
        val large = small.copy(id = "z", outputLimit = 128)
        val ui = mutableStateOf(state(ProviderProbeUiState()).copy(
            models = listOf(large, small), language = "en-US",
        ))
        val calls = mutableListOf<String>()
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(ui.value.language) {
                MaterialTheme {
                    ProvidersScreen(ui.value, ProvidersActions(
                        onProbe = { calls.add("probe:$it") },
                        onTestConnection = { calls.add("connection:$it") },
                    ))
                }
            }
        }
        fun text(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode()
            .config[SemanticsProperties.Text].map { it.text }
        val first = text("provider.model.a.configuration").single()
        val second = text("provider.model.z.configuration").single()
        assertEquals("Configuration 1", first)
        assertEquals("Configuration 2", second)

        compose.onNodeWithTag("provider.capabilityProbe").performScrollTo().performClick()
        assertTrue("$first · Chat · output manual 16" in text("provider.check.model.a"))
        assertTrue("$second · Chat · output manual 128" in text("provider.check.model.z"))
        compose.onNodeWithTag("provider.check.model.a").performScrollTo().performClick()
        compose.runOnIdle { ui.value = ui.value.copy(models = listOf(small, large)) }
        assertTrue("$first · Chat · output manual 16" in text("provider.check.model.a"))
        compose.onNodeWithTag("provider.check.confirm").performClick()
        assertEquals(second, text("provider.model.z.configuration").single())
        compose.onNodeWithTag("provider.testConnection").performScrollTo().performClick()
        assertTrue("$second · Chat · output manual 128" in text("provider.check.model.z"))
        compose.onNodeWithTag("provider.check.model.z").performScrollTo().performClick()
        compose.onNodeWithTag("provider.check.confirm").performClick()
        compose.runOnIdle { assertEquals(listOf("probe:a", "connection:z"), calls) }
    }

    @Test
    fun sameNameChecksDescribeScopeAndRequireReselectionAfterCapabilityChanges() {
        val basic = ProviderModelUi("private-a", "repeated-name", capabilities = setOf("stream", "opaque-flag"))
        val full = basic.copy(id = "private-b", capabilities = setOf("stream", "tools", "image"))
        val twin = basic.copy(id = "private-c")
        val ui = mutableStateOf(state(ProviderProbeUiState()).copy(
            models = listOf(basic, full, twin), language = "en-US",
        ))
        val calls = mutableListOf<String>()
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(ui.value.language) {
                MaterialTheme { ProvidersScreen(ui.value, ProvidersActions(onProbe = { calls.add(it) })) }
            }
        }
        fun row(model: ProviderModelUi) = compose.onNodeWithTag("provider.check.model.${model.id}")
        fun labels(model: ProviderModelUi) =
            row(model).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

        compose.onNodeWithTag("provider.capabilityProbe").performScrollTo().performClick()
        val confirm = compose.onNodeWithTag("provider.check.confirm")
        confirm.assertIsNotEnabled()
        val first = labels(basic)
        assertTrue("Possible checks: Metadata, Streaming" in first)
        assertTrue("Possible checks: Metadata, Streaming, Tools, Images" in labels(full))
        assertTrue(first != labels(twin))
        assertTrue(first.none { it.contains("private-") || it.contains("opaque-flag") })
        row(full).performScrollTo().performClick()
        compose.runOnIdle { ui.value = ui.value.copy(models = listOf(twin, full, basic)) }
        assertEquals(first, labels(basic))
        confirm.assertIsEnabled()
        val edited = full.copy(capabilities = setOf("stream", "image"))
        compose.runOnIdle { ui.value = ui.value.copy(models = listOf(twin, edited, basic)) }
        confirm.assertIsNotEnabled()
        assertTrue(calls.isEmpty())
        row(edited).performScrollTo().performClick()
        confirm.performClick()
        compose.runOnIdle { assertEquals(listOf(edited.id), calls) }

        compose.runOnIdle { ui.value = ui.value.copy(language = "zh-CN") }
        compose.onNodeWithTag("provider.testConnection").performScrollTo().performClick()
        assertTrue("已配置能力：流式输出、图片输入" in labels(edited))
        compose.onNodeWithTag("provider.check.cancel").performClick()
    }

    @Test
    fun multiModelChecksRequireTheDisplayedTargetEvenWhenTheListChanges() {
        val alpha = ProviderModelUi("a", "alpha")
        val zeta = ProviderModelUi("z", "zeta")
        val ui = mutableStateOf(state(ProviderProbeUiState()).copy(models = listOf(alpha, zeta)))
        val calls = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                ProvidersScreen(
                    state = ui.value,
                    actions = ProvidersActions(
                        onTestConnection = { calls.add("connection:$it") },
                        onProbe = { calls.add("capability:$it") },
                    ),
                )
            }
        }
        val confirm = compose.onNodeWithTag("provider.check.confirm")
        compose.onNodeWithTag("provider.testConnection").performScrollTo().performClick()
        confirm.assert(isNotEnabled())
        compose.onNodeWithTag("provider.check.model.z").performScrollTo().performClick()
        compose.runOnIdle { ui.value = ui.value.copy(models = listOf(zeta, alpha)) }
        confirm.assert(isEnabled()).performClick()
        compose.runOnIdle { assertEquals(listOf("connection:z"), calls) }

        compose.onNodeWithTag("provider.capabilityProbe").performScrollTo().performClick()
        confirm.assert(isNotEnabled())
        compose.onNodeWithTag("provider.check.model.z").performScrollTo().performClick()
        compose.runOnIdle { ui.value = ui.value.copy(models = listOf(alpha)) }
        confirm.assert(isNotEnabled())
        compose.onNodeWithTag("provider.check.model.a").performScrollTo().performClick()
        confirm.assert(isEnabled()).performClick()
        compose.runOnIdle { assertEquals(listOf("connection:z", "capability:a"), calls) }

        compose.onNodeWithTag("provider.testConnection").performScrollTo().performClick()
        compose.onNodeWithTag("provider.check.target").assertExists()
        compose.runOnIdle {
            val newProvider = ui.value.providers.single().copy(baseUrl = "https://other.invalid")
            ui.value = ui.value.copy(providers = listOf(newProvider))
        }
        confirm.assertDoesNotExist()
        compose.runOnIdle { assertEquals(2, calls.size) }
    }

    @Test
    fun successfulConnectionRendersSuccessWithoutFailureCopy() {
        val uiState = state(
            probe = ProviderProbeUiState(
                phase = ProbePhase.SUCCESS,
                operation = ProbeOperation.CONNECTION,
                connection = ConnectionCheckUi(
                    success = true,
                    latencyMs = 842,
                ),
            ),
        )
        compose.setContent {
            // The production shell resolves string resources against the ProvidersUiState
            // language; a direct ProvidersScreen call must keep the same contract.
            runtime.mobileagent.ui.AppLocalizedResources(uiState.language) {
                MaterialTheme {
                    ProvidersScreen(
                        state = uiState,
                    )
                }
            }
        }

        compose.onNodeWithText("连接成功", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("模型响应正常 · 842 ms", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(
            compose.onAllNodesWithText("连接失败", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    fun partialCapabilityKeepsConnectionSuccessAndRendersTypedSubcheck() {
        val uiState = state(
            probe = ProviderProbeUiState(
                phase = ProbePhase.PARTIAL,
                operation = ProbeOperation.CAPABILITY,
                connection = ConnectionCheckUi(success = true, latencyMs = 12),
                checks = listOf(
                    ProbeCheckUi(CapabilityCheck.METADATA, CapabilityCheckStatus.VERIFIED),
                    ProbeCheckUi(CapabilityCheck.STREAM, CapabilityCheckStatus.VERIFIED),
                    ProbeCheckUi(CapabilityCheck.TOOLS, CapabilityCheckStatus.UNSUPPORTED, 404),
                    ProbeCheckUi(CapabilityCheck.IMAGE, CapabilityCheckStatus.NOT_DECLARED),
                ),
                charged = true,
            ),
        )
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(uiState.language) {
                MaterialTheme {
                    ProvidersScreen(
                        state = uiState,
                    )
                }
            }
        }

        compose.onNodeWithText("部分能力已确认", useUnmergedTree = true).assertIsDisplayed()
        // The independent ConnectionCheckUi remains visible while the
        // capability operation reports a partial result.
        compose.onAllNodesWithText("连接成功", useUnmergedTree = true)
            .fetchSemanticsNodes()
            .also { assertEquals(1, it.size) }
        compose.onNodeWithText("工具调用：不支持", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("本次检查可能产生服务商费用。", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(
            compose.onAllNodesWithText("连接失败", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    fun existingModelsKeepTheAddActionAndUseReadableRoleAndCapabilityLabels() {
        val ui = state(ProviderProbeUiState()).copy(
            language = "zh-CN", models = listOf(
                ProviderModelUi("existing", "first", capabilities = setOf("stream", "tools", "custom")),
            ),
        )
        var editing: String? = null
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(ui.language) {
                MaterialTheme {
                    Box(Modifier.width(320.dp).height(640.dp)) {
                        ProvidersScreen(ui, ProvidersActions(
                            onOpenEditor = { editing = it },
                            onProbe = { error("Unexpected probe") },
                            onTestConnection = { error("Unexpected test") },
                            onSave = { error("Unexpected save") },
                        ))
                    }
                }
            }
        }
        compose.onNodeWithText("角色：对话").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("已选能力：custom、流式输出、工具调用").assertExists()
        compose.onNodeWithTag("provider.addModel").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("provider", editing) }
    }

    @Test
    fun failedCheckShowsLocalAdviceAndOnlyOpensTheCheckedModelOnRequest() {
        val failed = ProviderProbeUiState(
            phase = ProbePhase.FAILURE, operation = ProbeOperation.CONNECTION,
            providerId = "provider", modelId = "second",
            connection = ConnectionCheckUi(
                success = false, error = runtime.mobileagent.provider.ProviderConnectionErrorCode.AUTH_FAILED,
                httpStatus = 401,
            ),
        )
        val ui = mutableStateOf(state(failed).copy(
            models = listOf(ProviderModelUi("first", "one"), ProviderModelUi("second", "two")),
            language = "en-US",
        ))
        val events = mutableListOf<String>()
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(ui.value.language) {
                MaterialTheme {
                    ProvidersScreen(ui.value, ProvidersActions(
                        onCloseProbe = { events += "close" },
                        onEditModel = { events += "edit-$it" },
                        onTestConnection = { error("Unexpected test") },
                        onProbe = { error("Unexpected probe") },
                    ))
                }
            }
        }
        val help = compose.onNodeWithTag("provider.check.help")
        help.performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Paste just the key", substring = true).assertExists()
        compose.runOnIdle {
            assertTrue(events.isEmpty())
            ui.value = ui.value.copy(language = "zh-CN")
        }
        compose.onNodeWithText("只粘贴密钥本身", substring = true).assertExists()
        compose.onNodeWithTag("provider.check.edit").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf("close", "edit-second"), events)
            ui.value = ui.value.copy(models = emptyList())
        }
        compose.onNodeWithTag("provider.check.edit").assertDoesNotExist()
        compose.runOnIdle { ui.value = ui.value.copy(probe = failed.copy(phase = ProbePhase.SUCCESS)) }
        help.assertDoesNotExist()
    }

    @Test
    fun generation404OffersModelEditingWhileOptionalDirectory404ShowsCatalogAdvice() {
        val probe = ProviderProbeUiState(
            phase = ProbePhase.FAILURE, operation = ProbeOperation.CAPABILITY,
            providerId = "provider", modelId = "model",
            error = runtime.mobileagent.provider.ProviderConnectionErrorCode.MODEL_NOT_FOUND,
            checks = listOf(
                ProbeCheckUi(CapabilityCheck.METADATA, CapabilityCheckStatus.UNSUPPORTED, 404),
                ProbeCheckUi(CapabilityCheck.STREAM, CapabilityCheckStatus.NOT_RUN),
            ),
        )
        val ui = mutableStateOf(state(probe).copy(language = "en-US"))
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(ui.value.language) {
                MaterialTheme { ProvidersScreen(ui.value, ProvidersActions()) }
            }
        }
        compose.onNodeWithText("Copy the exact model ID", substring = true).assertExists()
        compose.onNodeWithTag("provider.check.edit").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { ui.value = ui.value.copy(language = "zh-CN") }
        compose.onNodeWithText("复制完整的模型 ID", substring = true).assertExists()
        compose.onNodeWithTag("provider.check.edit").assertExists()
        compose.runOnIdle {
            ui.value = ui.value.copy(probe = probe.copy(
                phase = ProbePhase.PARTIAL, error = null,
                checks = listOf(
                    ProbeCheckUi(CapabilityCheck.METADATA, CapabilityCheckStatus.UNSUPPORTED, 404),
                    ProbeCheckUi(CapabilityCheck.STREAM, CapabilityCheckStatus.VERIFIED),
                ),
            ))
        }
        compose.onNodeWithText("模型目录", substring = true).assertExists()
        compose.onNodeWithTag("provider.check.edit").assertDoesNotExist()
    }

    @Test
    fun partialRateLimitShowsQuotaAdviceWithoutSuggestingModelChanges() {
        val probe = ProviderProbeUiState(
            phase = ProbePhase.PARTIAL, operation = ProbeOperation.CAPABILITY,
            providerId = "provider", modelId = "model",
            connection = ConnectionCheckUi(success = true, latencyMs = 12),
            error = runtime.mobileagent.provider.ProviderConnectionErrorCode.RATE_LIMITED,
            checks = listOf(
                ProbeCheckUi(CapabilityCheck.STREAM, CapabilityCheckStatus.VERIFIED, 200),
                ProbeCheckUi(CapabilityCheck.TOOLS, CapabilityCheckStatus.FAILED, 429),
            ),
            charged = true,
        )
        val locale = mutableStateOf("zh-CN")
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(locale.value) {
                MaterialTheme { ProvidersScreen(state(probe).copy(language = locale.value), ProvidersActions()) }
            }
        }
        compose.onNodeWithText("请求频率限制", substring = true).assertExists()
        compose.onNodeWithText("关闭相应选项", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("provider.check.edit").assertDoesNotExist()
        compose.runOnIdle { locale.value = "en-US" }
        compose.onNodeWithText("remaining quota", substring = true).assertExists()
        compose.onNodeWithText("turn off unneeded", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("provider.check.edit").assertDoesNotExist()
    }

    @Test
    fun providerActionsFitNarrowScreenAndLongModelIdDoesNotOverflow() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp).height(640.dp)) {
                    ProvidersScreen(
                        state = state(
                            probe = ProviderProbeUiState(),
                        ).copy(
                            models = listOf(
                                ProviderModelUi(
                                    id = "model",
                                    modelId = "openai-very-long-model-identifier-that-must-ellipsis-on-narrow-screens",
                                ),
                            ),
                        ),
                    )
                }
            }
        }

        compose.onNodeWithTag("provider.testConnection", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag("provider.capabilityProbe", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag("provider.overflow", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithContentDescription("服务商更多操作", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("编辑", useUnmergedTree = true)
            .fetchSemanticsNodes()
            .also { assertEquals(0, it.size) }
        compose.onNodeWithTag("provider.overflow", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("provider.overflow.edit", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun imageProbeConsentShowsBoundAndCancelDoesNotDispatch() {
        var requests = 0
        val uiState = state(probe = ProviderProbeUiState()).copy(
            providers = listOf(ProviderCardUi("provider", "Command Code", "https://api.commandcode.ai/provider/v1", "OPENAI_COMPATIBLE", modelCount = 1, secretConfigured = true)),
            models = listOf(ProviderModelUi(
                id = "model", modelId = "deepseek/deepseek-v4.1-flash",
                contextWindowValue = "1000000", contextWindowRecorded = true,
                contextWindowTarget = runtime.mobileagent.domain.contextWindowTarget(
                    "provider", "https://api.commandcode.ai/provider/v1", "deepseek/deepseek-v4.1-flash"),
                contextWindowSource = runtime.mobileagent.domain.ContextLimitSource.PROVIDER_METADATA,
            )),
        )
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources(uiState.language) {
                MaterialTheme {
                    Box(Modifier.width(320.dp).height(640.dp)) {
                        ProvidersScreen(
                            state = uiState,
                            actions = ProvidersActions(onProbe = { requests++ }),
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("provider.capabilityProbe", useUnmergedTree = true).performScrollTo().performClick()
        assertEquals(0, requests)
        compose.onNodeWithText("验证连接、流式、工具和图片，可能分别收费。图片请求最多输出 1024 tokens；不会自动重试。", useUnmergedTree = true).assertIsDisplayed()
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val screenshot = instrumentation.uiAutomation.takeScreenshot()
        val output = java.io.File(instrumentation.targetContext.filesDir, "test-evidence").apply { mkdirs() }
        java.io.FileOutputStream(java.io.File(output, "image-probe-consent-320dp.png")).use {
            screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        screenshot.recycle()
        compose.onNodeWithText("取消", useUnmergedTree = true).performClick()
        assertEquals(0, requests)
        compose.onNodeWithTag("provider.capabilityProbe", useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithText("运行探测", useUnmergedTree = true).performClick()
        assertEquals(1, requests)
    }

    @Test
    fun editorRetainsCatalogWindowDisplayForTheCurrentTargetOnly() {
        val baseUrl = "https://api.commandcode.ai/provider/v1"
        val modelId = "deepseek/deepseek-v4.1-flash"
        val uiState = mutableStateOf(
            state(ProviderProbeUiState()).copy(
                editorOpen = true,
                draft = ProviderDraft(
                    id = "provider", modelProfileId = "model", name = "Command Code",
                    baseUrl = baseUrl, modelId = modelId,
                ),
                models = listOf(
                    ProviderModelUi(
                        id = "model", modelId = modelId, contextWindowValue = "1000000",
                        contextWindowRecorded = true,
                        contextWindowSource = runtime.mobileagent.domain.ContextLimitSource.PROVIDER_METADATA,
                        contextWindowTarget = runtime.mobileagent.domain.contextWindowTarget("provider", baseUrl, modelId),
                    ),
                ),
            ),
        )
        compose.setContent {
            MaterialTheme { ProvidersScreen(uiState.value, renderEditorAsPage = true) }
        }
        compose.onNodeWithTag("provider.contextLimit.effectiveSource").performScrollTo()
        compose.onNodeWithText("窗口：1000000（服务商目录）").assertIsDisplayed()
        assertEquals("", uiState.value.draft.contextWindowValue)
        compose.runOnIdle { uiState.value = uiState.value.copy(draft = uiState.value.draft.copy(modelId = "other")) }
        compose.onNodeWithTag("provider.contextLimit.effectiveSource").performScrollTo()
        compose.onNodeWithText("窗口未知；本地保护上限仍生效。").assertIsDisplayed()
    }

    @Test
    fun editorExplainsAndAllowsSelectingResponsesFormat() {
        val uiState = mutableStateOf(
            state(ProviderProbeUiState()).copy(
                editorOpen = true,
                draft = ProviderDraft(
                    name = "Responses",
                    baseUrl = "https://example.invalid/v1",
                    apiFormat = "OPENAI_RESPONSES",
                    modelId = "gpt-responses",
                ),
            ),
        )
        compose.setContent {
            MaterialTheme {
                ProvidersScreen(
                    state = uiState.value,
                    actions = ProvidersActions(
                        onDraftChange = { uiState.value = uiState.value.copy(draft = it) },
                    ),
                )
            }
        }

        compose.onNodeWithTag("provider.apiFormat", useUnmergedTree = true).assertIsDisplayed().performClick()
        compose.onNodeWithTag("provider.apiFormat.compatible", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("provider.apiFormat.responses", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("provider.apiFormat.compatible", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Compatible 使用传统 messages 与 /chat/completions；保留用于兼容 OpenAI 风格旧端点。", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun runningProbeWarnsAboutChargesAndCanBeCancelled() {
        val probe = mutableStateOf(ProviderProbeUiState(phase = ProbePhase.RUNNING, operation = ProbeOperation.CAPABILITY))
        compose.setContent {
            runtime.mobileagent.ui.AppLocalizedResources("zh-CN") {
                MaterialTheme {
                    ProvidersScreen(
                        state = state(probe.value),
                        actions = ProvidersActions(onCloseProbe = { probe.value = ProviderProbeUiState() }),
                    )
                }
            }
        }
        compose.onNodeWithText("取消后，服务商仍可能对已发送的请求收费。").assertIsDisplayed()
        compose.onNodeWithTag("provider.probe.dismiss").performClick()
        compose.onNodeWithTag("provider.probe.dismiss").assertDoesNotExist()
        compose.runOnIdle { assertEquals(ProbePhase.IDLE, probe.value.phase) }
    }

    private fun state(probe: ProviderProbeUiState): ProvidersUiState = ProvidersUiState(
        providers = listOf(
            ProviderCardUi(
                id = "provider",
                name = "Example",
                baseUrl = "https://example.invalid",
                apiFormat = "OPENAI_COMPATIBLE",
                modelCount = 1,
                secretConfigured = true,
            ),
        ),
        selectedProviderId = "provider",
        models = listOf(ProviderModelUi(id = "model", modelId = "demo")),
        probe = probe,
    )
}
