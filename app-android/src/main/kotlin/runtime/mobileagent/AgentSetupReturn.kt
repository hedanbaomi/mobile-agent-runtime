// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.withResumed

/** One editor can request a return to chat. Neither the Activity nor a later editor owns it. */
internal class AgentSetupReturn {
    private var guidedToken: Long? = null
    var pending by mutableStateOf<String?>(null)
        private set

    fun start(editorToken: Long) {
        guidedToken = editorToken
    }

    fun saved(editorToken: Long, agentId: String?) {
        if (guidedToken == editorToken) {
            guidedToken = null
            pending = agentId
        }
    }

    fun clear() {
        guidedToken = null
        pending = null
    }

    fun discard(expected: String): Boolean {
        if (pending != expected) return false
        pending = null
        return true
    }

    suspend fun deliver(lifecycle: Lifecycle, expected: String, accept: () -> Boolean) {
        lifecycle.withResumed {
            if (pending == expected && accept()) discard(expected)
        }
    }
}

internal fun AgentsViewModel.openGuidedEditor() {
    if (saving.value || state.value.editor != null || setupReturn.pending != null) return
    openEditor(null)
    if (state.value.editor != null) setupReturn.start(editorSessionToken())
}
