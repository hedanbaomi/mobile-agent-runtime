// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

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
            permissionSummary = when {
                !skill.enabled && bound -> "已关联，禁用期间暂停；启用后新会话恢复，暂停期间创建的会话不会追加此技能"
                !skill.enabled -> "未启用；请先在技能页启用后绑定"
                !skill.trusted -> "包身份或 Skill 授权未验证"
                else -> "执行仍受当前逐资源授权约束"
            },
        )
    }
    val known = installed.mapTo(hashSetOf()) { it.installId }
    val missingSkills = associatedIds.filterNot(known::contains).map { installId ->
        AgentResourceBindingUi(
            id = installId, name = "Skill $installId", type = "skill", enabled = true,
            selectable = true, available = false,
            permissionSummary = "已关联，但安装或授权信息不可用；可取消关联，不能自动丢弃",
        )
    }
    return skills + missingSkills
}
