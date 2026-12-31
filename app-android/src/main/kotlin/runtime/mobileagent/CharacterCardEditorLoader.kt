// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import runtime.mobileagent.data.AgentRepository
import runtime.mobileagent.domain.ImportedCharacterCard
import runtime.mobileagent.feature.agents.AgentEditorUi
import runtime.mobileagent.feature.agents.CharacterCardRead

internal typealias CharacterCardReader = suspend (AgentRepository, String) -> ImportedCharacterCard?

internal val readStoredCharacterCard: CharacterCardReader = { agents, id -> agents.get(id)?.characterCard }

internal fun canSaveCharacterEditor(saving: Boolean, editor: AgentEditorUi?): Boolean =
    !saving && editor?.characterCardRead == CharacterCardRead.READY

// A stale field callback must never reset the loader or resurrect a cleared editor.
internal fun canEditAgent(saving: Boolean, editor: AgentEditorUi?, next: AgentEditorUi): Boolean =
    !saving && editor != null && editor.id == next.id && editor.editSession == next.editSession &&
        editor.characterCardRead == next.characterCardRead

internal fun AgentEditorUi.forEditing(session: Long, cardId: String?) = copy(
    editSession = session,
    characterCardRead = if (cardId == null) CharacterCardRead.READY else CharacterCardRead.LOADING,
)

internal fun AgentEditorUi.retryableCardId(): String? =
    id?.takeIf { characterCardRead == CharacterCardRead.FAILED }

internal fun pendingCharacterCardId(agents: AgentRepository, id: String?): String? =
    id?.takeIf(agents::hasCharacterCard)

/** Metadata stays off Main and stale completions cannot modify a different editor. */
internal fun loadCharacterCardForEditor(scope: CoroutineScope, agents: AgentRepository, id: String,
    read: CharacterCardReader, current: () -> Boolean, loaded: (ImportedCharacterCard) -> Unit, failed: () -> Unit) {
    // Once the editor shows a pending card it must receive a result, even if the record disappears.
    scope.launch {
        val result = runCatching { withContext(Dispatchers.IO) { checkNotNull(read(agents, id)) } }
        if (!current()) return@launch
        result.fold(onSuccess = loaded, onFailure = {
            if (it is CancellationException) throw it
            failed()
        })
    }
}
