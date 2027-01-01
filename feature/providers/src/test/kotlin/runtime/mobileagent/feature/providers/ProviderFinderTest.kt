// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.providers

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProviderFinderTest {
    private val entries = listOf(
        ProviderEntry(
            ProviderCardUi("one", "North Lab", "https://user:secret@alpha.example:9443/private-path?token=not-indexed", "OPENAI_RESPONSES"),
            listOf("first", "chat-distinct"), "OpenAI Responses", 1,
        ),
        ProviderEntry(
            ProviderCardUi("two", "North Lab", "https://beta.example/v1", "GOOGLE_AI_STUDIO"),
            listOf("gemini-demo"), "Google AI Studio", 2,
        ),
        ProviderEntry(
            ProviderCardUi("three", "研究所", "bad://[invalid", "GOOGLE_VERTEX_EXPRESS"),
            emptyList(), "Google Vertex AI Express", 3,
        ),
    )

    @Test fun matchingUsesVisibleFieldsAndShowsTheMatchingModelEvenWhenItIsNotFirst() {
        assertEquals("alpha.example:9443", entries.first().host)
        assertEquals("one", findProviders(entries, "ＡＬＰＨＡ．example:9443").single().entry.id)
        assertEquals("one", findProviders(entries, "responses").single().entry.id)
        assertEquals("chat-distinct", findProviders(entries, " CHAT＿Distinct ").single().model)
        assertEquals("two", findProviders(entries, "AI Studio").single().entry.id)
        assertEquals("three", findProviders(entries, "Vertex Express").single().entry.id)
        assertEquals("three", findProviders(entries, "研究").single().entry.id)
        assertEquals(listOf("one", "two"), findProviders(entries, "north lab").map { it.entry.id })
        assertEquals(entries, findProviders(entries, "  ").map { it.entry })
    }

    @Test fun pathsRawAuthoritiesAndInternalIdsAreNotSearchKeys() {
        for (text in listOf("secret", "private-path", "token", "not-indexed", "three", "invalid", "___")) {
            assertTrue(findProviders(entries, text).isEmpty(), text)
        }
    }
}
