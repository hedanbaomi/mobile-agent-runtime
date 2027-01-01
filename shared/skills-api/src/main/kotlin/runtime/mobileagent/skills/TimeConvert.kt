// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.skills

import java.time.Clock
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.*

/** Convert a single instant. No device location, default zone, network or calendar access. */
internal object TimeConvert {
    val spec = ToolSpec(
        name = "time_convert",
        description = "Convert one time to 1–8 IANA zones, e.g. Asia/Shanghai, America/New_York or UTC. " +
            "Use at=now for the current UTC instant, or an ISO date-time with offset (2026-01-02T09:00+08:00). " +
            "For a local time without an offset, supply from_zone. Ask for clarification on ambiguous times. " +
            "day_shift is relative to the source date. Use a new call ID to refresh now.",
        parametersJson = """{"type":"object","additionalProperties":false,"required":["at","to_zones"],
            "properties":{"at":{"type":"string","minLength":1,"maxLength":40},
            "from_zone":{"type":"string","minLength":1,"maxLength":64},
            "to_zones":{"type":"array","minItems":1,"maxItems":8,"items":{"type":"string","minLength":1,"maxLength":64}}}}""",
        capability = "",
        sideEffect = false,
    )

    fun execute(args: JsonObject, clock: Clock = Clock.systemUTC()): String {
        val at = args.getValue("at").jsonPrimitive.content
        require(at.length in 1..40) { "at must be a short ISO date-time or now" }
        val targets = args.getValue("to_zones").jsonArray
        require(targets.size in 1..8) { "Provide 1 to 8 destination zones" }
        val zones = targets.map { zone(it.jsonPrimitive.content) }
        val from = args["from_zone"]?.jsonPrimitive?.content?.let(::zone)
        val source = if (at == "now") {
            clock.instant().truncatedTo(ChronoUnit.SECONDS).atZone(from ?: ZoneOffset.UTC)
        } else parse(at, from)
        return buildJsonObject {
            put("instant", source.toInstant().toString())
            put("source", entry(source, source))
            put("times", buildJsonArray {
                for (zone in zones) add(entry(source.withZoneSameInstant(zone), source))
            })
        }.toString()
    }

    private fun zone(id: String): ZoneId {
        require(id.length in 1..64 && ('/' in id || id == "UTC" || id == "Z" || id[0] in "+-")) {
            "Use an IANA area/city, UTC or a numeric offset instead of a local abbreviation"
        }
        return try {
            ZoneId.of(id)
        } catch (_: DateTimeException) {
            error("Unknown time zone. Use an IANA area/city, UTC or an offset such as +05:30")
        }
    }

    private fun parse(at: String, from: ZoneId?): ZonedDateTime {
        val explicit = try { OffsetDateTime.parse(at) } catch (_: DateTimeParseException) { null }
        if (explicit != null && from == null) return explicit.toZonedDateTime()
        val local = explicit?.toLocalDateTime() ?: try {
            LocalDateTime.parse(at)
        } catch (_: DateTimeParseException) {
            error("Use a valid ISO date-time, e.g. 2026-01-02T09:00, or now")
        }
        requireNotNull(from) { "A local date-time needs from_zone or an explicit UTC offset" }
        val offsets = from.rules.getValidOffsets(local)
        require(offsets.isNotEmpty()) { "This local time does not exist after a clock change. Choose another time." }
        require(explicit != null || offsets.size == 1) {
            "This local time occurs twice. Specify an offset: ${offsets.joinToString(" or ")}"
        }
        val offset = explicit?.offset ?: offsets.single()
        require(offset in offsets) { "The offset is not valid at this local time in from_zone" }
        return ZonedDateTime.ofStrict(local, offset, from)
    }

    private fun entry(value: ZonedDateTime, source: ZonedDateTime) = buildJsonObject {
        put("zone", value.zone.id)
        put("date_time", value.toOffsetDateTime().toString())
        put("weekday", value.dayOfWeek.name)
        put("day_shift", value.toLocalDate().toEpochDay() - source.toLocalDate().toEpochDay())
    }
}
