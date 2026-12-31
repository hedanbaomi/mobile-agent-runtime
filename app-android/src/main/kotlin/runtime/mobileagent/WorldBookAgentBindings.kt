// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import runtime.mobileagent.domain.AgentProfile
import runtime.mobileagent.feature.agents.AgentBindingHint
import runtime.mobileagent.feature.agents.AgentResourceBindingUi

internal fun worldBookIds(editor: runtime.mobileagent.feature.agents.AgentEditorUi): List<String> =
    editor.resourceBindings.filter { it.type == "worldbook" && it.enabled }.map { it.id }

internal fun worldBookBindings(container: AppContainer, agent: AgentProfile?): List<AgentResourceBindingUi> {
    return container.worldBooks.list().map { book ->
        AgentResourceBindingUi(
            book.id, book.name, "worldbook", book.id in agent?.worldBookIds.orEmpty(),
            hint = if (book.enabled) AgentBindingHint.WORLD_BOOK else AgentBindingHint.WORLD_BOOK_DISABLED,
            available = true,
        )
    }
}
