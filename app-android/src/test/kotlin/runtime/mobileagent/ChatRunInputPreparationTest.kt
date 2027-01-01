// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent

import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import runtime.mobileagent.domain.*
import runtime.mobileagent.feature.chat.*
import runtime.mobileagent.knowledge.Citation

class ChatRunInputPreparationTest {
    @Test fun unknownOutcomeRestoresDraftAndRequiresExplicitRetry() = runBlocking {
        val ui = Projection()
        val result = prepareChatRunInput("draft", ui.owner, ui) { ChatPreflightResult.Unknown("prior-run") }
        assertNull(result)
        assertEquals("prior-run", ui.unknownRetry.value?.runId)
        assertEquals("draft", ui.state.value.input)
        assertFalse(ui.state.value.streaming)
        assertEquals(1, ui.draftSaves)
    }

    @Test fun unknownRetryRequiresSameSessionRevisionAndImageObjects() = runBlocking {
        val ui = Projection()
        fun image() = ChatImageUpload("GIF89a".toByteArray(), "image/gif")
        val original = image()
        ui.imageDraft.adopt(ui.owner.conversationId, listOf(original), emptyList())
        prepareChatRunInput("A", ui.owner, ui) { ChatPreflightResult.Unknown("prior-run") }
        val prompt = checkNotNull(ui.unknownRetry.value)
        val state = ui.state.value
        assertTrue(prompt.matches(state, ui.inputRevision, ui.imageDraft))
        assertSame(original, prompt.uploads.single())
        assertFalse(prompt.matches(state.copy(selectedSessionId = "other"), ui.inputRevision, ui.imageDraft))
        assertFalse(prompt.matches(state.copy(input = ""), ui.inputRevision, ui.imageDraft))
        assertFalse(prompt.matches(state, ui.inputRevision + 1, ui.imageDraft))
        ui.imageDraft.adopt(ui.owner.conversationId, listOf(image()), emptyList())
        assertFalse(prompt.matches(state, ui.inputRevision, ui.imageDraft))
        ui.imageDraft.clear()
        assertFalse(prompt.matches(state, ui.inputRevision, ui.imageDraft))
    }

    @Test fun lateUnknownCannotProjectIntoAnotherSelectedConversation() = runBlocking {
        val ui = Projection()
        prepareChatRunInput("old draft", ui.owner, ui) {
            ui.state.value = ChatUiState(selectedSessionId = "other", input = "new draft")
            ChatPreflightResult.Unknown("prior-run")
        }
        assertNull(ui.unknownRetry.value)
        assertEquals("new draft", ui.state.value.input)
        assertEquals(0, ui.draftSaves)
    }

    @Test fun failedPersistedUserDoesNotRestoreAlreadyConsumedDraft() = runBlocking {
        val ui = Projection()
        ui.state.value = ui.state.value.copy(input = "")
        prepareChatRunInput("sent draft", ui.owner, ui) {
            ChatPreflightResult.Failed(IllegalStateException("configuration"), userMessagePersisted = true)
        }
        assertEquals("", ui.state.value.input)
        assertEquals("configuration", ui.state.value.error)
        assertEquals(0, ui.draftSaves)
    }

    @Test fun rejectedBeforeUserPersistenceRestoresDraft() = runBlocking {
        val ui = Projection()
        prepareChatRunInput("saved draft", ui.owner, ui) {
            ChatPreflightResult.Failed(IllegalStateException("admission"), userMessagePersisted = false)
        }
        assertEquals("saved draft", ui.state.value.input)
        assertEquals(1, ui.draftSaves)
    }

    @Test fun nextEditSurvivesEveryPreflightRejectionEvenWhenExplicitlyCleared() = runBlocking {
        val outcomes = listOf(
            ChatPreflightResult.Unknown("prior-run"),
            ChatPreflightResult.MissingConversation,
            ChatPreflightResult.Failed(IllegalStateException("admission"), userMessagePersisted = false),
        )
        for (outcome in outcomes) for (next in listOf("B", "")) {
            val ui = Projection()
            prepareChatRunInput("A", ui.owner, ui) {
                ui.edit("B")
                if (next.isEmpty()) ui.edit("")
                outcome
            }
            assertEquals(next, ui.state.value.input)
            assertEquals(next, ui.savedInput)
            assertFalse(ui.state.value.streaming)
            assertNull(ui.unknownRetry.value)
        }
    }

    @Test fun persistedMessageConsumesItsImagesButLeavesTheNextDraftOnBindingFailure() = runBlocking {
        val ui = Projection()
        val upload = ChatImageUpload("GIF89a".toByteArray(), "image/gif")
        ui.imageDraft.adopt(ui.owner.conversationId, listOf(upload), emptyList())
        prepareChatRunInput("A", ui.owner, ui) { persisted ->
            ui.edit("B")
            persisted(Message("id", ui.owner.conversationId, role = MessageRole.USER, text = "A",
                status = "completed", createdAt = "2026-10-10T00:00:00Z"))
            assertEquals("B", ui.state.value.input)
            assertEquals("B", ui.savedInput)
            ChatPreflightResult.Failed(IllegalStateException("binding"), userMessagePersisted = true)
        }
        assertEquals("A", ui.state.value.messages.single().text)
        assertTrue(ui.imageDraft.uploads().isEmpty())
        assertEquals("B", ui.state.value.input)
        assertEquals("B", ui.savedInput)
    }

    private class Projection : ChatExecutionUi {
        val owner = ChatRunOwner("run", "conversation", 1)
        override val state = mutableStateOf(ChatUiState(selectedSessionId = owner.conversationId, streaming = true))
        override val unknownRetry = mutableStateOf<ChatUnknownRetry?>(null)
        override var inputRevision = 0L
        override val citations = emptyMap<String, Pair<Citation, String>>()
        override val imageDraft = ChatImageDraft(state)
        override val requestPreviews = ChatRequestPreviews()
        var draftSaves = 0
        var savedInput: String? = null
        fun edit(text: String) {
            inputRevision++
            state.value = state.value.copy(input = text)
            saveRunDraft(owner)
        }
        override fun canProjectRun(owner: ChatRunOwner) = this.owner == owner && state.value.selectedSessionId == owner.conversationId
        override fun publishRunState(owner: ChatRunOwner, next: ChatUiState) { if (canProjectRun(owner)) state.value = next }
        override fun saveRunDraft(owner: ChatRunOwner) {
            if (!canProjectRun(owner)) return
            draftSaves++
            savedInput = state.value.input
        }
        override fun failRun(owner: ChatRunOwner, failure: Exception) = publishRunState(owner, state.value.copy(error = failure.message))
        override fun messageUi(message: Message): ChatMessageUi = ChatMessageUi(message.id, message.role.name, message.text)
        override fun citationUis(source: Map<String, Pair<Citation, String>>): List<ChatCitationUi> = error("unexpected citations")
        override fun publishRunCitations(owner: ChatRunOwner, source: Map<String, Pair<Citation, String>>) = error("unexpected citations")
        override suspend fun refreshMessages(owner: ChatRunOwner) = error("unexpected refresh")
        override fun compactionUi(record: ContextCompactionRecord): ChatCompactionUi = error("unexpected compaction")
        override fun reloadChat(preserveTerminalStatus: Boolean) = error("unexpected reload")
    }
}
