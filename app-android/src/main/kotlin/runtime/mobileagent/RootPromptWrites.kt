// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import runtime.mobileagent.data.SettingsRepository
import runtime.mobileagent.domain.AppSettings
import runtime.mobileagent.feature.settings.PromptWriteFeedback
import runtime.mobileagent.feature.settings.SettingsEditDrafts

internal val AppSettings.effectiveRootPrompt: String
    get() = globalRootPromptOverride ?: SettingsRepository.DEFAULT_GLOBAL_ROOT_PROMPT

/** Called on Main. Only a confirmed write and readback can release the prompt draft. */
internal fun CoroutineScope.writeRootPrompt(
    drafts: SettingsEditDrafts,
    writeAndRead: () -> AppSettings,
    publish: (AppSettings) -> Unit,
) {
    if (!drafts.beginPromptWrite()) return
    launch {
        val saved = try {
            withContext(Dispatchers.IO) { writeAndRead() }
        } catch (cancel: CancellationException) {
            drafts.finishPromptWrite(PromptWriteFeedback.IDLE)
            throw cancel
        } catch (_: Exception) {
            drafts.finishPromptWrite(PromptWriteFeedback.FAILED)
            return@launch
        }
        publish(saved)
        drafts.finishPromptWrite(PromptWriteFeedback.SAVED)
    }
}
