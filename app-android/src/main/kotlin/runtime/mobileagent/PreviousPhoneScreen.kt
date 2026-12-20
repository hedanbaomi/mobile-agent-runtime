// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import java.util.UUID
import kotlinx.serialization.json.*
import runtime.mobileagent.domain.ToolInvocation
import runtime.mobileagent.feature.chat.PhoneApprovalTarget
import runtime.mobileagent.observation.ScreenAction
import runtime.mobileagent.observation.ScreenActionToolExecutor
import runtime.mobileagent.observation.ScreenObservationToolExecutor
import runtime.mobileagent.observation.ScreenObservationWait
import runtime.mobileagent.provider.SecretRedactor
import runtime.mobileagent.skills.ToolSpec
import runtime.mobileagent.workspace.WorkspaceUiPresentation

/**
 * Short-lived presentation reference to the preceding approved, redacted tool result.
 * No accessibility lookup, additional screen cache or input to the authorization path.
 */
internal class PreviousPhoneScreen private constructor(private val result: String, private val nested: Boolean) {
    companion object {
        fun from(runId: String, previous: ToolInvocation?, specs: List<ToolSpec>): PreviousPhoneScreen? {
            if (previous == null || previous.runId != runId || previous.state != "SUCCEEDED" ||
                previous.permissionDecision != "APPROVED" || previous.errorCode != null) return null
            val spec = specs.singleOrNull { it.name == previous.name } ?: return null
            val nested = spec === ScreenActionToolExecutor.actionSpec
            if (!nested && spec !== ScreenObservationToolExecutor.observeSpec &&
                spec !== ScreenObservationToolExecutor.waitSpec) return null
            return PreviousPhoneScreen(previous.resultJson ?: return null, nested)
        }

        // A page controls its own captions. Accept short single-line text only, without
        // links, paths, quotation marks, redaction markers or directional/control characters.
        private val caption = Regex("""[\p{L}\p{M}\p{N} 　·_+()（）,，。!?？！-]{1,64}""")
        private val credential = Regex(
            """(?i)(?:password|passcode|secret|token|otp|pin\b|verification code|auth code|验证码|密码|口令|动态码|校验码|安全码|认证码|提取码|取件码)""",
        )
        private val number = Regex("""\p{N}""")
    }

    fun target(args: JsonObject, index: Int, action: ScreenAction, secret: CharArray?): PhoneApprovalTarget? {
        val id = args.string("observation_id") ?: return null
        if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id) return null
        val resultObject = runCatching { Json.parseToJsonElement(result) as? JsonObject }.getOrNull() ?: return null
        val screen = if (nested) {
            if (resultObject.string("status") != "performed" || resultObject["action_confirmed"] != JsonPrimitive(true)) return null
            resultObject["observation"] as? JsonObject ?: return null
        } else resultObject
        if (screen.string("status") != "observed" || screen.string("observation_id") != id ||
            screen["stable"] != JsonPrimitive(true) || ("matched" in screen && screen["matched"] != JsonPrimitive(true))) return null
        val pkg = screen.string("package_name") ?: return null
        if (!pkg.matches(ScreenObservationWait.PACKAGE_NAME) || !safe(pkg, secret)) return null
        val nodes = screen["nodes"] as? JsonArray ?: return null
        val node = nodes.singleOrNull { (it as? JsonObject)?.get("index") == JsonPrimitive(index) } as? JsonObject ?: return null
        val defaults = screen["node_defaults"] as? JsonObject
        if ((node["enabled"] ?: defaults?.get("enabled")) != JsonPrimitive(true)) return null
        val actions = node["actions"] as? JsonArray ?: return null
        if (JsonPrimitive(action.wireName) !in actions) return null
        // Never surface typed or editable field contents. A truncated caption can change meaning.
        val showCaption = (action == ScreenAction.CLICK || action == ScreenAction.LONG_CLICK) &&
            screen["truncated"] == JsonPrimitive(false) &&
            (node["editable"] ?: defaults?.get("editable")) == JsonPrimitive(false) &&
            JsonPrimitive(ScreenAction.SET_TEXT.wireName) !in actions
        val label = if (showCaption) {
            val value = node.string("text").orEmpty().ifBlank { node.string("description").orEmpty() }
            value.takeIf {
                it.isNotBlank() && it.matches(caption) && !credential.containsMatchIn(it) &&
                    number.findAll(it).take(4).count() < 4 && safe(it, secret)
            }
        } else null
        return PhoneApprovalTarget(pkg, label)
    }

    private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun safe(value: String, secret: CharArray?): Boolean =
        !WorkspaceUiPresentation.containsSensitive(value) &&
            SecretRedactor.redact(value, secret?.let { listOf(String(it)) }.orEmpty()) == value
}
