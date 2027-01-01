// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import runtime.mobileagent.feature.agents.AgentBindingHint
import runtime.mobileagent.feature.agents.AgentTrustedSkillUi

class AgentSkillOptionsTest {
    @Test fun staleBindingsCanBeRemovedButNeverBecomeAvailableByOpeningTheEditor() {
        val ready = AgentTrustedSkillUi("ready", "fixture", "Ready", enabled = true, trusted = true)
        val paused = ready.copy(installId = "paused", enabled = false)
        val untrusted = ready.copy(installId = "untrusted", trusted = false)
        val off = ready.copy(installId = "off", enabled = false)
        val options = agentSkillOptions(listOf(ready, paused, untrusted, off), listOf("gone", "paused", "untrusted"))
        assertEquals(listOf("ready", "paused", "untrusted", "off", "gone"), options.map { it.id })
        assertEquals(listOf(AgentBindingHint.READY, AgentBindingHint.PAUSED, AgentBindingHint.UNVERIFIED,
            AgentBindingHint.DISABLED, AgentBindingHint.MISSING), options.map { it.hint })
        assertEquals(listOf("ready"), options.filter { it.available }.map { it.id })
        assertEquals(listOf("paused", "untrusted", "gone"), options.filter { it.enabled }.map { it.id })
        assertEquals(listOf("off"), options.filterNot { it.selectable }.map { it.id })
    }
}
