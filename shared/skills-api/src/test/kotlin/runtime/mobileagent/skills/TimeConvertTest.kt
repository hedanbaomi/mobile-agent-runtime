// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.skills

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TimeConvertTest {
    private val broker = ToolBroker(emptySet(), ToolContext(
        search = { _, _, _ -> error("No search") }, readDocument = { _, _ -> error("No file access") },
    ))

    private fun invoke(args: String, id: String = "time") = broker.invoke(ToolCall(id, "time_convert", args))

    @Test fun schemaMatchesThePermissionlessToolAndConvertsAcrossDatesInOrder() {
        val spec = BuiltinTools.byName.getValue("time_convert")
        assertTrue(spec.capability.isEmpty())
        assertFalse(spec.sideEffect)
        val schema = Json.parseToJsonElement(spec.parametersJson).jsonObject
        assertFalse(schema.getValue("additionalProperties").jsonPrimitive.boolean)
        assertEquals(setOf("at", "to_zones"), schema.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet())
        val output = invoke("""{"at":"2026-01-01T00:15","from_zone":"Asia/Shanghai","to_zones":["UTC","Asia/Kathmandu","+14:00"]}""")
        val result = Json.parseToJsonElement((output as ToolResult.Value).json).jsonObject
        assertEquals("2025-12-31T16:15:00Z", result.getValue("instant").jsonPrimitive.content)
        val times = result.getValue("times").jsonArray.map { it.jsonObject }
        assertEquals(listOf("2025-12-31T16:15Z", "2025-12-31T22:00+05:45", "2026-01-01T06:15+14:00"),
            times.map { it.getValue("date_time").jsonPrimitive.content })
        assertEquals(listOf(-1, -1, 0), times.map { it.getValue("day_shift").jsonPrimitive.int })
        assertEquals("THURSDAY", times.last().getValue("weekday").jsonPrimitive.content)
    }

    @Test fun daylightTransitionsRequireARealAndUnambiguousLocalTime() {
        fun inNewYork(at: String) = invoke(
            """{"at":"$at","from_zone":"America/New_York","to_zones":["UTC"]}""", at,
        )
        assertTrue(inNewYork("2024-03-10T02:30") is ToolResult.Invalid)
        assertTrue(inNewYork("2024-11-03T01:30") is ToolResult.Invalid)
        assertTrue(inNewYork("2024-11-03T01:30-07:00") is ToolResult.Invalid)
        assertTrue((inNewYork("2024-11-03T01:30-04:00") as ToolResult.Value).json.contains("05:30:00Z"))
        assertTrue((inNewYork("2024-11-03T01:30-05:00") as ToolResult.Value).json.contains("06:30:00Z"))
    }

    @Test fun nowUsesOneClockReadingAndReplayDoesNotMoveIt() {
        val args = """{"at":"now","to_zones":["Asia/Shanghai","UTC"]}"""
        val clock = Clock.fixed(Instant.parse("2026-12-31T23:30:00.123Z"), ZoneOffset.ofHours(3))
        val frozen = TimeConvert.execute(Json.parseToJsonElement(args).jsonObject, clock)
        assertTrue(frozen.contains("2027-01-01T07:30+08:00"))
        assertTrue(frozen.contains("2026-12-31T23:30:00Z"))
        val first = invoke(args)
        assertTrue(first is ToolResult.Value)
        assertSame(first, invoke(args))
        assertTrue(invoke(args.replace("now", "2026-09-01T00:00Z")) is ToolResult.Invalid)
    }

    @Test fun invalidArgumentsDoNotGuessAZoneOrReturnPartialResults() {
        listOf(
            "{}", """{"at":"now","to_zones":[]}""", """{"at":"now","to_zones":"UTC"}""",
            """{"at":"now","to_zones":[true]}""", """{"at":"now","to_zones":["UTC","CST"]}""",
            """{"at":"2026-01-01T09:00","to_zones":["UTC"]}""",
            """{"at":"2026-02-30T00:00Z","to_zones":["UTC"]}""",
            """{"at":"now","to_zones":["UTC"],"calendar":true}""",
            """{"at":"now","to_zones":["UTC","UTC","UTC","UTC","UTC","UTC","UTC","UTC","UTC"]}""",
            """{"at":"now","to_zones":["Area/${"x".repeat(64)}"]}""",
        ).forEachIndexed { i, args -> assertTrue(invoke(args, "bad-$i") is ToolResult.Invalid, "case $i") }
    }
}
