// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import runtime.mobileagent.feature.chat.PhoneApprovalAction
import runtime.mobileagent.feature.chat.PhoneToolApproval
import runtime.mobileagent.observation.ScreenAction
import runtime.mobileagent.observation.ScreenActionToolExecutor
import runtime.mobileagent.observation.ScreenObservationToolExecutor
import runtime.mobileagent.skills.ToolSpec

// Control characters in model-provided strings must not reorder a visible JSON preview.
private val bidiControls = Regex("[\u061c\u200e\u200f\u202a-\u202e\u2066-\u2069]")

/** Presentation only. Never fetch the screen, resolve a handle, or derive permission from a label. */
internal fun phoneApprovalPreview(
    spec: ToolSpec?,
    root: JsonObject?,
    redacted: String,
    previousScreen: PreviousPhoneScreen? = null,
    secret: CharArray? = null,
): PhoneToolApproval? {
    // A tool supplied by someone else must not inherit trusted UI by copying a builtin name.
    if (root == null || spec == null) return null
    val read = when {
        spec === ScreenObservationToolExecutor.observeSpec -> PhoneApprovalAction.OBSERVE
        spec === ScreenObservationToolExecutor.waitSpec -> PhoneApprovalAction.WAIT
        spec === ScreenActionToolExecutor.actionSpec -> null
        else -> return null
    }
    val arguments = bidiControls.replace(redacted) { "\\u" + it.value.single().code.toString(16).padStart(4, '0') }
    if (read != null) return PhoneToolApproval(read, null, false, arguments, spec.description)
    val kind = (root["action"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    val operation = ScreenAction.entries.singleOrNull { it.wireName == kind } ?: return null
    val node = (root["node_index"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
    if (operation.needsNode && (node == null || node !in 0..159)) return null
    if (!operation.needsNode && "node_index" in root) return null
    val action = when (operation) {
        ScreenAction.CLICK -> PhoneApprovalAction.CLICK
        ScreenAction.LONG_CLICK -> PhoneApprovalAction.LONG_CLICK
        ScreenAction.SET_TEXT -> PhoneApprovalAction.SET_TEXT
        ScreenAction.SCROLL_FORWARD -> PhoneApprovalAction.SCROLL_FORWARD
        ScreenAction.SCROLL_BACKWARD -> PhoneApprovalAction.SCROLL_BACKWARD
        ScreenAction.BACK -> PhoneApprovalAction.BACK
        ScreenAction.HOME -> PhoneApprovalAction.HOME
        ScreenAction.RECENTS -> PhoneApprovalAction.RECENTS
    }
    val target = if (node == null) null else previousScreen?.target(root, node, operation, secret)
    return PhoneToolApproval(action, node, "observe_after" in root, arguments, spec.description, target)
}
