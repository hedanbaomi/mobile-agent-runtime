// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import runtime.mobileagent.domain.ApiFormat
import runtime.mobileagent.domain.ModelProfile
import runtime.mobileagent.domain.ModelRole
import runtime.mobileagent.domain.ProviderProfile

class ProviderCheckSelectionTest {
    private val provider = ProviderProfile(
        "p", "Fixture", ApiFormat.OPENAI_COMPATIBLE, "https://example.invalid", revision = 1,
    )
    private val original = ModelProfile(
        "id", "p", ModelRole.CHAT, "example", setOf("stream"), contextLimit = 4096, outputLimit = 32, revision = 1,
    )
    private val saved = original.copy(contextWindowValue = 32000, revision = 2)

    @Test fun directoryReadUpdatesOnlyTheOriginalModelRegardlessOfPosition() {
        val other = original.copy(id = "other")
        val rows = mutableListOf(other, original)
        assertEquals(32000, publishContextWindow(listOf(provider), rows, provider, original, saved))
        assertEquals(listOf(other, saved), rows)
    }

    @Test fun deletedOrEditedTargetsCannotBeReplacedByALateDirectoryResult() {
        val manual = original.copy(contextLimit = 8192, revision = 2)
        val rows = mutableListOf(manual)
        assertNull(publishContextWindow(listOf(provider), rows, provider, original, saved))
        assertEquals(listOf(manual), rows)
        rows.clear()
        assertNull(publishContextWindow(listOf(provider), rows, provider, original, saved))
        assertTrue(rows.isEmpty())
        rows.add(original)
        assertNull(publishContextWindow(listOf(provider.copy(revision = 2)), rows, provider, original, saved))
        assertNull(publishContextWindow(listOf(provider), rows, provider, original, null))
        assertEquals(listOf(original), rows)
    }
}
