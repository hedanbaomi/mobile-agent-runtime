// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import runtime.mobileagent.data.SettingsRepository
import runtime.mobileagent.domain.AppSettings
import runtime.mobileagent.feature.settings.PromptWriteFeedback
import runtime.mobileagent.feature.settings.SettingsEditDrafts

class RootPromptWritesTest {
    @Test
    fun writesOffCallerThreadOnceAndPublishesConfirmedValueOnCaller() {
        val drafts = SettingsEditDrafts()
        val caller = Thread.currentThread()
        val saved = AppSettings(globalRootPromptOverride = "normalized", globalRootPromptRevision = 7)
        val published = mutableListOf<AppSettings>()
        runBlocking {
            writeRootPrompt(drafts, {
                assertNotSame(caller, Thread.currentThread())
                saved
            }) {
                assertSame(caller, Thread.currentThread())
                published.add(it)
            }
            assertEquals(PromptWriteFeedback.WRITING, drafts.promptFeedback)
            writeRootPrompt(drafts, { throw AssertionError("duplicate") }) { published.add(it) }
        }
        assertEquals(listOf(saved), published)
        assertEquals(PromptWriteFeedback.SAVED, drafts.promptFeedback)
        assertEquals("normalized", saved.effectiveRootPrompt)
        assertEquals("", saved.copy(globalRootPromptOverride = "").effectiveRootPrompt)
        assertEquals(SettingsRepository.DEFAULT_GLOBAL_ROOT_PROMPT, AppSettings().effectiveRootPrompt)
    }

    @Test
    fun failureAndCancellationNeverPublishAndAllowRetry() {
        val drafts = SettingsEditDrafts()
        val published = mutableListOf<AppSettings>()
        runBlocking {
            writeRootPrompt(drafts, { throw IOException("disk") }) { published.add(it) }
        }
        assertEquals(PromptWriteFeedback.FAILED, drafts.promptFeedback)
        runBlocking {
            writeRootPrompt(drafts, { throw CancellationException() }) { published.add(it) }
        }
        assertEquals(PromptWriteFeedback.IDLE, drafts.promptFeedback)
        runBlocking {
            writeRootPrompt(drafts, { AppSettings() }) { published.add(it) }
        }
        assertEquals(listOf(AppSettings()), published)
        assertEquals(PromptWriteFeedback.SAVED, drafts.promptFeedback)
    }
}
