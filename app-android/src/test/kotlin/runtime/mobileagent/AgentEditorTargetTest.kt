// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import androidx.lifecycle.SavedStateHandle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import runtime.mobileagent.domain.AgentProfile

class AgentEditorTargetTest {
    @Test fun resolvesNullNewAgentLiveAgentAndRejectsDeletedAgentWithoutBlankFormFallback() {
        val key = "agents.editorId"
        val live = AgentProfile("live-1", "Travel", "rev-1", "model-1", revision = 1)
        val handle = SavedStateHandle(mapOf(key to "deleted-1"))

        assertEquals(
            AgentEditorTarget.Open(null),
            resolveAgentEditorTarget(null, handle, key) { live },
        )
        assertEquals("deleted-1", handle.get<String>(key))

        assertEquals(
            AgentEditorTarget.Open(live),
            resolveAgentEditorTarget("live-1", handle, key) { if (it == "live-1") live else null },
        )

        // Deleted ID matching savedStateHandle clears only that stale EDITOR_ID_KEY.
        assertEquals(
            AgentEditorTarget.Missing,
            resolveAgentEditorTarget("deleted-1", handle, key) { null },
        )
        assertNull(handle.get<String>(key))

        // Deleted ID NOT matching a different active EDITOR_ID_KEY must leave the active key intact.
        handle[key] = "live-1"
        assertEquals(
            AgentEditorTarget.Missing,
            resolveAgentEditorTarget("deleted-2", handle, key) { null },
        )
        assertEquals("live-1", handle.get<String>(key))
    }
}
