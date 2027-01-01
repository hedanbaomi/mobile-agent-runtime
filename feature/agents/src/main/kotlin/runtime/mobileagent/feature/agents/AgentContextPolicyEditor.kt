// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.agents

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import runtime.mobileagent.domain.AgentContextPolicy

/**
 * Transient string draft for the Agent editor's "context & auto-compaction" section.
 *
 * Numbers stay as text so a user can clear a field completely and then type a new
 * value; the editor never snaps an empty string back to a default on each keystroke.
 * [toCanonicalJson] validates the text, writes it into the stored policy JSON, and
 * leaves every key this editor does not own (including unknown keys from another
 * build) exactly as it was.
 */
data class AgentContextPolicyDraftUi(
    val autoCompact: Boolean = true,
    /** Blank means "use the model's available window"; persisted by omitting the key. */
    val maxInputTokens: String = "",
    val maxHistoryMessages: String = "20",
    val maxHistoryTurns: String = "10",
    val maxModelRoundsPerSegment: String = "32",
    val maxModelRequestsPerRun: String = "128",
    /** Blank means "no Run fee authorization for Python model.invoke". */
    val pythonModelRunTokens: String = "",
    val keepRecentTurns: String = "2",
    val softLimitPercent: String = "85",
    val targetPercent: String = "60",
    val maxCompactionsPerRun: String = "16",
    val modelAwareCompaction: Boolean = true,
    val maxToolCalls: String = "100",
    val maxRuntimeSeconds: String = "1800",
) {
    /** Restore the simple automatic mode without changing a separate Python fee authorization. */
    fun recommended(): AgentContextPolicyDraftUi = AgentContextPolicyDraftUi(pythonModelRunTokens = pythonModelRunTokens)
    /**
     * Produces the JSON persisted in `AgentProfile.contextPolicyJson`.
     *
     * Only the ten editable keys are replaced; any other key already present in
     * [rawJson] is preserved. Non-integer or out-of-range input throws an
     * [IllegalArgumentException] identifying the invalid setting instead of silently
     * falling back to a default. The merged result is always re-validated through
     * the shared [AgentContextPolicy.fromJson] contract.
     */
    fun toCanonicalJson(rawJson: String): String {
        val parsed = runCatching { Json.parseToJsonElement(rawJson) }.getOrNull()
        val base = when (parsed) {
            null -> throw ContextInputFailure(ContextSetting.STORED)
            is JsonObject -> parsed.toMutableMap()
            else -> throw ContextInputFailure(ContextSetting.STORED)
        }

        base["autoCompact"] = JsonPrimitive(autoCompact)
        base["modelAwareCompaction"] = JsonPrimitive(modelAwareCompaction)
        val inputTokens = maxInputTokens.trim()
        if (inputTokens.isEmpty()) {
            base.remove("maxInputTokens")
        } else {
            base["maxInputTokens"] = JsonPrimitive(intText(ContextSetting.INPUT, inputTokens))
        }
        base["maxHistoryMessages"] = JsonPrimitive(intText(ContextSetting.MESSAGES, maxHistoryMessages))
        base["maxHistoryTurns"] = JsonPrimitive(intText(ContextSetting.TURNS, maxHistoryTurns))
        base["maxModelRoundsPerSegment"] = JsonPrimitive(intText(ContextSetting.ROUNDS, maxModelRoundsPerSegment))
        base["maxModelRequestsPerRun"] = JsonPrimitive(intText(ContextSetting.REQUESTS, maxModelRequestsPerRun))
        val modelTokens = pythonModelRunTokens.trim()
        if (modelTokens.isEmpty()) {
            // Absent key = this Run is not authorized to spend on model.invoke.
            base.remove("pythonModelRunTokens")
        } else {
            base["pythonModelRunTokens"] = JsonPrimitive(intText(ContextSetting.PYTHON, modelTokens))
        }
        base["keepRecentTurns"] = JsonPrimitive(intText(ContextSetting.KEEP, keepRecentTurns))
        base["softLimitPercent"] = JsonPrimitive(intText(ContextSetting.SOFT, softLimitPercent))
        base["targetPercent"] = JsonPrimitive(intText(ContextSetting.TARGET, targetPercent))
        base["maxCompactionsPerRun"] = JsonPrimitive(intText(ContextSetting.COMPACTIONS, maxCompactionsPerRun))
        base["maxToolCalls"] = JsonPrimitive(intText(ContextSetting.TOOLS, maxToolCalls))
        val seconds = intText(ContextSetting.TIME, maxRuntimeSeconds)
        if (seconds !in 1..86_400) throw ContextInputFailure(ContextSetting.TIME)
        // Keep a pre-existing subsecond deadline exact when this field is unchanged.
        val originalMs = (base["maxRuntimeMs"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        val millis = originalMs?.takeIf { it > 0 && (it.toLong() + 999) / 1000 == seconds.toLong() }
            ?: (seconds * 1000)
        base["maxRuntimeMs"] = JsonPrimitive(millis)

        val merged = JsonObject(base).toString()
        try {
            AgentContextPolicy.fromJson(merged)
        } catch (error: IllegalArgumentException) {
            // Shared policy failures begin with the canonical property name.
            val key = error.message?.substringBefore(' ')
            throw ContextInputFailure(ContextSetting.entries.firstOrNull { it.key == key } ?: ContextSetting.STORED)
        }
        return merged
    }

    /** Concise, read-only rendering used by the Agent summary (never used for persistence). */
    fun summary(zh: Boolean): String {
        val auto = when {
            autoCompact && zh -> "开启"
            autoCompact -> "on"
            zh -> "关闭"
            else -> "off"
        }
        val input = maxInputTokens.trim().ifEmpty { if (zh) "模型可用窗口" else "model window" }
        return if (zh) {
            "自动压缩：$auto · 输入预算：$input · ${if (modelAwareCompaction) "按模型窗口" else "固定阈值"}"
        } else {
            "Auto-compaction: $auto · Input budget: $input · ${if (modelAwareCompaction) "model window" else "fixed thresholds"}"
        }
    }

    companion object {
        /**
         * Reads stored JSON into editable text without validating it: persistence
         * still goes through [toCanonicalJson] and [AgentContextPolicy.fromJson].
         */
        fun fromJson(raw: String): AgentContextPolicyDraftUi {
            val obj = (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)
                ?: return AgentContextPolicyDraftUi()
            fun text(name: String, fallback: String): String {
                val element = obj[name] as? JsonPrimitive ?: return fallback
                if (element is JsonNull) return fallback
                if (element.isString) return element.content
                return element.intOrNull?.toString() ?: element.content
            }
            val defaults = AgentContextPolicy()
            val enabled = (obj["autoCompact"] as? JsonPrimitive)
                ?.takeIf { it !is JsonNull && !it.isString }
                ?.booleanOrNull
                ?: defaults.autoCompact
            val modelAware = (obj["modelAwareCompaction"] as? JsonPrimitive)
                ?.takeIf { it !is JsonNull && !it.isString }?.booleanOrNull ?: defaults.modelAwareCompaction
            val runtimeMs = (obj["maxRuntimeMs"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            return AgentContextPolicyDraftUi(
                autoCompact = enabled,
                maxInputTokens = text("maxInputTokens", ""),
                maxHistoryMessages = text("maxHistoryMessages", defaults.maxHistoryMessages.toString()),
                maxHistoryTurns = text("maxHistoryTurns", defaults.maxHistoryTurns.toString()),
                maxModelRoundsPerSegment = text("maxModelRoundsPerSegment", defaults.maxModelRoundsPerSegment.toString()),
                maxModelRequestsPerRun = text("maxModelRequestsPerRun", defaults.maxModelRequestsPerRun.toString()),
                pythonModelRunTokens = text("pythonModelRunTokens", ""),
                keepRecentTurns = text("keepRecentTurns", defaults.keepRecentTurns.toString()),
                softLimitPercent = text("softLimitPercent", defaults.softLimitPercent.toString()),
                targetPercent = text("targetPercent", defaults.targetPercent.toString()),
                maxCompactionsPerRun = text("maxCompactionsPerRun", defaults.maxCompactionsPerRun.toString()),
                modelAwareCompaction = modelAware,
                maxToolCalls = text("maxToolCalls", defaults.maxToolCalls.toString()),
                maxRuntimeSeconds = runtimeMs?.let { ((it.toLong() + 999) / 1000).toString() }
                    ?: (defaults.maxRuntimeMs / 1000).toString(),
            )
        }
    }
}

internal enum class ContextSetting(val key: String, val hint: Int) {
    INPUT("maxInputTokens", R.string.context_invalid_input),
    MESSAGES("maxHistoryMessages", R.string.context_invalid_messages),
    TURNS("maxHistoryTurns", R.string.context_invalid_turns),
    ROUNDS("maxModelRoundsPerSegment", R.string.context_invalid_rounds),
    REQUESTS("maxModelRequestsPerRun", R.string.context_invalid_requests),
    PYTHON("pythonModelRunTokens", R.string.context_invalid_python),
    KEEP("keepRecentTurns", R.string.context_invalid_keep),
    SOFT("softLimitPercent", R.string.context_invalid_soft),
    TARGET("targetPercent", R.string.context_invalid_target),
    COMPACTIONS("maxCompactionsPerRun", R.string.context_invalid_compactions),
    TOOLS("maxToolCalls", R.string.context_invalid_tools),
    TIME("maxRuntimeMs", R.string.context_invalid_time),
    STORED("storedPolicy", R.string.context_invalid_stored);

    val manualOnly get() = this == MESSAGES || this == TURNS || this == ROUNDS
}

internal class ContextInputFailure(val field: ContextSetting) : IllegalArgumentException(field.key)

internal fun AgentContextPolicyDraftUi.invalidSetting(raw: String): ContextSetting? = try {
    toCanonicalJson(raw)
    null
} catch (failure: ContextInputFailure) {
    failure.field
}

private fun intText(field: ContextSetting, raw: String): Int {
    val text = raw.trim()
    val value = text.toLongOrNull()
    if (text.isEmpty() || text.any { it !in '0'..'9' } || value == null || value > Int.MAX_VALUE) {
        throw ContextInputFailure(field)
    }
    return value.toInt()
}
