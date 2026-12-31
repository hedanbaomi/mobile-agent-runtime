// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import runtime.mobileagent.domain.ModelProfile
import runtime.mobileagent.domain.ProviderProfile
import runtime.mobileagent.ui.ActivityLocaleConfiguration

/** Kept in memory only. A missing model must never become a request to delete its provider. */
internal sealed class ProviderRemoval(val provider: ProviderProfile) {
    class Service(provider: ProviderProfile) : ProviderRemoval(provider)
    class Model(provider: ProviderProfile, val model: ModelProfile) : ProviderRemoval(provider)
}

private class RemovalResult(
    val notice: Int,
    val providers: List<ProviderProfile>,
    val models: List<ModelProfile>,
)

// Recheck the exact records that were displayed, references and deletion under the same
// write lock. The repository owns reference protection and secret retirement.
private fun AppContainer.removeAndRefresh(target: ProviderRemoval) = db.transaction {
    val provider = target.provider
    val notice = if (profiles.getProvider(provider.id) != provider) {
        R.string.provider_remove_changed
    } else when (target) {
        is ProviderRemoval.Model -> when {
            target.model.providerId != provider.id || profiles.getModel(target.model.id) != target.model ->
                R.string.provider_remove_changed
            profiles.deleteModel(target.model.id) -> R.string.provider_model_removed
            else -> R.string.provider_model_in_use
        }
        is ProviderRemoval.Service -> if (profiles.deleteProvider(provider.id)) R.string.provider_removed
            else R.string.provider_still_in_use
    }
    RemovalResult(notice, profiles.listProviders(), profiles.listModels())
}

internal fun ProvidersViewModel.removeConfirmed(
    target: ProviderRemoval,
    worker: CoroutineDispatcher = Dispatchers.IO,
) {
    if (deleting.value || busy.value) return
    deleting.value = true
    clearProbe()
    viewModelScope.launch {
        val app = getApplication<MobileAgentApp>()
        try {
            // Cancellation can stop queued work. Once entered, the synchronous transaction
            // finishes or rolls back as one unit.
            val result = withContext(worker) { app.container.removeAndRefresh(target) }
            providers.clear()
            providers.addAll(result.providers)
            models.clear()
            models.addAll(result.models)
            status.value = ActivityLocaleConfiguration().attach(app).getString(result.notice)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status.value = ActivityLocaleConfiguration().attach(app).getString(R.string.provider_remove_failed)
        } finally {
            deleting.value = false
        }
    }
}
