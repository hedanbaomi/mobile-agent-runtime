// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import runtime.mobileagent.feature.settings.SearchSaveFeedback

class SearchKeySaveTest {
    @Test fun successfulFeedbackExpiresWhenTheSavedProviderOrRevisionChanges() {
        val saved = SearchSettingsSnapshot("brave", 7L, configured = true, enabled = true)
        val success = SearchSaveFeedback.SAVED
        assertEquals(success, success.forSnapshot(saved, saved))
        for (next in listOf(saved.copy(providerId = "exa"), saved.copy(revision = 8L), saved.copy(enabled = false))) {
            assertEquals(SearchSaveFeedback.NONE, success.forSnapshot(saved, next))
            assertEquals(SearchSaveFeedback.SAVING, SearchSaveFeedback.SAVING.forSnapshot(saved, next))
            assertEquals(SearchSaveFeedback.UPDATING, SearchSaveFeedback.UPDATING.forSnapshot(saved, next))
        }
    }

    @Test fun lateCompletionCannotReplaceNewerFactsOrShowFeedbackForAnotherProvider() {
        val saved = SearchSettingsSnapshot("exa", 8L, configured = true, enabled = true)
        val success = SearchSaveFeedback.SAVED
        assertEquals(success, success.forCompletion("exa", 7L, saved.copy(revision = 7L)))
        assertEquals(success, success.forCompletion("exa", 7L, saved))
        assertEquals(SearchSaveFeedback.NONE, success.forCompletion("exa", 7L, saved.copy(revision = 9L)))
        assertEquals(SearchSaveFeedback.NONE, success.forCompletion("exa", 7L, saved.copy(enabled = false)))
        for (result in listOf(success, SearchSaveFeedback.CHANGED, SearchSaveFeedback.FAILED)) {
            assertEquals(SearchSaveFeedback.NONE, result.forCompletion("brave", 7L, saved))
        }
    }

    @Test fun bindingUpdatesCannotReplaceNewerFactsOrOutliveTheDisplayedVersion() {
        val before = SearchSettingsSnapshot("exa", 7L, configured = true, enabled = true)
        val disabled = before.copy(revision = 8L, enabled = false)
        assertEquals(disabled, disabled.unlessSuperseded(before, before))
        assertEquals(disabled, disabled.unlessSuperseded(before, disabled))
        assertNull(disabled.unlessSuperseded(before, disabled.copy(revision = 9L)))
        assertNull(disabled.unlessSuperseded(before, before.copy(providerId = "brave")))
        assertNull(before.copy(configured = false).targetFor("exa", requireKey = true))
        assertEquals(SearchSaveFeedback.DISABLED, bindingFeedback(false).forSnapshot(disabled, disabled))
        assertEquals(SearchSaveFeedback.NONE, bindingFeedback(false).forSnapshot(disabled, before))
    }

    @Test fun searchTokenHasTheSameLengthAndVisibleCharacterLimits() {
        assertTrue("~_+./-=".validSearchKey())
        assertTrue("x".repeat(4096).validSearchKey())
        for (invalid in listOf("", "x".repeat(4097), "a b", "a\nb", "test\u200b")) {
            assertFalse(invalid.validSearchKey())
        }
    }
}
