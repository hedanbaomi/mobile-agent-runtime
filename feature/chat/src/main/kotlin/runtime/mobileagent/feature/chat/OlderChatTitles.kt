// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

/** Ephemeral, drawer-only search. Normal history, its cursor and drafts stay independent. */
interface OlderChatTitles {
    val result: OlderTitleMatches
    fun search(query: String)
    fun loadMore()
}

data class OlderTitleMatches(
    val query: String = "",
    val sessions: List<ChatSessionUi> = emptyList(),
    val loading: Boolean = false,
    val more: Boolean = false,
    val failed: Boolean = false,
)
