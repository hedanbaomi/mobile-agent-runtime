// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QuoteReplyTest {
    @Test fun preservesCodeIndentationAndMarksEveryLineOfTheQuote() {
        val parts = replyPassages("one\r\ntwo\r\n\r\n    indented\r\n\r\n")
        assertEquals(listOf("one\ntwo", "    indented"), parts)
        assertEquals("> one\n> two\n>\n>     indented\n\nmy question", prependQuote(parts, "my question"))
    }

    @Test fun unbrokenTextIsBoundedWithoutLosingASurrogatePair() {
        val original = "a".repeat(799) + "🧭" + "z".repeat(40_000)
        val parts = replyPassages(original)
        assertTrue(parts.all { it.length <= 800 && !it.last().isHighSurrogate() && !it.first().isLowSurrogate() })
        assertEquals(original, parts.joinToString(""))
    }
}
