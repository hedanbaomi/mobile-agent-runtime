// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** In-memory only. No Bundle, saved state, data-class stringification or cross-provider reuse. */
class SettingsEditDrafts {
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

    internal fun key(provider: String): String = if (searchOwner == provider) searchText else ""

    internal fun changeKey(provider: String, text: String) {
        searchOwner = provider.takeIf { text.isNotEmpty() }
        searchText = text
    }

    internal fun prompt(stored: String): String = editedPrompt ?: stored

    internal fun changePrompt(stored: String, text: String) {
        editedPrompt = text.takeIf { it != stored }
    }

    internal fun reconcile(state: SettingsUiState) {
        if (state.webSearchProviderId != searchOwner) changeKey(state.webSearchProviderId, "")
        if (!state.globalRootPromptUnlocked || editedPrompt == state.globalRootPrompt) editedPrompt = null
    }

    fun clearSearchKey() {
        searchOwner = null
        searchText = ""
    }

    fun clear() {
        clearSearchKey()
        editedPrompt = null
    }
}
