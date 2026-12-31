// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import runtime.mobileagent.data.ProfileRepository
import runtime.mobileagent.domain.ModelProfile
import runtime.mobileagent.domain.ProviderProfile

/** The displayed configuration may be older than the database in another window. */
class ProviderCheckSelection(
    private val provider: ProviderProfile?,
    private val model: ModelProfile?,
) {
    internal fun currentProvider(profiles: ProfileRepository, currentModel: ModelProfile?): ProviderProfile? {
        if (currentModel == null || currentModel != model || currentModel.providerId != provider?.id) return null
        return profiles.getProvider(currentModel.providerId)?.takeIf { it == provider }
    }
}

/** Apply only the revision that issued the lookup. A later edit wins, including a manual limit. */
internal fun publishContextWindow(
    providers: List<ProviderProfile>,
    models: MutableList<ModelProfile>,
    provider: ProviderProfile,
    original: ModelProfile,
    updated: ModelProfile?,
): Int? {
    if (updated == null || provider !in providers) return null
    val index = models.indexOfFirst { it.id == original.id && it.revision == original.revision }
    if (index < 0) return null
    models[index] = updated
    return updated.contextWindowValue
}
