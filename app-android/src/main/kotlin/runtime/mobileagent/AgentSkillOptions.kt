// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import runtime.mobileagent.feature.agents.AgentBindingHint
import runtime.mobileagent.feature.agents.AgentResourceBindingUi
import runtime.mobileagent.feature.agents.AgentTrustedSkillUi

/** Project existing associations for editing. Only the runtime can grant access. */
internal fun agentSkillOptions(
    installed: List<AgentTrustedSkillUi>,
    associatedIds: List<String>,
): List<AgentResourceBindingUi> {
    val associated = associatedIds.toSet()
    val skills = installed.map { skill ->
        val bound = skill.installId in associated
        AgentResourceBindingUi(
            id = skill.installId,
            name = skill.name,
            type = "skill",
            enabled = bound,
            // enabled preserves association intent; checkbox activity also requires available.
            // Paused associations remain removable without enabling the Skill.
            selectable = (skill.enabled && skill.trusted) || bound,
            available = skill.enabled && skill.trusted,
            hint = when {
                !skill.enabled && bound -> AgentBindingHint.PAUSED
                !skill.enabled -> AgentBindingHint.DISABLED
                !skill.trusted -> AgentBindingHint.UNVERIFIED
                else -> AgentBindingHint.READY
            },
        )
    }
    val known = installed.mapTo(hashSetOf()) { it.installId }
    val missingSkills = associatedIds.filterNot(known::contains).map { installId ->
        AgentResourceBindingUi(
            id = installId, name = installId, type = "skill", enabled = true,
            selectable = true, available = false,
            hint = AgentBindingHint.MISSING,
        )
    }
    return skills + missingSkills
}
