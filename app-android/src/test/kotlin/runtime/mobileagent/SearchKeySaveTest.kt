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
        }
    }

    @Test fun searchTokenHasTheSameLengthAndVisibleCharacterLimits() {
        assertTrue("~_+./-=".validSearchKey())
        assertTrue("x".repeat(4096).validSearchKey())
        for (invalid in listOf("", "x".repeat(4097), "a b", "a\nb", "test\u200b")) {
            assertFalse(invalid.validSearchKey())
        }
    }
}
