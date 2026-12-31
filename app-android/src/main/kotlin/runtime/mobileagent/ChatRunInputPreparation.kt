// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent

import runtime.mobileagent.domain.ChatImageUpload
import runtime.mobileagent.domain.Message
import runtime.mobileagent.feature.chat.ChatUiState

/** Each dialog authorizes only the exact composer that triggered this preflight. */
internal class ChatUnknownRetry(
    val runId: String,
    private val conversationId: String,
    private val revision: Long,
    private val text: String,
    val uploads: List<ChatImageUpload>,
) {
    fun matches(state: ChatUiState, inputRevision: Long, images: ChatImageDraft) =
        state.selectedSessionId == conversationId && !state.selectedSessionArchived && !state.streaming &&
            inputRevision == revision && state.input == text && images.uploads() == uploads
}

/** Applies the preflight outcome without admitting a new run on UNKNOWN or failure. */
internal suspend fun prepareChatRunInput(
    text: String,
    owner: ChatRunOwner,
    ui: ChatExecutionUi,
    sentInputRevision: Long = ui.inputRevision,
    prepare: suspend (onUserPersisted: (Message) -> Unit) -> ChatPreflightResult,
): ChatPreflightResult.Prepared? = with(ui) {
    val result = prepare { message ->
        imageDraft.persisted(owner.conversationId)
        publishRunState(owner, state.value.copy(messages = state.value.messages + messageUi(message)))
        if (inputRevision == sentInputRevision) saveRunDraft(owner)
    }
    if (result is ChatPreflightResult.Prepared) return@with result
    if (result is ChatPreflightResult.Failed) failRun(owner, result.failure)
    val persisted = result is ChatPreflightResult.Failed && result.userMessagePersisted
    val restore = !persisted && inputRevision == sentInputRevision
    publishRunState(owner, state.value.copy(streaming = false, input = if (restore) text else state.value.input))
    if (restore) saveRunDraft(owner)
    if (restore && result is ChatPreflightResult.Unknown && canProjectRun(owner)) {
        unknownRetry.value = ChatUnknownRetry(result.runId, owner.conversationId, sentInputRevision, text, imageDraft.uploads())
    }
    null
}
