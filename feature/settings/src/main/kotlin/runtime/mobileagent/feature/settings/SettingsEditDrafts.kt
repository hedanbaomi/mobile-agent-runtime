// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class PromptWriteFeedback(val message: Int?) {
    IDLE(null),
    WRITING(R.string.sett_root_prompt_writing),
    SAVED(R.string.sett_root_prompt_saved),
    FAILED(R.string.sett_root_prompt_failed),
}

/** In-memory only. No Bundle, saved state, data-class stringification or cross-provider reuse. */
class SettingsEditDrafts(private val onSearchDraftChanged: () -> Unit = {}) {
    private val write = mutableStateOf(false)
    val writing: androidx.compose.runtime.State<Boolean> get() = write

    /** Call on Main before dispatch, so even a back press in the same frame sees the write. */
    fun beginWrite(): Boolean {
        if (write.value) return false
        write.value = true
        return true
    }

    fun endWrite() {
        write.value = false
    }

    private var searchOwner by mutableStateOf<String?>(null)
    private var searchText by mutableStateOf("")
    private var editedPrompt by mutableStateOf<String?>(null)

    var promptFeedback by mutableStateOf(PromptWriteFeedback.IDLE)
        private set

    fun beginPromptWrite(): Boolean {
        if (!beginWrite()) return false
        promptFeedback = PromptWriteFeedback.WRITING
        return true
    }

    fun finishPromptWrite(result: PromptWriteFeedback) {
        if (result == PromptWriteFeedback.SAVED) editedPrompt = null
        promptFeedback = result
        endWrite()
    }

    internal fun key(provider: String): String = if (searchOwner == provider) searchText else ""

    internal fun changeKey(provider: String, text: String) {
        // Ignore late IME events while the submitted draft is being written.
        if (writing.value || key(provider) == text) return
        onSearchDraftChanged()
        searchOwner = provider.takeIf { text.isNotEmpty() }
        searchText = text
    }

    internal fun prompt(stored: String): String = editedPrompt ?: stored

    internal fun changePrompt(stored: String, text: String) {
        if (promptFeedback == PromptWriteFeedback.WRITING) return
        promptFeedback = PromptWriteFeedback.IDLE
        editedPrompt = text.takeIf { it != stored }
    }

    internal fun reconcile(state: SettingsUiState) {
        if (state.webSearchProviderId != searchOwner) clearSearchKey()
        if (!state.globalRootPromptUnlocked || editedPrompt == state.globalRootPrompt) editedPrompt = null
    }

    fun clearSearchKey() {
        searchOwner = null
        searchText = ""
    }

    fun clear() {
        onSearchDraftChanged()
        clearSearchKey()
        if (promptFeedback != PromptWriteFeedback.WRITING) promptFeedback = PromptWriteFeedback.IDLE
        editedPrompt = null
    }
}
