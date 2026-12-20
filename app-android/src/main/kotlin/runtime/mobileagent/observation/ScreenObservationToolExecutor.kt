// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.observation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import runtime.mobileagent.skills.ToolCall
import runtime.mobileagent.skills.ToolExecutor
import runtime.mobileagent.skills.ToolResult
import runtime.mobileagent.skills.ToolSpec
import java.util.concurrent.ConcurrentHashMap

/** One instance per frozen Run; observations use the existing Agent tool confirmation policy. */
class ScreenObservationToolExecutor(
    private val port: ScreenObservationPort,
    private val liveContext: () -> Boolean = { false },
) : ToolExecutor {
    private val admitted = port.access.value.takeIf { it.ready }
    private val calls = ConcurrentHashMap<String, Bound>()
    override val specs: List<ToolSpec> = if (admitted == null) emptyList() else listOf(observeSpec, waitSpec)

    override suspend fun invoke(call: ToolCall): ToolResult {
        if (specs.none { it.name == call.name } || call.callId.length !in 1..256) return ToolResult.Invalid("SCREEN_TOOL_UNAVAILABLE")
        val request = parse(call) ?: return ToolResult.Invalid("SCREEN_INVALID_REQUEST")
        if (!authorized()) return ToolResult.Denied("SCREEN_ACCESS_CHANGED")
        if (calls.size >= 128 && !calls.containsKey(call.callId)) return ToolResult.Denied("SCREEN_CALL_LIMIT")
        val bound = calls.putIfAbsent(call.callId, Bound(call, request)) ?: calls.getValue(call.callId)
        if (bound.call != call) return ToolResult.Invalid("SCREEN_CALL_ID_REUSED")
        val result = synchronized(bound) { bound.result }
        return if (result == null) {
            if (synchronized(bound) { bound.started }) ToolResult.Invalid("SCREEN_CALL_IN_PROGRESS") else ToolResult.NeedsApproval
        } else if (authorizeReplay(call)) result else ToolResult.Denied("SCREEN_RESULT_WITHHELD", ToolResult.Completion.COMPLETED_WITHHELD)
    }

    override suspend fun approve(callId: String): ToolResult {
        val bound = calls[callId] ?: return ToolResult.Invalid("SCREEN_APPROVAL_MISSING")
        if (!authorized()) return ToolResult.Denied("SCREEN_ACCESS_CHANGED")
        val begin = synchronized(bound) {
            if (bound.started || bound.result != null) false else { bound.started = true; true }
        }
        if (!begin) return ToolResult.Invalid("SCREEN_APPROVAL_CONSUMED")
        val result = try {
            val request = bound.request
            val observed = if (bound.call.name == "device_observe") port.capture(request.packageName) else {
                // Events only wake the shared wait; the condition is judged on a new snapshot.
                ScreenObservationWait.await(port, admitted, { authorized() }, request.packageName, request.text,
                    request.afterSequence, request.timeoutMs)
            }
            if (!authorized() || synchronized(bound) { bound.result != null }) ToolResult.Denied("SCREEN_RESULT_WITHHELD", ToolResult.Completion.COMPLETED_WITHHELD)
            else if (observed == null) ToolResult.Value("{\"status\":\"timeout\",\"matched\":false}")
            else {
                bound.sequence = observed.sequence
                val json = render(observed, request.compact)
                if (json == null) ToolResult.Invalid("SCREEN_RESULT_LIMIT")
                else ToolResult.Value(json)
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (failure: ScreenObservationException) { ToolResult.Denied(failure.code) }
        catch (_: Exception) { ToolResult.Denied("SCREEN_OBSERVATION_FAILED") }
        synchronized(bound) { bound.result = result }
        return result
    }

    override suspend fun authorizeReplay(call: ToolCall): Boolean {
        val bound = calls[call.callId] ?: return false
        return bound.call == call && authorized() && (bound.sequence == null || bound.sequence == port.changes.value)
    }

    override suspend fun reject(callId: String): ToolResult = settle(callId, "SCREEN_APPROVAL_DENIED")
    override suspend fun expire(callId: String): ToolResult = settle(callId, "SCREEN_APPROVAL_EXPIRED")
    override suspend fun close() { calls.clear() }
    private fun settle(id: String, reason: String): ToolResult {
        val bound = calls[id] ?: return ToolResult.Invalid("SCREEN_APPROVAL_MISSING")
        return synchronized(bound) { bound.result ?: ToolResult.Denied(reason).also { bound.result = it } }
    }
    private suspend fun authorized(): Boolean {
        val allowed = admitted != null && port.access.value == admitted &&
            withContext(Dispatchers.IO) { runCatching(liveContext).getOrDefault(false) } &&
            port.access.value == admitted
        currentCoroutineContext().ensureActive()
        // Revocation settles only calls without a result yet; an already approved
        // observation keeps its own result and its replay stays gated by authorizeReplay.
        if (!allowed) calls.values.forEach { bound -> synchronized(bound) {
            if (bound.result == null) bound.result = ToolResult.Denied("SCREEN_ACCESS_CHANGED")
        } }
        return allowed
    }

    private data class Request(val packageName: String?, val text: String?, val afterSequence: Long?, val timeoutMs: Long, val compact: Boolean)
    private class Bound(val call: ToolCall, val request: Request) {
        var started = false
        var result: ToolResult? = null
        @Volatile var sequence: Long? = null
    }

    private fun parse(call: ToolCall): Request? = runCatching {
        require(call.argumentsJson.length <= 4096)
        val obj = Json.parseToJsonElement(call.argumentsJson).jsonObject
        val keys = if (call.name == "device_observe") setOf("package_name", "compact")
            else setOf("package_name", "text", "after_sequence", "timeout_ms", "compact")
        require(obj.keys.all { it in keys })
        fun string(name: String, max: Int): String? = obj[name]?.let {
            val p = it as? JsonPrimitive ?: error("Invalid")
            require(p.isString && p.content.length in 1..max && '\u0000' !in p.content)
            p.content
        }
        fun number(name: String): Long? = obj[name]?.let {
            val p = it as? JsonPrimitive ?: error("Invalid")
            require(!p.isString)
            p.longOrNull ?: error("Invalid")
        }
        val packageName = string("package_name", 200)
        require(packageName == null || packageName.matches(ScreenObservationWait.PACKAGE_NAME))
        val after = number("after_sequence")?.also { require(it >= 0) }
        val text = string("text", 200)
        if (call.name == "device_wait_for") require(packageName != null || text != null || after != null)
        val timeout = (number("timeout_ms") ?: 5000).also { require(it in 1..10_000) }
        Request(packageName, text, after, timeout, obj.compactRequested())
    }.getOrNull()

    companion object {
        private const val COMPACT_HINT = "Prefer compact=true. Nodes inherit node_defaults if present."
        private const val OBSERVE_SCHEMA = """{"type":"object","additionalProperties":false,"properties":{"package_name":{"type":"string","minLength":1,"maxLength":200},"compact":{"type":"boolean"}}}"""
        private const val WAIT_SCHEMA = """{"type":"object","additionalProperties":false,"properties":{"package_name":{"type":"string","minLength":1,"maxLength":200},"text":{"type":"string","minLength":1,"maxLength":200},"after_sequence":{"type":"integer","minimum":0},"timeout_ms":{"type":"integer","minimum":1,"maximum":10000},"compact":{"type":"boolean"}}}"""
        internal val observeSpec = ToolSpec("device_observe", "Read visible phone text and controls per confirmation policy. No screenshot or password subtrees. Results may be unstable or incomplete. $COMPACT_HINT", OBSERVE_SCHEMA, "device.observe", false)
        internal val waitSpec = ToolSpec("device_wait_for", "Wait per confirmation policy. Events wake a fresh screen check. Only a matching snapshot counts. Timeout does not mean the action failed. $COMPACT_HINT", WAIT_SCHEMA, "device.observe", false)

        /**
         * The one snapshot rendering. [matched] is set only by a caller that really
         * evaluated a requested condition, so an observed screen is never reported as
         * a completed page transition on its own.
         */
        internal fun render(snapshot: ScreenSnapshot, compact: Boolean, matched: Boolean? = null): String? {
            val full = observation(snapshot, matched)
            val json = full.toString()
            val size = json.toByteArray(Charsets.UTF_8).size
            // Compact output must never disclose a snapshot that the full result would withhold.
            if (size > ScreenObservationWait.RESULT_LIMIT_BYTES) return null
            if (!compact) return json
            val sparse = compactObservation(full)
            // The smaller result is necessarily also within the UTF-8 ceiling.
            return if (sparse.toByteArray(Charsets.UTF_8).size < size) sparse else json
        }

        internal fun compactObservation(full: JsonObject): String =
            buildJsonObject {
                full.forEach { (key, value) -> if (key != "nodes") put(key, value) }
                put("node_defaults", NODE_DEFAULTS)
                putJsonArray("nodes") {
                    for (node in full.getValue("nodes").jsonArray) {
                        add(JsonObject(node.jsonObject.filter { (key, value) -> NODE_DEFAULTS[key] != value }))
                    }
                }
            }.toString()

        private val NODE_DEFAULTS = buildJsonObject {
            put("text", ""); put("description", "")
            put("clickable", false); put("editable", false); put("scrollable", false); put("enabled", true)
        }

        internal fun observation(snapshot: ScreenSnapshot, matched: Boolean?): JsonObject = buildJsonObject {
            put("status", "observed"); put("package_name", snapshot.packageName); put("window_id", snapshot.windowId)
            put("sequence", snapshot.sequence); put("captured_at_elapsed_ms", snapshot.capturedAtElapsedMs)
            put("truncated", snapshot.truncated); put("stable", snapshot.stable)
            matched?.let { put("matched", it) }
            snapshot.observationId?.let { put("observation_id", it) }
            putJsonArray("nodes") { snapshot.nodes.forEach { node -> add(buildJsonObject {
                put("index", node.index); node.parent?.let { put("parent", it) }
                put("text", node.text); put("description", node.description); put("role", node.role)
                putJsonArray("bounds") { node.bounds.forEach { add(JsonPrimitive(it)) } }
                put("clickable", node.clickable); put("editable", node.editable)
                put("scrollable", node.scrollable); put("enabled", node.enabled)
                if (node.actions.isNotEmpty()) putJsonArray("actions") { node.actions.forEach { add(JsonPrimitive(it)) } }
            }) } }
        }
    }
}

internal fun JsonObject.compactRequested(): Boolean {
    val flag = get("compact")?.jsonPrimitive ?: return false
    require(!flag.isString)
    return flag.content.toBooleanStrict()
}
