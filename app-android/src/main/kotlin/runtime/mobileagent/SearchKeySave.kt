// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import runtime.mobileagent.domain.WebSearchProvider
import runtime.mobileagent.domain.SecretStatus
import runtime.mobileagent.feature.settings.SearchSaveFeedback

internal data class SearchSettingsSnapshot(
    val providerId: String = "brave",
    val revision: Long? = null,
    val configured: Boolean = false,
    val enabled: Boolean = false,
) {
    fun targetFor(expectedId: String): Pair<WebSearchProvider, Long>? {
        if (providerId != expectedId || revision == null) return null
        val provider = WebSearchProvider.fromId(providerId) ?: return null
        return provider to revision
    }
}

internal fun AppContainer.searchSettingsSnapshot(): SearchSettingsSnapshot = db.transaction {
    val provider = settings.webSearchProvider()
    val ref = settings.webSearchSecretRef(provider)
    val configured = ref != null && secrets.inventory().status(ref) == SecretStatus.ACTIVE
    SearchSettingsSnapshot(
        provider?.id.orEmpty(), settings.webSearchRevision(), configured,
        configured && settings.webSearchEnabled(provider),
    )
}

internal fun SearchSaveFeedback.forSnapshot(
    before: SearchSettingsSnapshot,
    after: SearchSettingsSnapshot,
): SearchSaveFeedback = when {
    this == SearchSaveFeedback.SAVING -> this
    before.providerId != after.providerId -> SearchSaveFeedback.NONE
    this == SearchSaveFeedback.SAVED && (before.revision != after.revision || !after.enabled) -> SearchSaveFeedback.NONE
    else -> this
}

internal fun String.validSearchKey() = length in 1..4096 && all { it.code in 33..126 }

/** Protect a newly encrypted key against a concurrent provider switch, replacement or revocation. */
internal suspend fun saveSearchKey(
    container: AppContainer,
    provider: WebSearchProvider,
    revision: Long,
    key: String,
): SearchSaveFeedback = withContext(Dispatchers.IO) {
    val settings = container.settings
    val ref = "search:${provider.id}:${UUID.randomUUID()}"
    fun current() = settings.webSearchProvider() == provider && settings.webSearchRevision() == revision
    try {
        if (!current()) return@withContext SearchSaveFeedback.CHANGED
        val context = kotlinx.coroutines.currentCoroutineContext()
        container.secrets.putAndBind(ref, key.toCharArray()) {
            context.ensureActive()
            if (!current()) throw SearchSettingsChanged()
            val previous = settings.webSearchSecretRef(provider)
            settings.setWebSearch(ref, enabled = true, provider = provider)
            if (previous != null) container.secrets.inventory().retire(previous)
        }
        SearchSaveFeedback.SAVED
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: SearchSettingsChanged) {
        SearchSaveFeedback.CHANGED
    } catch (_: Exception) {
        SearchSaveFeedback.FAILED
    }
}

private class SearchSettingsChanged : Exception()
