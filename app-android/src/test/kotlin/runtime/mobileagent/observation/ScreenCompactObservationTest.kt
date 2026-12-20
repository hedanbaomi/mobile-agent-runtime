// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.observation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import runtime.mobileagent.skills.ToolCall
import runtime.mobileagent.skills.ToolResult

class ScreenCompactObservationTest {
    private val leaf = ScreenNode(0, null, "", "", "Text", listOf(0, 1, 2, 3), false, false, false, true)
    private val nodes = List(100) { i ->
        when (i) {
            0 -> leaf
            1 -> leaf.copy(index = i, parent = 0, text = "搜索 🔍", description = "a\nb", clickable = true,
                editable = true, scrollable = true, actions = listOf("click", "set_text"))
            2 -> leaf.copy(index = i, parent = 1, enabled = false)
            else -> leaf.copy(index = i, parent = 0, text = "row-$i")
        }
    }
    private val snapshot = ScreenSnapshot("fixture.app", 9, 4, 7, nodes, true, true, "test-handle")

    private inner class Port : ScreenObservationPort {
        override val access = MutableStateFlow(ScreenAccess(true, true, 1, true))
        override val changes = MutableStateFlow(snapshot.sequence)
        var reads = 0
        var revoke = false
        var frame = snapshot
        override suspend fun capture(expectedPackage: String?): ScreenSnapshot {
            reads++
            if (revoke) access.value = ScreenAccess(false, true, 2)
            return frame
        }
    }

    private fun expanded(json: String): JsonObject {
        val sparse = Json.parseToJsonElement(json).jsonObject
        val defaults = sparse.getValue("node_defaults").jsonObject
        val restored = sparse.getValue("nodes").jsonArray.map { JsonObject(defaults + it.jsonObject) }
        return JsonObject((sparse - "node_defaults") + ("nodes" to JsonArray(restored)))
    }

    @Test fun unchangedLegacyBytesAndNoOverheadForSmallResults(): Unit = runBlocking {
        val p = Port()
        val e = ScreenObservationToolExecutor(p) { true }
        p.frame = snapshot.copy(nodes = listOf(leaf), observationId = null)
        val legacy = """{"status":"observed","package_name":"fixture.app","window_id":9,"sequence":4,"captured_at_elapsed_ms":7,"truncated":true,"stable":true,"nodes":[{"index":0,"text":"","description":"","role":"Text","bounds":[0,1,2,3],"clickable":false,"editable":false,"scrollable":false,"enabled":true}]}"""
        listOf("{}", """{"compact":false}""", """{"compact":true}""").forEachIndexed { i, args ->
            val call = ToolCall("small-$i", "device_observe", args)
            assertEquals(ToolResult.NeedsApproval, e.invoke(call))
            assertEquals(legacy, (e.approve(call.callId) as ToolResult.Value).json)
        }
        val empty = snapshot.copy(nodes = emptyList())
        assertEquals(ScreenObservationToolExecutor.render(empty, false), ScreenObservationToolExecutor.render(empty, true))
    }

    @Test fun actualRenderedBytesAndLosslessReconstruction(): Unit = runBlocking {
        for (tool in listOf("device_observe", "device_wait_for")) {
            val p = Port()
            val e = ScreenObservationToolExecutor(p) { true }
            val args = if (tool == "device_observe") """{"compact":true}""" else """{"compact":true,"text":"搜索"}"""
            val call = ToolCall("compact", tool, args)
            assertEquals(ToolResult.NeedsApproval, e.invoke(call))
            assertEquals(0, p.reads)
            val result = e.approve(call.callId) as ToolResult.Value
            val full = requireNotNull(ScreenObservationToolExecutor.render(snapshot, false))
            assertEquals(Json.parseToJsonElement(full), expanded(result.json))
            val bytes = result.json.toByteArray().size
            val original = full.toByteArray().size
            println("$tool nodes=100 full_utf8=$original compact_utf8=$bytes")
            assertTrue(bytes < original * 0.75)
            assertEquals(result, e.invoke(call))
            p.changes.value++
            assertTrue(e.invoke(call) is ToolResult.Denied)
            assertEquals(1, p.reads)
        }
    }

    @Test fun invalidFlagsAndMissingConditionsReadNothing(): Unit = runBlocking {
        val p = Port()
        val e = ScreenObservationToolExecutor(p) { true }
        val flags = listOf("null", "1", "0", "\"true\"", "\"false\"", "[]", "{}")
        flags.forEachIndexed { index, flag ->
            assertTrue(e.invoke(ToolCall("a$index", "device_observe", """{"compact":$flag}""")) is ToolResult.Invalid)
            assertTrue(e.invoke(ToolCall("b$index", "device_wait_for", """{"compact":$flag,"text":"x"}""")) is ToolResult.Invalid)
        }
        assertTrue(e.invoke(ToolCall("missing", "device_wait_for", """{"compact":true}""")) is ToolResult.Invalid)
        assertEquals(0, p.reads)
    }

    @Test fun fullUtf8LimitStillAppliesAndRevocationWithholdsContent(): Unit = runBlocking {
        val p = Port()
        val e = ScreenObservationToolExecutor(p) { true }
        // Each row fits the field length bound. The full UTF-8 JSON exceeds 96 KiB,
        // while removing default fields would make it fit.
        p.frame = snapshot.copy(nodes = oversizedObservationNodes())
        val full = ScreenObservationToolExecutor.observation(p.frame, null)
        val bytes = full.toString().toByteArray().size
        val sparseBytes = ScreenObservationToolExecutor.compactObservation(full).toByteArray().size
        assertTrue(bytes > ScreenObservationWait.RESULT_LIMIT_BYTES)
        assertTrue(sparseBytes < ScreenObservationWait.RESULT_LIMIT_BYTES)
        println("guard nodes=160 full_utf8=$bytes compact_utf8=$sparseBytes")
        val call = ToolCall("large", "device_observe", """{"compact":true}""")
        assertEquals(ToolResult.NeedsApproval, e.invoke(call))
        assertTrue(e.approve(call.callId) is ToolResult.Invalid)
        p.frame = snapshot
        p.revoke = true
        val revoked = call.copy(callId = "revoked")
        assertEquals(ToolResult.NeedsApproval, e.invoke(revoked))
        assertTrue(e.approve(revoked.callId) is ToolResult.Denied)
        assertEquals(2, p.reads)
    }
}

// Escaped control characters expand to six JSON bytes. This fits the 12,000-character
// tree budget while exceeding the wire cap before the default fields are removed.
internal fun oversizedObservationNodes(): List<ScreenNode> = List(160) {
    ScreenNode(it, if (it == 0) null else 0, "\u0001".repeat(71), "", "Text",
        listOf(1000, 1100, 1200, 1300), true, false, false, true, listOf("click", "long_click"))
}
