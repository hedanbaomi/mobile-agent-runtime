// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.os.Build
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.domain.ApiFormat
import java.util.UUID

/** Run only on a disposable, empty emulator. All chat requests terminate at the in-process fixture. */
class GuidedSetupJourneyDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun displayed(tag: String) = compose.onNodeWithTag(tag).isDisplayed()

    private fun await(tag: String): SemanticsNodeInteraction {
        compose.waitUntil(15_000) { displayed(tag) }
        return compose.onNodeWithTag(tag).assertIsDisplayed()
    }

    // The platform IME can move the button after Compose reports idle. Wait for stable
    // window coordinates, then perform one physical click, never a second submission.
    private fun clickAfterTyping(tag: String) {
        val button = await(tag).assertIsEnabled()
        var bounds = button.fetchSemanticsNode().boundsInWindow
        var stableSince = android.os.SystemClock.uptimeMillis()
        compose.waitUntil(5_000) {
            val current = button.fetchSemanticsNode().boundsInWindow
            val now = android.os.SystemClock.uptimeMillis()
            if (bounds != current) {
                bounds = current
                stableSince = now
            }
            !current.isEmpty && now - stableSince >= 250
        }
        button.assertIsDisplayed().assertIsEnabled().performClick()
    }

    private fun fill(tag: String, value: String) {
        compose.onNodeWithTag(tag).performScrollTo().performTextReplacement(value)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun checkSettingsRecreation() {
        await("conversation.more").performClick()
        await("conversation.phoneSettings").performClick()
        await("settings.screen_observation.enabled")
        compose.onNodeWithTag("settings.screen_observation.channel").performScrollTo().performClick()
        await("settings.authority.selected")
        compose.activityRule.scenario.recreate()
        await("settings.authority.selected")
        await("global.shell.navigation.back").performClick()
        await("settings.screen_observation.enabled")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        await("conversation.composer.input")
        // Opening ordinary Settings via the drawer should not get stuck on the same route.
        await("conversation.more").performClick()
        await("conversation.phoneSettings").performClick()
        await("settings.screen_observation.enabled")
        compose.onNodeWithTag("settings.screen_observation.channel").performScrollTo().performClick()
        await("settings.authority.selected")
        await("global.shell").performTouchInput { swipeRight() }
        await("global.drawer.navigation.settings").performClick()
        await("settings.phone.channel")
        await("settings.find").performClick().performTextReplacement("API key")
        compose.onNodeWithTag("settings.find").performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertFalse(displayed("global.drawer.navigation.settings"))
        await("settings.open.search")
        await("settings.find.clear").performClick()
        compose.onNodeWithTag("settings.open.search").performScrollTo().performClick()
        val field = "settings.web_search.key"
        val draft = UUID.randomUUID().toString()
        fill(field, draft)
        fun keyLength(): Int = compose.onNodeWithTag(field).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].length
        await("global.shell.navigation.back").performClick()
        await("global.unsaved.keep")
        compose.activityRule.scenario.recreate()
        await("global.unsaved.keep").performClick()
        await(field)
        assertEquals(draft.length, keyLength())
        await("global.shell.navigation.back").performClick()
        await("global.unsaved.discard")
        compose.activityRule.scenario.recreate()
        await("global.unsaved.discard").performClick()
        await("settings.phone.channel")
        compose.onNodeWithTag("settings.open.search").performScrollTo().performClick()
        await(field)
        assertEquals(0, keyLength())
        await("global.shell.navigation.back").performClick()
        await("settings.phone.channel")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        await("conversation.composer.input")
    }

    @Test fun freshInstallationCanReachItsFirstAnswerWithoutProbesOrUnrelatedPermissions() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("freshSetup") == "true")
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.FINGERPRINT.contains("emulator"))
        val app = compose.activity.application as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        check(container.profiles.listProviders().isEmpty() && container.agents.listOverviews().isEmpty())
        WorldBookLoopback(ApiFormat.OPENAI_COMPATIBLE, tools = false).use { server ->
            await("chat.setup.next").performClick()
            await("provider.editor.page")
            fill("provider.name", "Local test")
            fill("provider.baseUrl", "http://127.0.0.1:${server.port}/v1")
            fill("provider.credential", UUID.randomUUID().toString())
            fill("provider.modelId", "conversation-fixture")
            await("provider.save").performClick()
            // The editor receipt belongs to the destination ViewModel, not the old Activity.
            compose.activityRule.scenario.recreate()
            compose.waitUntil(15_000) {
                !displayed("provider.editor.page") && displayed("chat.setup.next") &&
                    compose.onAllNodesWithText(compose.activity.getString(R.string.chat_setup_agent_action))
                        .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, container.profiles.listProviders().size)
            assertEquals("conversation-fixture", container.profiles.listModels().single().modelId)
            assertTrue(server.requests.isEmpty())
            await("chat.setup.next").performClick()
            await("agents.editor.name")
            fill("agents.editor.name", "Local assistant")
            compose.onNodeWithTag("agents.model.chat").performScrollTo().performClick()
            compose.onNodeWithText("conversation-fixture", substring = true).performClick()
            fill("agents.editor.prompt", "Reply briefly.")
            clickAfterTyping("agents.editor.save")
            compose.activityRule.scenario.recreate()
            val input = try {
                await("conversation.composer.input")
            } catch (timeout: ComposeTimeoutException) {
                throw AssertionError(
                    "Setup did not reach chat. Saved agents=${container.agents.listOverviews().size}, " +
                        "editor visible=${displayed("agents.editor.page")}, list visible=${displayed("agents.screen")}",
                    timeout,
                )
            }
            input.performTextInput("First local question")
            assertEquals("Local assistant", container.agents.listOverviews().single().name)
            assertTrue(server.requests.isEmpty())
            clickAfterTyping("conversation.composer.send")
            compose.waitUntil(25_000) {
                compose.onAllNodesWithText("fixture reply", substring = true).fetchSemanticsNodes().isNotEmpty() &&
                    displayed("conversation.composer.send")
            }
            assertEquals(1, server.requests.size)
            server.assertHealthy()
            assertFalse(compose.activity.getSharedPreferences("notification-permission", 0).getBoolean("requested", false))
            assertFalse(runtime.mobileagent.observation.ScreenObservationRegistry.get(app).access.value.consent)
            val savedId = container.uiPreferences.getString("selected-conversation", null)
            assertNotNull(savedId)
            await("conversation.more").performClick()
            await("conversation.rename").performClick()
            val title = await("chat.rename.input").assertIsFocused()
            val config = title.fetchSemanticsNode().config
            val original = config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
            assertEquals(androidx.compose.ui.text.TextRange(0, original.length),
                config[androidx.compose.ui.semantics.SemanticsProperties.TextSelectionRange])
            title.performTextInput("Not saved")
            assertEquals("Not saved", title.fetchSemanticsNode().config[
                androidx.compose.ui.semantics.SemanticsProperties.EditableText].text)
            await("chat.rename.cancel").performClick()
            assertNotEquals("Not saved", container.conversations.get(requireNotNull(savedId))?.title)
            await("conversation.more").performClick()
            await("conversation.rename").performClick()
            await("chat.rename.input").performTextReplacement("    ")
            await("chat.rename.save").assertIsNotEnabled()
            await("chat.rename.input").performTextReplacement("照片 /storage/emulated/0/Camera")
            await("chat.rename.save").assertIsNotEnabled()
            await("chat.rename.input").performTextReplacement("Trip notes")
            await("chat.rename.save").performClick()
            compose.waitUntil(5_000) { !displayed("chat.rename.input") }
            assertEquals("Trip notes", container.conversations.get(savedId)?.title)
            assertEquals(savedId, container.uiPreferences.getString("selected-conversation", null))
            await("conversation.new").performClick()
            compose.waitUntil(15_000) {
                val nextId = container.uiPreferences.getString("selected-conversation", null)
                nextId != null && nextId != savedId && displayed("conversation.composer.input")
            }
            assertTrue(container.conversations.messages(requireNotNull(savedId)).any { it.text == "fixture reply" })
            await("global.shell.navigation.menu").performClick()
            await("global.drawer.search").performClick().performTextInput("Trip")
            await("global.drawer.session.$savedId").performClick()
            compose.waitUntil(10_000) {
                container.uiPreferences.getString("selected-conversation", null) == savedId &&
                    displayed("conversation.composer.input") &&
                    compose.onAllNodesWithText("fixture reply", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(5_000) {
                var hidden = false
                compose.runOnUiThread {
                    val insets = androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                    hidden = insets?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) != true
                }
                hidden
            }
            checkSettingsRecreation()
            assertFalse(runtime.mobileagent.observation.ScreenObservationRegistry.get(app).access.value.consent)
            assertNull(container.settings.webSearchSecretRef())
            await("conversation.context").performClick()
            val expected = "conversation-fixture · Local test"
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty()
            }
            await("conversation.context.model").assertTextEquals(expected)
            assertEquals(1, server.requests.size)
        }
    }
}
