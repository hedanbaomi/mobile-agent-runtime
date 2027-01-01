// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SettingsEditDraftsTest {
    @Test
    fun onlyActualEditsAndDiscardInvalidateFeedback() {
        var changes = 0
        val drafts = SettingsEditDrafts { changes++ }
        drafts.changeKey("exa", "test-only")
        drafts.changeKey("exa", "test-only")
        drafts.beginWrite()
        drafts.changeKey("exa", "late")
        assertEquals("test-only", drafts.key("exa"))
        drafts.clearSearchKey()
        drafts.endWrite()
        drafts.reconcile(SettingsUiState(webSearchProviderId = "exa"))
        assertEquals(1, changes)
        drafts.changeKey("exa", "replacement")
        drafts.changeKey("exa", "")
        drafts.clear()
        assertEquals(4, changes)
    }

    @Test
    fun clearSearchKeyClearsOnlySearchDraftAndPreservesPromptDraft() {
        val drafts = SettingsEditDrafts()
        drafts.changeKey("tavily", "invalid key with spaces")
        drafts.changePrompt("stored", "edited prompt")

        assertEquals("invalid key with spaces", drafts.key("tavily"))
        assertEquals("", drafts.key("brave"))
        assertEquals("edited prompt", drafts.prompt("stored"))

        drafts.clearSearchKey()
        assertEquals("", drafts.key("tavily"))
        assertEquals("edited prompt", drafts.prompt("stored"))
    }

    @Test
    fun reconcileClearsSearchKeyWhenProviderChanges() {
        val drafts = SettingsEditDrafts()
        drafts.changeKey("tavily", "draft-secret")
        drafts.reconcile(SettingsUiState(webSearchProviderId = "exa"))
        assertEquals("", drafts.key("tavily"))
        assertEquals("", drafts.key("exa"))
    }

    @Test
    fun failedPromptWriteRetainsDraftAndSuccessOnlyClearsPrompt() {
        val drafts = SettingsEditDrafts()
        drafts.changeKey("brave", "search draft")
        drafts.changePrompt("stored", "edited")
        drafts.beginPromptWrite()
        drafts.changePrompt("stored", "late edit")
        drafts.finishPromptWrite(PromptWriteFeedback.FAILED)
        assertEquals("edited", drafts.prompt("stored"))

        drafts.beginPromptWrite()
        drafts.finishPromptWrite(PromptWriteFeedback.SAVED)
        assertEquals("normalized", drafts.prompt("normalized"))
        assertEquals("search draft", drafts.key("brave"))
        drafts.changePrompt("normalized", "next")
        assertEquals(PromptWriteFeedback.IDLE, drafts.promptFeedback)
    }
}
