// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import runtime.mobileagent.feature.providers.ProviderCardUi
import runtime.mobileagent.feature.providers.ProvidersActions
import runtime.mobileagent.feature.providers.ProvidersScreen
import runtime.mobileagent.feature.providers.ProvidersUiState
import runtime.mobileagent.ui.AppLocalizedResources

class ModelServiceFinderUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComposeTestHostActivity>()

    private fun node(tag: String) = compose.onNodeWithTag(tag)
    private val cards = (1..30).map {
        ProviderCardUi("service-$it", "Same name", "https://host$it.example/v1", "OPENAI_COMPATIBLE", modelCount = it)
    }

    @Test fun filteringOnlyChangesSelectionAfterAnExplicitTap() {
        var state by mutableStateOf(ProvidersUiState(
            providers = cards, selectedProviderId = cards.first().id, language = "en-US",
            modelIdsByProvider = cards.associate { it.id to listOf("common", "model-${it.id}") },
        ))
        val picks = mutableListOf<String>()
        var sideEffects = 0
        compose.setContent {
            AppLocalizedResources(state.language) {
                MaterialTheme {
                    ProvidersScreen(state, ProvidersActions(
                        onSelectProvider = { picks += it; state = state.copy(selectedProviderId = it) },
                        onSave = { sideEffects++ }, onProbe = { sideEffects++ }, onTestConnection = { sideEffects++ },
                        onOpenEditor = { sideEffects++ },
                    ), showPageTitle = false)
                }
            }
        }
        compose.onNodeWithText("1 model").assertIsDisplayed()
        compose.onNodeWithText("2 models").assertIsDisplayed()
        node("provider.find").performClick()
        val field = node("provider.find.query")
        field.performClick().performTextReplacement("ＭＯＤＥＬ_service 30")
        field.performImeAction()
        field.assertIsNotFocused()
        val result = node("provider.find.result.service-30")
        result.assertTextContains("host30.example").assertTextContains("model-service-30")
            .assertTextContains("#30 Same name")
        node("provider.find.result.service-1").assertDoesNotExist()
        compose.runOnIdle { assertEquals(emptyList<String>(), picks) }
        result.performScrollTo().assertIsDisplayed().performClick()
        node("providers.row.service-30").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { assertEquals(listOf("service-30"), picks) }

        node("provider.find").performClick()
        field.performTextReplacement("not-present")
        node("provider.find.empty").assertIsDisplayed()
        node("provider.find.clear").performClick()
        node("provider.find.empty").assertDoesNotExist()
        field.performTextReplacement("host10.example")
        node("provider.find.result.service-10").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(providers = cards.filterNot { it.id == "service-10" }, language = "zh-CN") }
        node("provider.find.empty").assertTextContains("没有找到", substring = true)
        node("provider.find.cancel").performClick()
        node("provider.find").performClick()
        field.assertTextContains("")
        node("provider.find.result.service-1").assertExists()
        node("provider.find.cancel").performClick()
        compose.runOnIdle {
            assertEquals(listOf("service-30"), picks)
            assertEquals(0, sideEffects)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun aSavedProviderIsVisibleAndEnterOnlyFinishesTheQuery() {
        var current by mutableStateOf("service-30")
        compose.setContent {
            MaterialTheme {
                ProvidersScreen(
                    ProvidersUiState(providers = cards, selectedProviderId = current, language = "en-US"),
                    ProvidersActions(onSelectProvider = { current = it }), showPageTitle = false,
                )
            }
        }
        node("providers.row.service-30").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { current = "service-2" }
        node("providers.row.service-2").assertIsDisplayed().assertIsSelected()
        node("provider.find").performClick()
        val field = node("provider.find.query")
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            field.performClick().performTextReplacement("host29.example")
            field.performKeyInput { pressKey(key) }
            field.assertIsNotFocused().assertTextContains("host29.example")
            node("provider.find.result.service-29").assertIsDisplayed()
            compose.runOnIdle { assertEquals("service-2", current) }
        }
        field.performClick().performTextReplacement("host29.example\n")
        field.assertIsNotFocused().assertTextContains("host29.example")
        node("provider.find.result.service-29").assertIsDisplayed()
        compose.runOnIdle { assertEquals("service-2", current) }
    }

    @Test fun aLargeCountAndKeyStatusStayVisibleWithLargeText() {
        val card = cards.first().copy(secretConfigured = true, modelCount = 1234)
        compose.setContent {
            AppLocalizedResources("en-US") {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    Box(Modifier.width(240.dp)) {
                        ProvidersScreen(ProvidersUiState(
                            providers = listOf(card), selectedProviderId = card.id, language = "en-US",
                        ), showPageTitle = false)
                    }
                }
            }
        }
        for (label in listOf("1234 models", "Key configured")) {
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            val last = layout.lineCount - 1
            // A paragraph may use the parent's available width even when the glyphs fit.
            // Check the rendered lines and every character against the actual text box.
            val details = "$label size=${layout.size} paragraph=${layout.multiParagraph.width} " +
                "right=${layout.getLineRight(last)} end=${layout.getLineEnd(last)}/${label.length}"
            assertFalse(details, layout.didOverflowHeight)
            assertEquals(details, label.length, layout.getLineEnd(last))
            for (line in 0..last) {
                assertFalse(details, layout.isLineEllipsized(line))
                assertTrue(details, layout.getLineLeft(line) >= -0.5f)
                assertTrue(details, layout.getLineRight(line) <= layout.size.width + 0.5f)
            }
            for (offset in label.indices) {
                val bounds = layout.getBoundingBox(offset)
                assertTrue("$details char=$offset $bounds",
                    bounds.left >= -0.5f && bounds.right <= layout.size.width + 0.5f &&
                        bounds.top >= -0.5f && bounds.bottom <= layout.size.height + 0.5f)
            }
        }
    }

    @Test fun theFirstFewProvidersStayCompactAndTheCountFollowsLanguage() {
        val state = ProvidersUiState(providers = cards.take(2), selectedProviderId = cards.first().id)
        compose.setContent {
            AppLocalizedResources("zh-CN") { MaterialTheme { ProvidersScreen(state, showPageTitle = false) } }
        }
        node("provider.find").assertDoesNotExist()
        compose.onNodeWithText("1 个模型").assertIsDisplayed()
        compose.onNodeWithText("2 个模型").assertIsDisplayed()
    }
}
