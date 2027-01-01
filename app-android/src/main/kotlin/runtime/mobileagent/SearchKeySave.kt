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
    fun targetFor(expectedId: String, requireKey: Boolean = false): Pair<WebSearchProvider, Long>? {
        if (requireKey && !configured) return null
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

private val completedUpdates = setOf(
    SearchSaveFeedback.SAVED, SearchSaveFeedback.REMOVED,
    SearchSaveFeedback.ENABLED, SearchSaveFeedback.DISABLED,
)

internal fun SearchSaveFeedback.forSnapshot(
    before: SearchSettingsSnapshot,
    after: SearchSettingsSnapshot,
): SearchSaveFeedback = when {
    busy -> this
    before.providerId != after.providerId -> SearchSaveFeedback.NONE
    before != after && this in completedUpdates -> SearchSaveFeedback.NONE
    this == SearchSaveFeedback.SAVED && !after.enabled -> SearchSaveFeedback.NONE
    else -> this
}

/** A refresh can observe a different provider or a later write before the save returns. */
internal fun SearchSaveFeedback.forCompletion(
    providerId: String,
    revision: Long,
    current: SearchSettingsSnapshot,
): SearchSaveFeedback = when {
    current.providerId != providerId -> SearchSaveFeedback.NONE
    this != SearchSaveFeedback.SAVED || current.revision == revision -> this
    current.revision == revision + 1 && current.enabled -> this
    else -> SearchSaveFeedback.NONE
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

/** An overlapping refresh may already show this write, but must not lose a newer one. */
internal fun SearchSettingsSnapshot?.unlessSuperseded(
    displayed: SearchSettingsSnapshot,
    current: SearchSettingsSnapshot,
): SearchSettingsSnapshot? = this?.takeIf { current == displayed || current == it }

internal fun bindingFeedback(enabled: Boolean?) = when (enabled) {
    true -> SearchSaveFeedback.ENABLED
    false -> SearchSaveFeedback.DISABLED
    null -> SearchSaveFeedback.REMOVED
}

/** A null enablement removes the current binding. Never revive a replaced or retired ref. */
internal suspend fun AppContainer.updateSearchBinding(
    provider: WebSearchProvider,
    revision: Long,
    enabled: Boolean?,
): SearchSettingsSnapshot? = withContext(Dispatchers.IO) {
    val context = kotlinx.coroutines.currentCoroutineContext()
    db.transaction {
        context.ensureActive()
        if (settings.webSearchProvider() != provider || settings.webSearchRevision() != revision) {
            return@transaction null
        }
        val ref = settings.webSearchSecretRef(provider) ?: return@transaction null
        val inventory = secrets.inventory()
        if (inventory.status(ref) != SecretStatus.ACTIVE) return@transaction null
        if (enabled == null) {
            settings.setWebSearch(null, false, provider)
            inventory.retire(ref)
        } else {
            settings.setWebSearch(ref, enabled, provider)
        }
        SearchSettingsSnapshot(provider.id, settings.webSearchRevision(), configured = enabled != null, enabled = enabled == true)
    }
}

private class SearchSettingsChanged : Exception()
