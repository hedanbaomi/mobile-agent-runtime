// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import runtime.mobileagent.announcements.ClientContext

/**
 * Release-gate smoke for the single-drawer information architecture. The
 * drawer reaches every top-level destination directly. About is a Settings
 * detail: top-level pages show Menu and details show Back. Nothing here
 * depends on the removed More hub or on timing luck.
 */
@RunWith(AndroidJUnit4::class)
class ReleaseGateUiDeviceTest {
    // Navigation smoke starts after onboarding. Keep OS notification permission
    // denied/unchanged and mark only the first-run prompt as already handled in
    // this disposable test application's preferences before launching Activity.
    @get:Rule(order = 0)
    val notificationPromptHandled = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                System.err.println("[MAR-NAV-PROBE] rule-enter")
                try {
                    ApplicationProvider.getApplicationContext<MobileAgentApp>()
                        .getSharedPreferences("notification-permission", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean("requested", true).commit()
                    base.evaluate()
                } catch (failure: Throwable) {
                    System.err.println("[MAR-FIRST-RULE-FAILURE] " + failure.stackTraceToString())
                    throw failure
                } finally {
                    System.err.println("[MAR-NAV-PROBE] rule-exit")
                }
            }
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 2)
    val pendingComposeFailures = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } finally {
                    recordPendingComposeFailure()
                }
            }
        }
    }

    @Test
    fun drawerReachesEveryTopLevelDestinationDirectly() {
        try {
            System.err.println("[MAR-NAV-PROBE] body-enter")
            waitForChatTitle()
            listOf(
                "knowledge" to ("知识" to "Knowledge"),
                "providers" to ("服务商" to "Providers"),
                "news" to ("公告" to "News"),
                "settings" to ("设置" to "Settings"),
                "mcp" to ("MCP" to "MCP"),
                "inspector" to ("请求检查器" to "Request inspector"),
            ).forEach { (route, labels) ->
                openDrawer()
                if (route != "settings") {
                    compose.onNodeWithTag("global.drawer")
                        .performScrollToNode(hasTestTag("global.drawer.navigation.$route"))
                }
                // Settings is pinned independently of the history scroll position.
                compose.onNodeWithTag("global.drawer.navigation.$route")
                    .assertExists().assertHasClickAction().performClick()
                waitForText(labels.first, labels.second)
                assertMenuShownAndBackAbsent()
                System.err.println("[MAR-NAV-PROBE] reached=" + route)
            }
            compose.waitForIdle()
            System.err.println("[MAR-NAV-PROBE] body-complete")
        } catch (failure: Throwable) {
            // Retain the first failure before ActivityScenarioRule teardown can replace it.
            System.err.println("[MAR-FIRST-COMPOSE-FAILURE] " + failure.stackTraceToString())
            throw failure
        }
    }

    @Test
    fun drawerLabelsDoNotCountAsTheDestinationTitle() {
        waitForChatTitle()
        openDrawer()
        compose.onNodeWithTag("global.drawer")
            .performScrollToNode(hasTestTag("global.drawer.navigation.providers"))
        compose.onNodeWithTag("global.drawer.navigation.providers").assertIsDisplayed()
        assertFalse(
            "The drawer label must not complete navigation while Chat is still selected",
            hasDestinationTitle("服务商", "Providers"),
        )
    }

    @Test
    fun aboutIsReachedThroughSettingsAndReturnsThere() {
        waitForChatTitle()
        openDrawer()
        assertTrue(
            compose.onAllNodesWithTag("global.drawer.navigation.about", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithTag("global.drawer.navigation.settings").assertIsDisplayed().performClick()
        waitForText("设置", "Settings")
        compose.onNodeWithTag("settings.open_about")
            .performScrollTo().assertHasClickAction().performClick()
        waitForText("关于", "About")
        compose.onNodeWithTag("global.shell.navigation.back")
            .assertExists().assertHasClickAction().performClick()
        waitForText("设置", "Settings")
        assertMenuShownAndBackAbsent()
    }

    @Test
    fun topLevelShowsMenuWhileAgentEditorShowsBack() {
        waitForChatTitle()
        assertMenuShownAndBackAbsent()

        openDrawer()
        compose.onNodeWithTag("global.drawer")
            .performScrollToNode(hasTestTag("global.drawer.navigation.agents"))
        compose.onNodeWithTag("global.drawer.navigation.agents").performClick()
        waitForText("智能体", "Agents")
        assertMenuShownAndBackAbsent()

        // The agent editor is an existing feature-internal detail seam: it
        // promotes the same top-level route to Back without duplicating Menu.
        compose.onNodeWithTag("agents.new").assertExists().assertHasClickAction().performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("global.shell.navigation.back", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("global.shell.navigation.back")
            .assertExists().assertHasClickAction()
        compose.onAllNodesWithTag("global.shell.navigation.menu", useUnmergedTree = true)
            .fetchSemanticsNodes().isEmpty().let { assertTrue(it) }

        // Closing the detail returns to the Agents root with Menu restored.
        compose.onNodeWithTag("agents.editor.cancel")
            .assertExists().assertHasClickAction().performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("global.shell.navigation.menu", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        waitForText("智能体", "Agents")
        assertMenuShownAndBackAbsent()

        // System back from a top-level page returns toward Chat and never
        // finishes the activity.
        compose.activityRule.scenario.onActivity { activity ->
            activity.onBackPressedDispatcher.onBackPressed()
            assertFalse(activity.isFinishing)
        }
        waitForChatTitle()
    }

    @Test
    fun systemBackFromTopLevelReturnsTowardChatWithoutFinishingActivity() {
        waitForChatTitle()
        openDrawer()
        compose.onNodeWithTag("global.drawer")
            .performScrollToNode(hasTestTag("global.drawer.navigation.providers"))
        compose.onNodeWithTag("global.drawer.navigation.providers").performClick()
        waitForText("服务商", "Providers")

        compose.activityRule.scenario.onActivity { activity ->
            activity.onBackPressedDispatcher.onBackPressed()
            assertFalse(activity.isFinishing)
        }
        waitForChatTitle()
    }

    @Test
    fun knowledgeImportEntrypointsAreReachable() {
        waitForChatTitle()
        openDrawer()
        compose.onNodeWithTag("global.drawer")
            .performScrollToNode(hasTestTag("global.drawer.navigation.knowledge"))
        compose.onNodeWithTag("global.drawer.navigation.knowledge").performClick()
        waitForText("知识", "Knowledge")
        // On a populated phone, recent batches take precedence on a narrow screen.
        // Open the same management panel a user sees before checking the three import actions.
        val files = hasText("添加文件") or hasText("Add files")
        val manage = hasText("管理知识库") or hasText("Manage libraries")
        compose.waitUntil(15_000) { compose.onAllNodes(files or manage).fetchSemanticsNodes().isNotEmpty() }
        if (compose.onAllNodes(files).fetchSemanticsNodes().isEmpty()) {
            compose.onNode(manage).performScrollTo().assertIsDisplayed().performClick()
        }
        localized("添加文件", "Add files").assertExists().assertHasClickAction()
        localized("导入文件夹", "Import folder").assertExists().assertHasClickAction()
        localized("导入 ZIP", "Import ZIP").assertExists().assertHasClickAction()
        assertMenuShownAndBackAbsent()
    }

    @Test
    fun announcementPageDoesNotLeakFeedConfiguration() {
        waitForChatTitle()
        openDrawer()
        compose.onNodeWithTag("global.drawer")
            .performScrollToNode(hasTestTag("global.drawer.navigation.news"))
        compose.onNodeWithTag("global.drawer.navigation.news").performClick()
        waitForText("公告", "News")
        assertTextAbsent("公告地址", "Feed URL")
        assertTextAbsent("公钥", "Public key")
        assertTextAbsent("保存公告设置", "Save feed settings")
    }

    @Test
    fun topBarLeadingActionNeverCoversItsTitle() {
        waitForChatTitle()
        val menuBounds = compose.onNodeWithTag("global.shell.navigation.menu")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val titleBounds = compose.onNodeWithTag("global.shell.title", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(
            "shell menu must not cover its title",
            menuBounds.right <= titleBounds.left,
        )
    }

    @Test
    fun announcementClientUsesPublicContextWithoutProviderCredentials() = runBlocking {
        var requestSeen: io.ktor.client.request.HttpRequestData? = null
        val client = HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    requestSeen = request
                    respond(
                        content = "{\"items\":[]}",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ETag, "fixture-etag"),
                    )
                }
            }
        }
        try {
            val outcome = AnnouncementFetcher(client).fetch(
                baseUrl = "https://announcements.invalid",
                client = ClientContext(
                    platform = "android",
                    channel = "stable",
                    versionCode = 1,
                    locale = "en-US",
                    installId = "fixture-install",
                ),
                etag = null,
            )
            assertTrue(outcome is FetchOutcome.Body)
            assertEquals("fixture-etag", (outcome as FetchOutcome.Body).etag)
            val request = requestSeen
            assertNotNull(request)
            assertEquals("fixture-install", request!!.headers["X-Install-ID"])
            assertNull(request.headers[HttpHeaders.Authorization])
            assertNull(request.headers["X-Api-Key"])
            assertNull(request.headers["api-key"])
            assertTrue(request.url.toString().contains("platform=android"))
            assertTrue(request.url.toString().contains("channel=stable"))
        } finally {
            client.close()
        }
    }

    // Diagnostic for the pinned ui-test 1.7.6: idling can fail before its queue is drained.
    // Read only; clearing or throwing this queue would change the framework's failure handling.
    private fun recordPendingComposeFailure() {
        try {
            val environment = compose.javaClass.getDeclaredField("environment")
                .apply { isAccessible = true }.get(compose)
            val handler = requireNotNull(Class.forName("androidx.compose.ui.test.AndroidComposeUiTestEnvironment")
                .getDeclaredField("coroutineExceptionHandler")
                .apply { isAccessible = true }.get(environment))
            val pending = synchronized(handler) {
                handler.javaClass.getDeclaredField("exception")
                    .apply { isAccessible = true }.get(handler) as? Throwable
            }
            if (pending == null) {
                System.err.println("[MAR-COMPOSE-QUEUE-PROBE] empty")
            } else {
                System.err.println("[MAR-PENDING-COMPOSE-FAILURE] " + pending.stackTraceToString())
            }
        } catch (unavailable: Exception) {
            System.err.println("[MAR-COMPOSE-PROBE-UNAVAILABLE] " + unavailable.javaClass.name + ": " + unavailable.message)
        }
    }

    private fun openDrawer() {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("global.shell.navigation.menu", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("global.shell.navigation.menu").performClick()
        compose.waitUntil(15_000) {
            compose.onNodeWithTag("global.drawer.modal", useUnmergedTree = true).isDisplayed()
        }
        compose.onNodeWithTag("global.drawer.modal").assertIsDisplayed()
    }

    private fun assertMenuShownAndBackAbsent() {
        compose.onNodeWithTag("global.shell.navigation.menu")
            .assertExists().assertHasClickAction()
        assertTrue(
            compose.onAllNodesWithTag("global.shell.navigation.back", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty(),
        )
    }

    private fun waitForChatTitle() {
        // An existing chat shows the active agent instead of a second generic "Chat" heading.
        // Require a visible title in the real conversation bar even with a populated history.
        val nonBlank = SemanticsMatcher("non-empty agent label") {
            it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text.isNotBlank() } == true
        }
        val agent = hasAnyAncestor(hasTestTag("conversation.context")) and nonBlank
        val title = hasTestTag("global.shell.title") and hasAnyAncestor(hasTestTag("conversation.topBar")) and
            (agent or hasText("对话") or hasText("Chat"))
        compose.waitUntil(15_000) { compose.onNode(title, useUnmergedTree = true).isDisplayed() }
        compose.waitForIdle()
    }

    private fun waitForText(chinese: String, english: String) {
        compose.waitUntil(15_000) { hasDestinationTitle(chinese, english) }
        compose.waitForIdle()
    }

    private fun localized(chinese: String, english: String): SemanticsNodeInteraction =
        if (compose.onAllNodesWithText(chinese).fetchSemanticsNodes().isNotEmpty()) {
            compose.onAllNodesWithText(chinese)[0]
        } else {
            compose.onAllNodesWithText(english)[0]
        }

    private fun hasDestinationTitle(chinese: String, english: String): Boolean =
        compose.onAllNodes(
            hasTestTag("global.shell.title") and !hasAnyAncestor(hasTestTag("conversation.topBar")) and
                (hasText(chinese) or hasText(english)),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().isNotEmpty()

    private fun assertTextAbsent(chinese: String, english: String) {
        assertTrue(compose.onAllNodesWithText(chinese, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText(english, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }
}
