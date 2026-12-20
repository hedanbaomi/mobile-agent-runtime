// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import runtime.mobileagent.provider.SecretRedactor
import runtime.mobileagent.workspace.WorkspaceUiPresentation

/** Called off Main only when the user opens conversation details. No endpoint, key lookup or probe. */
internal fun AppContainer.readChatContextModel(sessionId: String?, agentId: String?): String? {
    if (sessionId != null) {
        val selected = conversations.get(sessionId) ?: return null
        val frozen = agents.resolveSnapshot(selected.snapshotId)
        if (agentId != null && frozen.snapshot.agentId != agentId) return null
        return chatModelLabel(frozen.chatModel.modelId, frozen.provider.name)
    }
    val agent = agentId?.let(agents::get) ?: return null
    val model = profiles.getModel(agent.chatProfileId) ?: return null
    val provider = profiles.getProvider(model.providerId) ?: return null
    return chatModelLabel(model.modelId, provider.name)
}

private val labelChars = Regex("""[\p{L}\p{M}\p{N}._+(): -]+""")
private val modelSegmentChars = Regex("""[\p{L}\p{M}\p{N}._+():@ -]+""")
private val sensitiveName = Regex(
    """(?:(?i:bearer |api[ _-]?key|secret|password|token|\bsk-)|(?<![A-Za-z0-9])(?:AIza|gh[pousr]_|github_pat_|xox[baprs]-|AKIA|ASIA|eyJ)[A-Za-z0-9_-]{8,}|[A-Za-z0-9]{32,})""",
)
// A denylist of ASCII domains misses internationalized addresses. Accept only version tags.
private val versionTag = Regex("""(?:[vV]?[0-9]+(?:\.[0-9]+){0,2}(?:[-+][A-Za-z0-9_]+)*|latest|stable|preview)(?::[A-Za-z0-9_-]+)?""")

/** A vendor/model identifier may contain slashes or a version suffix after '@'. Never let arbitrary
 * URLs, paths, keys, emails or directional controls enter the model display. */
internal fun chatModelLabel(model: String, provider: String): String? {
    fun safeText(value: String): Boolean = value.isNotBlank() &&
        !WorkspaceUiPresentation.containsSensitive(value) && !sensitiveName.containsMatchIn(value) &&
        SecretRedactor.redact(value) == value
    fun validModelSegment(segment: String, allowVersionAt: Boolean): Boolean {
        if (!safeText(segment) || !modelSegmentChars.matches(segment)) return false
        val at = segment.indexOf('@')
        if (at < 0) return true
        if (!allowVersionAt) return false
        return at > 0 && !segment[at - 1].isWhitespace() && ':' !in segment.substring(0, at) &&
            versionTag.matches(segment.substring(at + 1))
    }
    val id = model.trim()
    val segments = id.split('/')
    if (id.length !in 1..150 || id.contains(":/") || id.contains("..") ||
        segments.withIndex().any { (index, segment) -> segment == "." || !validModelSegment(segment, index == segments.lastIndex) }) return null
    val name = provider.trim().takeIf { it.length <= 72 && safeText(it) && labelChars.matches(it) && !it.equals(id, ignoreCase = true) }
    return if (name == null) id else "$id · $name"
}
