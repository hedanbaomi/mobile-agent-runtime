// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import runtime.mobileagent.AppContainer
import runtime.mobileagent.R
import runtime.mobileagent.domain.AgentMode
import runtime.mobileagent.domain.Message
import runtime.mobileagent.domain.trpg.TrpgCheckpoint
import runtime.mobileagent.domain.trpg.TrpgJournalView
import runtime.mobileagent.domain.trpg.TrpgSession
import runtime.mobileagent.trpgMessageForDisplay

// Only offer a first-read retry after the conversation snapshot confirms TRPG mode.
internal class TrpgContentReadFailure(cause: Exception) : Exception(cause)

internal data class TrpgChatContent(
    val view: TrpgJournalView,
    val messages: List<Message>? = null,
    val checkpoints: List<TrpgCheckpoint>? = null,
)

/** One display per conversation. A late read or receipt must never roll back a newer revision. */
internal class TrpgSessionDisplay(private val conversationId: String) {
    var session by mutableStateOf<TrpgSession?>(null)
        private set
    var refreshFailed by mutableStateOf(false)
        private set
    var retryTick by mutableIntStateOf(0)
        private set

    fun retry() {
        refreshFailed = false
        retryTick++
    }

    fun publish(next: TrpgSession): Boolean {
        if (next.conversationId != conversationId || next.revision < (session?.revision ?: 0L)) return false
        session = next
        return true
    }

    fun latest(read: TrpgSession): TrpgSession {
        require(read.conversationId == conversationId)
        publish(read)
        return checkNotNull(session)
    }

    // An unconfined composition can resume on the IO worker without an explicit dispatcher.
    suspend fun refresh(load: () -> TrpgChatContent?, onLoaded: (TrpgChatContent) -> Unit) =
        withContext(Dispatchers.Main.immediate) {
            // A receipt may overtake the journal read while message or checkpoint data
            // is loading. Re-read the whole view once instead of losing the open panel's data.
            repeat(2) {
                val content = try {
                    withContext(Dispatchers.IO) { load() }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    refreshFailed = session != null || failure is TrpgContentReadFailure
                    return@withContext
                }
                if (content == null) {
                    session = null
                    refreshFailed = false
                    return@withContext
                }
                if (publish(content.view.session)) {
                    refreshFailed = false
                    onLoaded(content)
                    return@withContext
                }
            }
            refreshFailed = session != null
        }
}

internal fun loadTrpgChatContent(
    container: AppContainer,
    conversationId: String,
    includeMessages: Boolean,
    includeCheckpoints: Boolean,
): TrpgChatContent? {
    val conversation = container.conversations.get(conversationId) ?: return null
    val resolved = container.agents.resolveSnapshot(conversation.snapshotId)
    if (resolved.snapshot.mode != AgentMode.TRPG) return null
    return try {
        TrpgChatContent(
            view = container.trpg.journalView(conversationId),
            messages = if (includeMessages) {
                container.conversations.messagePage(conversationId, limit = 20).messages.map(::trpgMessageForDisplay)
            } else null,
            checkpoints = if (includeCheckpoints) container.trpgCheckpoints.list(conversationId) else null,
        )
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        throw TrpgContentReadFailure(failure)
    }
}

@Composable
internal fun TrpgRefreshRetry(chinese: Boolean, retry: () -> Unit) {
    TextButton(onClick = retry, modifier = Modifier.testTag("trpg.refresh.retry")) {
        AppLocalizedResources(if (chinese) "zh-CN" else "en-US") { Text(stringResource(R.string.trpg_refresh_retry)) }
    }
}
