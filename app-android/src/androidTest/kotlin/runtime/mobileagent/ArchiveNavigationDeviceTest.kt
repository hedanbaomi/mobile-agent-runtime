// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertTextContains
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.domain.AgentProfile
import runtime.mobileagent.domain.ApiFormat
import runtime.mobileagent.domain.LocalePreference
import runtime.mobileagent.domain.MessageRole
import runtime.mobileagent.domain.ModelProfile
import runtime.mobileagent.domain.ModelRole
import runtime.mobileagent.domain.ProviderProfile
import runtime.mobileagent.ui.AppRoutes
import runtime.mobileagent.ui.MainApp

/** Real app navigation, shell-owned ChatViewModel and SQLite; no Send or provider request. */
class ArchiveNavigationDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    @Test
    fun wideDrawerDoesNotSelectOrCreateChatsBeforeAnUnsavedEditIsDiscarded() {
        val app = compose.activity.application as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        val suffix = UUID.randomUUID().toString()
        val originalLocale = container.settings.locale()
        val previousConversation = container.uiPreferences.getString("selected-conversation", null)
        val previousAgent = container.uiPreferences.getString("selected-agent", null)
        val provider = ProviderProfile("edit-provider-$suffix", "Edit", ApiFormat.OPENAI_COMPATIBLE,
            "https://example.invalid/v1", secretRef = "absent-edit-$suffix", revision = 1)
        container.profiles.createProvider(provider)
        val model = ModelProfile("edit-model-$suffix", provider.id, ModelRole.CHAT, "fixture",
            setOf("stream"), contextLimit = 4096, outputLimit = 512, revision = 1)
        container.profiles.createModel(model)
        val agent = container.agents.saveWithPrompt(AgentProfile("edit-agent-$suffix", "Source", "pending",
            model.id, revision = 0), "Synthetic navigation fixture.")
        val snapshot = container.agents.createSnapshot(agent.id)
        val active = container.conversations.create(snapshot.id, "Active")
        val other = container.conversations.create(snapshot.id, "Other")
        val sessions = container.conversations.listActive().map { it.id }
        try {
            container.settings.setLocale(LocalePreference.ZH_CN)
            container.uiPreferences.edit().putString("selected-conversation", active.id).putString("selected-agent", agent.id).apply()
            compose.runOnUiThread { ViewModelProvider(compose.activity)[ShellViewModel::class.java].setRoute(AppRoutes.AGENTS) }
            val width = compose.activity.resources.displayMetrics.widthPixels
            compose.setContent {
                CompositionLocalProvider(LocalDensity provides Density(width.toFloat() / 820)) {
                    Box(Modifier.width(800.dp).fillMaxHeight()) { MainApp() }
                }
            }
            compose.onNodeWithTag("global.drawer.permanent").assertIsDisplayed()
            compose.onNodeWithTag("agents.new").performClick()
            compose.onNodeWithTag("agents.editor.name").performTextReplacement("Unsaved name")
            compose.onNodeWithTag("global.drawer.new").assertIsEnabled().performClick()
            compose.onNodeWithText("继续编辑").assertIsDisplayed().performClick()
            compose.onNodeWithTag("agents.editor.name").assertTextContains("Unsaved name")
            assertEquals(sessions, container.conversations.listActive().map { it.id })
            val tag = "global.drawer.session.${other.id}"
            compose.onNodeWithTag("global.drawer").performScrollToNode(hasTestTag(tag))
            compose.onNodeWithTag(tag).performClick()
            compose.onNodeWithText("继续编辑").assertIsDisplayed().performClick()
            assertEquals(active.id, container.uiPreferences.getString("selected-conversation", null))
            compose.onNodeWithTag("agents.editor.name").assertTextContains("Unsaved name")
            compose.onNodeWithTag(tag).performClick()
            compose.onNodeWithText("放弃并离开").assertIsDisplayed().performClick()
            compose.waitUntil(15_000) { compose.onNodeWithTag("conversation.composer.input").isDisplayed() }
            assertEquals(other.id, container.uiPreferences.getString("selected-conversation", null))
            assertEquals(sessions, container.conversations.listActive().map { it.id })
        } finally {
            container.settings.setLocale(originalLocale)
            container.uiPreferences.edit().putString("selected-conversation", previousConversation).putString("selected-agent", previousAgent).apply()
        }
    }

    @Test
    fun settingsArchiveViewRemainsReadOnlyAndRestoreReturnsConversationToActiveDrawer() {
        val app = compose.activity.application as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        val suffix = UUID.randomUUID().toString()
        val originalLocale = container.settings.locale()
        val previousConversation = container.uiPreferences.getString("selected-conversation", null)
        val previousAgent = container.uiPreferences.getString("selected-agent", null)
        val provider = ProviderProfile("archive-nav-provider-$suffix", "Archive navigation fixture",
            ApiFormat.OPENAI_COMPATIBLE, "https://example.invalid/v1", secretRef = "absent-archive-$suffix", revision = 1)
        container.profiles.createProvider(provider)
        val model = ModelProfile("archive-nav-model-$suffix", provider.id, ModelRole.CHAT, "fixture",
            setOf("stream"), contextLimit = 4096, outputLimit = 512, revision = 1)
        container.profiles.createModel(model)
        val agent = container.agents.saveWithPrompt(AgentProfile("archive-nav-agent-$suffix", "Archive navigation fixture",
            "pending", model.id, revision = 0), "Synthetic navigation fixture.")
        val snapshot = container.agents.createSnapshot(agent.id)
        val active = container.conversations.create(snapshot.id, "Active fixture $suffix")
        val archived = container.conversations.create(snapshot.id, "Archived fixture $suffix")
        val message = container.conversations.append(archived.id, MessageRole.USER, "Retain this archived transcript.")
        assertTrue(container.conversations.setArchived(archived.id, true))
        try {
            container.settings.setLocale(LocalePreference.ZH_CN)
            container.uiPreferences.edit().putString("selected-conversation", active.id).putString("selected-agent", agent.id).apply()
            compose.runOnUiThread {
                ViewModelProvider(compose.activity)[ShellViewModel::class.java].setRoute(AppRoutes.SETTINGS)
            }
            compose.setContent {
                MaterialTheme {
                    Box(Modifier.width(360.dp).fillMaxHeight()) { MainApp() }
                }
            }
            compose.onNodeWithTag("settings.open.backup").performScrollTo().performClick()
            compose.onNodeWithTag("settings.archived_conversations").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithTag("settings.archive.list")
                .performScrollToNode(hasTestTag("settings.archive.view.${archived.id}"))
            compose.onNodeWithTag("settings.archive.view.${archived.id}").assertIsDisplayed().performClick()
            compose.waitUntil(15_000) { compose.onNodeWithTag("conversation.archive.restore").isDisplayed() }
            compose.onNodeWithTag("conversation.composer.input").assertIsNotEnabled()
            compose.onNodeWithTag("conversation.composer.send").assertIsNotEnabled()
            assertTrue(container.conversations.get(archived.id)!!.archived)
            assertEquals(listOf(message), container.conversations.messages(archived.id))
            compose.onNodeWithTag("conversation.archive.restore").assertIsDisplayed().performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodes(hasTestTag("conversation.composer.input") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("conversation.composer.input").assertIsEnabled()
            assertFalse(container.conversations.get(archived.id)!!.archived)
            assertTrue(container.conversations.listActive().any { it.id == archived.id })
            assertFalse(container.conversations.listArchived().any { it.id == archived.id })
            assertEquals(listOf(message), container.conversations.messages(archived.id))
            compose.onNodeWithTag("global.shell.navigation.menu").performClick()
            compose.onNodeWithTag("global.drawer")
                .performScrollToNode(hasTestTag("global.drawer.session.${archived.id}"))
            compose.onNodeWithTag("global.drawer.session.${archived.id}").assertIsDisplayed()
        } finally {
            container.settings.setLocale(originalLocale)
            container.uiPreferences.edit().putString("selected-conversation", previousConversation).putString("selected-agent", previousAgent).apply()
        }
    }

    @Test
    fun workspacePickerOverlayCancelsPendingWiredAdbPairingOnSettingsRoute() {
        val app = compose.activity.application as MobileAgentApp
        app.ensureHostInitialized()
        val container = app.container
        val suffix = UUID.randomUUID().toString()
        val originalLocale = container.settings.locale()
        val previousConversation = container.uiPreferences.getString("selected-conversation", null)
        val previousAgent = container.uiPreferences.getString("selected-agent", null)
        val fakeAuthority = FakeSettingsAuthorityPort()
        registerSettingsAuthorityPortProvider(app, SettingsAuthorityPortProvider { fakeAuthority })
        val provider = ProviderProfile("overlay-provider-$suffix", "Overlay", ApiFormat.OPENAI_COMPATIBLE,
            "https://example.invalid/v1", secretRef = "absent-overlay-$suffix", revision = 1)
        container.profiles.createProvider(provider)
        val model = ModelProfile("overlay-model-$suffix", provider.id, ModelRole.CHAT, "fixture",
            setOf("stream"), contextLimit = 4096, outputLimit = 512, revision = 1)
        container.profiles.createModel(model)
        val agent = container.agents.saveWithPrompt(AgentProfile("overlay-agent-$suffix", "Overlay Agent", "pending",
            model.id, revision = 0), "Synthetic overlay pairing fixture.")
        val snapshot = container.agents.createSnapshot(agent.id)
        val active = container.conversations.create(snapshot.id, "Overlay Active")
        try {
            container.settings.setLocale(LocalePreference.ZH_CN)
            container.uiPreferences.edit().putString("selected-conversation", active.id).putString("selected-agent", agent.id).apply()
            compose.runOnUiThread { ViewModelProvider(compose.activity)[ShellViewModel::class.java].setRoute(AppRoutes.SETTINGS) }
            val width = compose.activity.resources.displayMetrics.widthPixels
            compose.setContent {
                CompositionLocalProvider(LocalDensity provides Density(width.toFloat() / 820)) {
                    Box(Modifier.width(800.dp).fillMaxHeight()) { MainApp() }
                }
            }
            compose.onNodeWithTag("global.drawer.permanent").assertIsDisplayed()
            compose.waitUntil(15_000) {
                val chat = ViewModelProvider(compose.activity)[ChatViewModel::class.java].state.value
                !chat.loading && chat.agents.any { it.id == agent.id }
            }
            compose.onNodeWithTag("settings.phone.channel").performScrollTo().performClick()

            // Opening WorkspacePicker without an active pairing token must not spuriously cancel.
            val cancelsWhileIdle = fakeAuthority.cancelCalls
            val workspaceTag = "global.drawer.agent.workspace.${agent.id}"
            compose.onNodeWithTag("global.drawer").performScrollToNode(hasTestTag(workspaceTag))
            compose.onNodeWithTag(workspaceTag).performClick()
            compose.onNodeWithTag("global.workspace.picker").assertIsDisplayed()
            compose.runOnIdle { assertEquals(cancelsWhileIdle, fakeAuthority.cancelCalls) }
            compose.onNodeWithTag("global.shell.navigation.back").performClick()

            // Starting wired ADB pairing and then covering SettingsRoute with WorkspacePicker must cancel it.
            compose.onNodeWithTag("settings.authority.wired_adb").performScrollTo()
            compose.onNodeWithTag("settings.authority.wired_adb.primary").performClick()
            compose.onNodeWithTag("settings.wired_adb.pairing").performScrollTo().assertIsDisplayed()
            val cancelsAfterStart = fakeAuthority.cancelCalls

            compose.onNodeWithTag("global.drawer").performScrollToNode(hasTestTag(workspaceTag))
            compose.onNodeWithTag(workspaceTag).performClick()
            compose.onNodeWithTag("global.workspace.picker").assertIsDisplayed()
            compose.waitUntil(5_000) { fakeAuthority.cancelCalls > cancelsAfterStart }

            compose.onNodeWithTag("global.shell.navigation.back").performClick()
            compose.onNodeWithTag("settings.wired_adb.pairing").assertDoesNotExist()
            compose.onNodeWithTag("settings.wired_adb.pairing.status").performScrollTo().assertIsDisplayed()
        } finally {
            registerSettingsAuthorityPortProvider(app, app.container)
            container.settings.setLocale(originalLocale)
            container.uiPreferences.edit().putString("selected-conversation", previousConversation).putString("selected-agent", previousAgent).apply()
        }
    }
}
