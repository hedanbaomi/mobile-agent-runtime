// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import runtime.mobileagent.feature.chat.ChatSessionUi
import runtime.mobileagent.provider.SecretRedactor
import runtime.mobileagent.workspace.WorkspaceUiPresentation

internal const val MAX_CHAT_TITLE_LENGTH = 96

// Allow ordinary names such as “A/B 测试” while excluding recognizable local paths.
private val localPath = Regex("""(?i)(?:^|[\s:：(\[（])/[^/\s]|/(?:storage|sdcard|data|mnt|proc|system)/|[a-z]:[\\/]|\\\\""")

internal data class ChatTitleDraft(
    val sessionId: String,
    val original: String,
    val text: String,
    val saving: Boolean = false,
    val failed: Boolean = false,
) {
    val safe: Boolean get() = text.none { it.isISOControl() } &&
        !WorkspaceUiPresentation.containsSensitive(text) &&
        !text.trimStart().startsWith('/') && !localPath.containsMatchIn(text) && !text.contains("://") &&
        SecretRedactor.redact(text) == text
    val tooLong: Boolean get() = text.trim().length > MAX_CHAT_TITLE_LENGTH
    val canSave: Boolean get() = safe && !tooLong && text.isNotBlank() && text.trim() != original && !saving
}

/** Main-thread overlay scoped to one reload. A late list read cannot undo a committed rename. */
internal class ChatTitleChanges {
    private var inFlight: MutableMap<String, String>? = null

    fun begin() { inFlight = mutableMapOf() }
    fun clear() { inFlight = null }

    fun rename(rows: List<ChatSessionUi>, id: String, title: String): List<ChatSessionUi> {
        inFlight?.put(id, title)
        return rows.map { if (it.id == id) it.copy(title = title) else it }
    }

    fun merge(rows: List<ChatSessionUi>): List<ChatSessionUi> {
        val changes = inFlight?.takeIf { it.isNotEmpty() } ?: return rows
        return rows.map { row -> changes[row.id]?.let { row.copy(title = it) } ?: row }
    }
}

/** The editor never selects a conversation, creates a run or puts an unfinished title in saved state. */
internal class ChatTitleEditor(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val save: (String, String, String) -> Boolean,
    private val onRenamed: (String, String) -> Unit,
) {
    var draft by mutableStateOf<ChatTitleDraft?>(null)
        private set

    fun open(session: ChatSessionUi) {
        if (draft == null) draft = ChatTitleDraft(session.id, session.title, session.title)
    }

    fun change(value: String) {
        if (draft?.saving == false) draft = draft?.copy(text = value, failed = false)
    }

    fun dismiss() {
        if (draft?.saving != true) draft = null
    }

    fun confirm() {
        val edit = draft?.takeIf { it.canSave } ?: return
        val title = edit.text.trim()
        draft = edit.copy(saving = true)
        scope.launch {
            val saved = try {
                withContext(dispatcher) { save(edit.sessionId, edit.original, title) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (saved) {
                onRenamed(edit.sessionId, title)
                draft = null
            } else draft = edit.copy(failed = true)
        }
    }
}
