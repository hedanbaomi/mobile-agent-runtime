// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import runtime.mobileagent.data.ConversationCursor
import runtime.mobileagent.feature.chat.ChatSessionUi
import runtime.mobileagent.feature.chat.OlderChatTitles
import runtime.mobileagent.feature.chat.OlderTitleMatches

/** Main-thread state scoped to one host. The supplied page loader runs its database work off Main. */
internal class ChatTitleSearch(
    private val scope: CoroutineScope,
    private val start: () -> ConversationCursor?,
    private val read: suspend (String, ConversationCursor) -> Pair<List<ChatSessionUi>, ConversationCursor?>,
) : OlderChatTitles {
    override var result by mutableStateOf(OlderTitleMatches())
        private set
    private var job: Job? = null
    private var next: ConversationCursor? = null

    override fun search(query: String) {
        job?.cancel()
        val text = query.trim()
        next = if (text.isEmpty()) null else start()
        result = if (next == null) OlderTitleMatches() else OlderTitleMatches(query = text)
        fetch(debounce = true)
    }

    fun refresh() {
        if (result.query.isNotEmpty()) search(result.query)
    }

    fun refreshAfterRename(id: String, inLoadedPage: Boolean) {
        if (!inLoadedPage || result.sessions.any { it.id == id }) refresh()
    }

    override fun loadMore() {
        if (!result.loading) fetch(debounce = false)
    }

    private fun fetch(debounce: Boolean) {
        val cursor = next ?: return
        val before = result
        result = before.copy(loading = true, failed = false)
        job = scope.launch {
            try {
                if (debounce) delay(200)
                val (rows, following) = read(before.query, cursor)
                // Even a storage call that ignored cancellation cannot publish an older search.
                ensureActive()
                next = following
                result = before.copy(sessions = (before.sessions + rows).distinctBy { it.id },
                    loading = false, failed = false, more = following != null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                result = before.copy(loading = false, failed = true)
            }
        }
    }
}
