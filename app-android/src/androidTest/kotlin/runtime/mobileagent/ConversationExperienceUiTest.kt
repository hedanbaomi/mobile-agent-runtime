// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.chat.*
import runtime.mobileagent.ui.*
import java.io.File

class ConversationExperienceUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureChat") != "true") return
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(compose.activity.cacheDir, "conversation-$name.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun oneHeaderShowsDirectActionsAndReturnsToTheSameDraft() {
        val source = mutableStateOf(state)
        var newCount = 0
        var phone = 0
        var mode by mutableStateOf(AppThemeMode.LIGHT)
        val actions = ChatActions(
            onNewSession = { newCount++ }, onInput = { source.value = source.value.copy(input = it) },
            onPickImages = {}, onCancel = { source.value = source.value.copy(streaming = false) },
        )
        var chromeUpdates = 0
        compose.setContent {
            val chrome by rememberChatChrome(source)
            val header = chrome.copy(language = "zh-CN")
            SideEffect { chromeUpdates++ }
            MobileAgentTheme(mode) {
                AppLocalizedResources("zh-CN") {
                    GlobalDrawerShell(
                        selectedRoute = AppRoutes.CHAT, destinations = emptyList(), onRouteSelected = {},
                        navigationAffordance = ShellNavigationAffordance.MENU,
                        consumeBottomSystemInsets = false,
                        headerContent = {
                            ConversationTopBar(header, actions, {}, {}, showGlobalMenu = false, shellTitle = "对话",
                                onPhoneSettings = { phone++ })
                        },
                        content = {
                            val presentation by rememberConversationPresentation(source)
                            ConversationScreen(presentation, actions, showGlobalMenu = false, headerInShell = true,
                                input = { source.value.input })
                        },
                    )
                }
            }
        }
        compose.onAllNodesWithTag("conversation.topBar").assertCountEquals(1)
        compose.onAllNodesWithTag("conversation.drawer.open").assertCountEquals(0)
        compose.onNodeWithTag("conversation.new").assertIsDisplayed().performClick()
        assertEquals(1, newCount)
        compose.onNodeWithTag("conversation.more").performClick()
        compose.onNodeWithTag("conversation.phoneSettings").performClick()
        assertEquals(1, phone)
        compose.waitForIdle()
        capture("light")
        compose.runOnIdle { mode = AppThemeMode.DARK }
        compose.waitForIdle()
        capture("dark")
        compose.runOnIdle { mode = AppThemeMode.CC66FF }
        compose.waitForIdle()
        capture("aqua")
        val before = chromeUpdates
        compose.runOnIdle { source.value = source.value.copy(input = "草稿",
            messages = source.value.messages + ChatMessageUi("e", "assistant", "增量文字")) }
        compose.waitForIdle()
        assertEquals("A partial reply and draft should leave navigation alone", before, chromeUpdates)
        compose.runOnIdle { source.value = source.value.copy(streaming = true) }
        compose.onNodeWithTag("conversation.new").assertIsNotEnabled()
        compose.onNodeWithTag("conversation.composer.cancel").assertIsDisplayed().performClick()
        compose.onNodeWithTag("conversation.composer.input").assertTextContains("草稿")
    }

    @Test fun approvalInterruptsOpenMenusAndSheetsWithoutReopeningThem() {
        val source = mutableStateOf(state.copy(streaming = true))
        val decisions = mutableListOf<Any>()
        var drawer by mutableStateOf(false)
        val actions = ChatActions(onToolApproval = {
            decisions += it
            source.value = source.value.copy(pendingTool = null)
        })
        compose.setContent {
            MobileAgentTheme {
                AppLocalizedResources("zh-CN") {
                    Box(Modifier.width(360.dp).height(630.dp)) {
                        GlobalDrawerShell(
                            selectedRoute = AppRoutes.CHAT, destinations = emptyList(), onRouteSelected = {},
                            navigationAffordance = ShellNavigationAffordance.MENU, drawerOpen = drawer,
                            onDrawerOpenChange = { drawer = it }, modalDrawerEnabled = source.value.pendingTool == null,
                            drawerContent = { androidx.compose.material3.Text("Side panel") },
                            headerContent = {
                                ConversationTopBar(source.value, actions, {}, {}, showGlobalMenu = false, shellTitle = "对话")
                            },
                            content = {
                                ConversationScreen(source.value, actions, showGlobalMenu = false, headerInShell = true)
                            },
                        )
                    }
                }
            }
        }
        listOf(
            "conversation.more" to "conversation.requestInspector.open",
            "conversation.context" to "conversation.context.sheet",
            "global.shell.navigation.menu" to null,
        ).forEachIndexed { index, (trigger, item) ->
            compose.onNodeWithTag(trigger).assertIsDisplayed().performClick()
            if (item != null) compose.onNodeWithTag(item).assertIsDisplayed()
            else compose.onNodeWithText("Side panel").assertIsDisplayed()
            compose.runOnIdle {
                source.value = source.value.copy(pendingTool = ChatToolApprovalUi("step-$index", "demo", "Check"))
            }
            if (item != null) compose.onNodeWithTag(item).assertDoesNotExist()
            else compose.onNodeWithText("Side panel").assertIsNotDisplayed()
            compose.onNodeWithTag("conversation.more").assertIsNotEnabled()
            compose.onNodeWithTag("global.shell.navigation.menu").assertIsNotEnabled()
            compose.onNodeWithTag("chat.approval.reject").assertIsDisplayed().performClick()
            compose.onNodeWithTag(trigger).assertIsDisplayed().assertIsEnabled()
            if (item != null) compose.onNodeWithTag(item).assertDoesNotExist()
            assertEquals(index + 1, decisions.size)
        }
    }

    @Test fun longFailureDoesNotPushOutTheTranscriptOrRetryOnSmallScreens() {
        val failure = (1..45).joinToString("\n") { "Problem on line $it" }
        var sent = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 1.5f)) {
                AppLocalizedResources("zh-CN") {
                    MaterialTheme {
                        Box(Modifier.size(320.dp, 480.dp)) {
                            ConversationScreen(state.copy(
                                error = failure, status = failure, statusKind = "failed", input = "再试一次",
                                messages = listOf(ChatMessageUi("previous", "user", "上一条消息")),
                            ), ChatActions(onSend = { sent++ }))
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("上一条消息", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("conversation.composer.send").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithTag("conversation.status.expand.error").assertIsDisplayed().performClick()
        compose.onNodeWithTag("conversation.status.detail").assertIsDisplayed()
        compose.onNodeWithTag("conversation.status.close").assertIsDisplayed().performClick()
        compose.onNodeWithTag("conversation.composer.send").performClick()
        assertEquals(1, sent)
    }

    private val previousThread = ChatWorkspaceAccessUi(
        threadWorkspaceState = ChatThreadWorkspaceState.UNBOUND_AGENT_DEFAULT_AVAILABLE,
        agentDefaultWorkspaceId = "folder", agentDefaultWorkspaceLabel = "Local example",
    )

    @Test fun metadataCannotTakeTheLastInputRowOrStopButtonInAShortWindow() {
        var running by mutableStateOf(false)
        val warnings = "A multiline status ".repeat(40)
        compose.setContent {
            MobileAgentTheme {
                AppLocalizedResources("zh-CN") {
                    Box(Modifier.width(320.dp).height(145.dp)) {
                        ConversationScreen(state.copy(messages = emptyList(), input = "草稿",
                            workspaceAccess = previousThread, textDegradation = true, status = warnings, streaming = running),
                            ChatActions(onSend = { running = true }, onCancel = { running = false }),
                            headerInShell = true)
                    }
                }
            }
        }
        compose.onNodeWithTag("conversation.composer.input").assertIsDisplayed().assertTextContains("草稿")
        compose.onNodeWithTag("conversation.composer.send").assertIsDisplayed().performClick()
        compose.onNodeWithTag("conversation.composer.cancel").assertIsDisplayed().performClick()
        compose.onNodeWithTag("conversation.composer.send").assertIsDisplayed()
    }

    @Test fun boundWorkspaceShowsTheFolderInChromeAndItsFullLocalLabelInDetails() {
        val label = "/storage/emulated/12/Download/Trip notes"
        val chat = state.copy(workspaceAccess = ChatWorkspaceAccessUi(
            threadWorkspaceState = ChatThreadWorkspaceState.BOUND, workspaceSummary = label,
        ))
        compose.setContent {
            MobileAgentTheme {
                AppLocalizedResources("zh-CN") {
                    ConversationTopBar(chat, ChatActions(), {}, {}, shellTitle = "对话")
                }
            }
        }
        compose.onNodeWithText("Trip notes", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(label, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("conversation.context").performClick()
        compose.onNodeWithText(label, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun existingThreadKeepsItsWorkspaceStateInTheHeaderAndDefaultShortcutInDetails() {
        val created = mutableListOf<String>()
        val chat = state.copy(workspaceAccess = previousThread)
        val actions = ChatActions(onNewSessionForWorkspace = { created += it })
        compose.setContent {
            MobileAgentTheme {
                AppLocalizedResources("zh-CN") {
                    Column {
                        ConversationTopBar(chat, actions, {}, {}, showGlobalMenu = false, shellTitle = "对话")
                        ConversationScreen(chat, actions, headerInShell = true)
                    }
                }
            }
        }
        compose.onNodeWithTag("conversation.unbound.defaultAvailable").assertDoesNotExist()
        compose.onNodeWithText("当前会话无工作区", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("conversation.context").performClick()
        compose.onNodeWithText("Local example", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("conversation.context.newAtDefault").performScrollTo().performClick()
        assertEquals(listOf("folder"), created)
    }

    @Test fun longDrawerCanJumpSearchClearAndNavigateWithoutSelectingTheWrongChat() {
        val clicks = mutableListOf<String>()
        val sessions = List(80) { session.copy(id = "id-$it", title = "Route $it") }
        compose.setContent {
            MobileAgentTheme {
                AppLocalizedResources("zh-CN") {
                    Box(Modifier.width(300.dp).height(600.dp)) {
                        GlobalDrawerContent(
                            state.copy(sessions = sessions),
                            ChatActions(onSelectSession = { clicks += it }),
                            destinations = globalDrawerDestinations().map { ChatDrawerDestinationUi(it.route, it.label, it.icon) },
                            onNavigate = { clicks += it },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("global.drawer.navigation.settings").assertIsDisplayed()
        compose.onNodeWithTag("global.drawer.jump").assertIsDisplayed().performClick()
        compose.onNodeWithTag("global.drawer.navigation.agents").assertIsDisplayed()
        compose.onNodeWithTag("global.drawer.jump").performClick()
        compose.onNodeWithTag("global.drawer.search").performTextReplacement("Route 79")
        compose.onNodeWithTag("global.drawer.session.id-79").assertIsDisplayed()
        compose.onNodeWithTag("global.drawer.session.id-0").assertDoesNotExist()
        compose.onNodeWithTag("global.drawer.search.clear").performClick()
        compose.onNodeWithTag("global.drawer.session.id-0").assertIsDisplayed().performClick()
        compose.onNodeWithTag("global.drawer.navigation.settings").assertIsDisplayed().performClick()
        assertEquals(listOf("id-0", "settings"), clicks)
    }

    @Test fun smallScreenShowsAReadablePhoneStepBeforeOpeningTheRawResult() {
        val payload = """{"status":"observed","nodes":[{"text":"Visible only in detail"}]}"""
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 1.6f)) {
                AppLocalizedResources("zh-CN") {
                    MaterialTheme {
                        Box(Modifier.size(320.dp, 540.dp)) {
                            ConversationScreen(state.copy(streaming = true, messages = listOf(
                                ChatMessageUi("first", "assistant", "查看当前页面"),
                                ChatMessageUi("screen", "tool", payload, toolName = "device_observe"),
                            )))
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("读取屏幕").assertIsDisplayed()
        compose.onNodeWithText(payload).assertDoesNotExist()
        compose.onNodeWithTag("conversation.tool.toggle.screen").performClick()
        compose.onNodeWithText(payload, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("conversation.composer.cancel").assertIsDisplayed()
    }

    @Test fun searchingBeyondLoadedSessionsClearsOldResultsAndOffersRetryAndMore() {
        val provider = object : OlderChatTitles {
            override var result by mutableStateOf(OlderTitleMatches())
            var requests = 0
            override fun search(query: String) {
                result = OlderTitleMatches(query = query, loading = query.isNotEmpty())
            }
            override fun loadMore() { requests++ }
        }
        val chosen = mutableListOf<String>()
        val drawerState = state.copy(hasMoreSessions = true, messages = emptyList())
        compose.setContent {
            AppLocalizedResources("zh-CN") {
                MaterialTheme {
                    GlobalDrawerContent(drawerState, ChatActions(onSelectSession = { chosen += it }), olderTitles = provider)
                }
            }
        }
        val input = compose.onNodeWithTag("global.drawer.search")
        input.performTextReplacement("第一个")
        compose.onNodeWithTag("global.drawer.search.loading").assertExists()
        compose.runOnIdle { provider.result = OlderTitleMatches("第一个", failed = true) }
        compose.onNodeWithTag("global.drawer.search.more").performClick()
        compose.runOnIdle { assertEquals(1, provider.requests) }
        input.performTextReplacement("行李")
        val old = session.copy(id = "old", title = "第一个")
        compose.runOnIdle { provider.result = OlderTitleMatches("第一个", listOf(old)) }
        compose.onNodeWithTag("global.drawer.session.old").assertDoesNotExist()
        val match = session.copy(id = "matched", title = "行李清单")
        compose.runOnIdle { provider.result = OlderTitleMatches("行李", listOf(match), more = true) }
        compose.onNodeWithTag("global.drawer.search.more").performClick()
        compose.runOnIdle { assertEquals(2, provider.requests) }
        compose.onNodeWithTag("global.drawer.session.matched").performClick()
        compose.runOnIdle {
            assertEquals(listOf("matched"), chosen)
            assertEquals("", provider.result.query)
        }
        compose.onNodeWithTag("global.drawer.session.s").assertExists()
        compose.onNodeWithTag("global.drawer.session.matched").assertDoesNotExist()
    }

    @Test fun phoneConfirmationsShowTheOperationAndReadScopeBeforeModelInstructions() {
        val choices = mutableListOf<ToolApprovalChoice>()
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val approvals = ChatRunApprovals(app, app.container)
        val spec = runtime.mobileagent.observation.ScreenActionToolExecutor.actionSpec
        val id = java.util.UUID.randomUUID().toString()
        val args = """{"action":"click","node_index":7,"observe_after":{"text":"行程"},"observation_id":"$id"}"""
        val observe = runtime.mobileagent.observation.ScreenObservationToolExecutor.observeSpec
        val specs = listOf(observe, spec)
        val screen = """{"status":"observed","stable":true,"truncated":false,"package_name":"example.travel",
            "observation_id":"$id","nodes":[{"index":7,"text":"我的行程","enabled":true,"editable":false,"actions":["click"]}]}"""
        val previous = runtime.mobileagent.domain.ToolInvocation("read", "run", "tool", "device_observe",
            permissionDecision = "APPROVED", state = "SUCCEEDED", resultJson = screen, createdAt = "now")
        val prompt = approvals.approvalUi(runtime.mobileagent.skills.ToolCall("test", "device_act", args),
            specs, null, "SHIZUKU", "DISABLED", PreviousPhoneScreen.from("run", previous, specs))
        val fixture = state.copy(pendingTool = prompt, streaming = true, messages = listOf(
            ChatMessageUi("question", "user", "帮我打开手机上的行程。"),
            ChatMessageUi("planning", "assistant", "找到了行程入口。"),
        ))
        val actions = ChatActions(onToolApproval = { choices += it })
        compose.setContent {
            MobileAgentTheme {
                AppLocalizedResources("zh-CN") {
                    GlobalDrawerShell(
                        selectedRoute = AppRoutes.CHAT, destinations = emptyList(), onRouteSelected = {},
                        navigationAffordance = ShellNavigationAffordance.MENU, modalDrawerEnabled = false,
                        consumeBottomSystemInsets = false,
                        headerContent = { ConversationTopBar(fixture, actions, {}, {},
                            showGlobalMenu = false, shellTitle = "对话") },
                        content = { ConversationScreen(fixture, actions, showGlobalMenu = false, headerInShell = true) },
                    )
                }
            }
        }
        compose.waitForIdle()
        capture("approval")
        compose.onNodeWithTag("chat.approval.phone.title", useUnmergedTree = true).assertIsDisplayed().assertTextEquals("点击 7 号控件")
        compose.onNodeWithTag("chat.approval.phone.package").assertIsDisplayed().assertTextEquals("上次读屏 · example.travel")
        compose.onNodeWithTag("chat.approval.phone.caption").assertIsDisplayed().assertTextEquals("页面提供的标签「我的行程」")
        compose.onNodeWithTag("chat.approval.phone.effect", useUnmergedTree = true).assertIsDisplayed().assertTextContains("请求读屏", substring = true)
        compose.onNodeWithTag("chat.approval.phone.arguments", useUnmergedTree = true).assertTextEquals(args)
        compose.onNodeWithText("此请求可能离开设备。", useUnmergedTree = true).assertExists()
        compose.onNodeWithText(spec.description, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("chat.approval.approve").assertIsDisplayed()
        compose.onNodeWithTag("chat.approval.reject").assertIsDisplayed()
        compose.onNodeWithTag("chat.approval.phone.help").performScrollTo().performClick()
        compose.onNodeWithText(spec.description, useUnmergedTree = true).assertExists()
        assertTrue(choices.isEmpty())
        compose.onNodeWithTag("chat.approval.reject").assertIsDisplayed().performClick()
        assertEquals(listOf(ToolApprovalChoice.REJECT), choices)
    }

    @Test fun consecutiveIdenticalPromptsResetDetailsAndBindTheLatestAnswer() {
        fun prompt() = ChatToolApprovalUi("reused", "device_act", "back",
            phone = PhoneToolApproval(PhoneApprovalAction.BACK, null, false, "{}", "Details for this step"))
        val initial = prompt()
        val next = prompt()
        val source = mutableStateOf(state.copy(pendingTool = initial, streaming = true))
        var answered: ChatToolApprovalUi? = null
        compose.setContent {
            val presentation by rememberConversationPresentation(source)
            val displayed = presentation.pendingTool
            val actions = ChatActions(onToolApproval = { answered = displayed })
            MobileAgentTheme {
                ConversationScreen(presentation, actions, showGlobalMenu = false, headerInShell = true)
            }
        }
        compose.onNodeWithTag("chat.approval.phone.help").performScrollTo().performClick()
        compose.onNodeWithText("Details for this step", useUnmergedTree = true).assertExists()
        compose.runOnIdle {
            // Do not give Compose an intermediate frame between a decision and its successor.
            source.value = source.value.copy(pendingTool = null)
            source.value = source.value.copy(pendingTool = next)
        }
        compose.onNodeWithText("Details for this step", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("chat.approval.phone.title", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("chat.approval.reject").performClick()
        assertSame(next, answered)
    }

    @Test fun phoneTextUsesTheSameRedactedArgumentsAsTheOrdinaryPreview() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MobileAgentApp
        app.ensureHostInitialized()
        val spec = runtime.mobileagent.observation.ScreenActionToolExecutor.actionSpec
        val value = java.util.UUID.randomUUID().toString()
        val args = """{"action":"set_text","node_index":4,"text":"$value"}"""
        val call = runtime.mobileagent.skills.ToolCall("example", "device_act", args)
        val approvals = ChatRunApprovals(app, app.container)
        val prompt = approvals.approvalUi(call, listOf(spec), value.toCharArray(), "SHIZUKU", "DISABLED")
        val phone = requireNotNull(prompt.phone)
        assertFalse(phone.readsAfter)
        assertFalse(phone.arguments.contains(value))
        assertTrue(prompt.summary.endsWith(phone.arguments))
        val other = approvals.approvalUi(call, listOf(spec.copy()), value.toCharArray(), "SHIZUKU", "DISABLED")
        assertNull(other.phone)
        assertEquals(prompt.summary, other.summary)
    }

    // Synthetic copy shared by the theme and interaction checks.
    private val session = ChatSessionUi("s", "周日的散步路线", agentName = "旅行助手", agentId = "local",
        timeLabel = "12-18 15:38:09", workspaceLabel = "出行计划")
    private val state = ChatUiState(
        agents = listOf(ChatAgentOptionUi("local", "旅行助手"), ChatAgentOptionUi("notes", "读书笔记")),
        selectedAgentId = "local", selectedSessionId = "s", language = "zh-CN", sessions = listOf(session),
        sessionActions = listOf(SessionAction.RENAME, SessionAction.ARCHIVE),
        messages = listOf(
            ChatMessageUi("a", "user", "周日想在西湖边走走，只有半天，怎么安排比较轻松？"),
            ChatMessageUi("b", "assistant", "可以从北山街出发，顺着湖边慢慢走到孤山。\n\n## 半天的步行路线\n- **上午九点** 到断桥，沿白堤往西走。\n- **十点左右** 到孤山，在湖边找个地方休息。\n- **中午** 从西泠桥离开，去附近吃午饭。"),
            ChatMessageUi("c", "user", "如果下雨呢？"),
            ChatMessageUi("d", "assistant", "把白堤那段缩短，留点时间去浙江省博物馆孤山馆区。出门前可以先查一下当天的开放安排。"),
        ),
    )
}
