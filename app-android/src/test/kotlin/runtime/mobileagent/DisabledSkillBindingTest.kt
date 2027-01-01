// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import runtime.mobileagent.feature.agents.AgentBindingHint
import runtime.mobileagent.feature.agents.AgentEditorUi
import runtime.mobileagent.feature.agents.AgentResourceBindingUi
import runtime.mobileagent.feature.agents.withResourceSelection

class DisabledSkillBindingTest {
    @Test
    fun resourceSelectionUsesBothTypeAndIdAndRejectsStaleOrAmbiguousRows() {
        val skill = AgentResourceBindingUi("shared", "Same", "skill", enabled = false)
        val knowledge = skill.copy(type = "knowledge")
        val book = skill.copy(type = "worldbook", enabled = true)
        val editor = AgentEditorUi(resourceBindings = listOf(knowledge, skill, book))
        val linked = editor.withResourceSelection(skill, true)
        assertEquals(listOf(false, true, true), linked.resourceBindings.map { it.enabled })
        assertEquals(listOf("shared"), worldBookIds(linked))
        assertEquals(linked, linked.withResourceSelection(skill, false))
        val stale = editor.copy(resourceBindings = listOf(knowledge, skill.copy(available = false)))
        assertEquals(stale, stale.withResourceSelection(skill, true))
        val ambiguous = editor.copy(resourceBindings = listOf(skill, skill.copy(name = "Duplicate")))
        assertEquals(ambiguous, ambiguous.withResourceSelection(skill, true))
    }

    @Test
    fun unlinkingAnUnavailableSkillLeavesASeparateKnowledgeLinkUntouched() {
        val knowledge = AgentResourceBindingUi("shared", "Same", "knowledge", enabled = true)
        val paused = knowledge.copy(type = "skill", available = false, hint = AgentBindingHint.PAUSED)
        val editor = AgentEditorUi(resourceBindings = listOf(knowledge, paused))
        val result = editor.withResourceSelection(paused, false)
        assertEquals(knowledge, result.resourceBindings.first())
        val unlinked = result.resourceBindings.last()
        assertEquals(AgentBindingHint.UNLINKED, unlinked.hint)
        assertFalse(unlinked.selectable)
        assertEquals(result, result.withResourceSelection(unlinked, true))
    }

    @Test
    fun agentCardCountExcludesPausedMissingAndUnassociatedInstalls() {
        val associations = listOf("skill.active", "skill.paused", "skill.missing")
        assertEquals(1, activeSkillBindingCount(associations, setOf("skill.active", "skill.unassociated")))
        assertEquals(2, activeSkillBindingCount(associations, setOf("skill.active", "skill.paused")))
        assertEquals(0, activeSkillBindingCount(associations, emptySet()))
        assertEquals(3, associations.size)
    }

    @Test
    fun pausePreservesIntentWhileUnlinkPermanentlyDropsItUntilSkillIsAvailable() {
        val active = AgentResourceBindingUi("skill.one", "Skill", "skill", enabled = true)
        assertTrue(active.active)
        val paused = active.copy(available = false)
        assertTrue(paused.enabled)
        assertFalse(paused.active)
        assertEquals(paused, paused.withAssociation(true))

        val unlinked = paused.withAssociation(false)
        assertFalse(unlinked.enabled)
        assertFalse(unlinked.active)
        assertEquals(unlinked, unlinked.withAssociation(true))
        assertFalse(unlinked.copy(available = true, selectable = true).active)
        assertTrue(unlinked.copy(available = true, selectable = true).withAssociation(true).active)
        assertTrue(paused.copy(available = true).active)
    }

    @Test
    fun unavailableNewSkillCannotBecomeAnAssociation() {
        val unbound = AgentResourceBindingUi("skill.new", "Skill", "skill", enabled = false, available = false)
        assertEquals(unbound, unbound.withAssociation(true))
        assertFalse(unbound.active)
    }
}
