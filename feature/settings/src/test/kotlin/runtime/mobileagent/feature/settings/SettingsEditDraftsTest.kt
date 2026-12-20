// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SettingsEditDraftsTest {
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
}
