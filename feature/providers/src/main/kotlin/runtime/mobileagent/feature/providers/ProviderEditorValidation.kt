// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.providers

import runtime.mobileagent.domain.ApiFormat
import runtime.mobileagent.domain.ProviderEndpointPolicy
import runtime.mobileagent.domain.isGoogleNative
import runtime.mobileagent.domain.validateGoogleNativeBinding
import runtime.mobileagent.provider.openai.OpenAiAdapterFactory

internal data class ProviderEditorValidation(
    val showModelFields: Boolean,
    val budgetError: String?,
    val endpointError: Int?,
    val keyOptional: Boolean,
    val keyError: Int?,
    val modelError: Int?,
    val canSave: Boolean,
)

internal fun ProvidersUiState.editorValidation(zh: Boolean): ProviderEditorValidation {
    val saved = providers.firstOrNull { it.id == draft.id }
    var endpointError: Int? = null
    val endpoint = try {
        ProviderEndpointPolicy.parseBaseUrl(draft.baseUrl).toASCIIString()
    } catch (error: IllegalArgumentException) {
        endpointError = when (error.message) {
            ProviderEndpointPolicy.INVALID_PORT -> R.string.provider_invalid_port
            ProviderEndpointPolicy.INVALID_SCHEME -> R.string.provider_invalid_scheme
            else -> R.string.provider_invalid_url
        }
        null
    }
    val format = ApiFormat.entries.firstOrNull { it.name == draft.apiFormat }
    var modelError: Int? = null
    if (endpoint != null && format != null && format.isGoogleNative()) {
        endpointError = when {
            validateGoogleNativeBinding(format, endpoint) != null -> R.string.provider_replace_project
            !googleTargetValid(format, endpoint, "gemini-probe") ->
                if (format == ApiFormat.GOOGLE_AI_STUDIO) R.string.provider_studio_path else R.string.provider_vertex_path
            else -> null
        }
        val savedModel = models.firstOrNull { it.id == draft.modelProfileId }
        val model = draft.modelId.trim().ifEmpty { savedModel?.modelId.orEmpty() }
        if (endpointError == null && model.isNotEmpty()) {
            modelError = when {
                draft.role.trim().uppercase() !in setOf("CHAT", "VISION") -> R.string.provider_google_role
                !googleTargetValid(format, endpoint, model) -> R.string.provider_google_model
                else -> null
            }
        }
        if (draft.id != null && draft.id == selectedProviderId && endpointError == null && modelError == null &&
            models.any { it.id != draft.modelProfileId && (it.role !in setOf("CHAT", "VISION") ||
                !googleTargetValid(format, endpoint, it.modelId)) }
        ) modelError = R.string.provider_incompatible_models
    }
    val key = draft.apiKey.trim()
    val keyError = when {
        key.startsWith("Bearer ", ignoreCase = true) -> R.string.provider_bearer_error
        headerName.containsMatchIn(key) -> R.string.provider_header_error
        key.any { it.code !in 33..126 } -> R.string.provider_key_characters
        else -> null
    }
    val keyOptional = saved != null && saved.secretConfigured && saved.apiFormat == draft.apiFormat &&
        saved.baseUrl == endpoint
    // The save path ignores all model settings when creating a provider without a model.
    val showModelFields = draft.modelProfileId != null || draft.modelId.isNotBlank()
    val budgetError = if (showModelFields) providerBudgetError(
        draft.contextLimit, draft.outputLimit, draft.outputLimitMode, draft.contextLimitMode,
        draft.contextWindowValue, zh,
    ) else null
    return ProviderEditorValidation(
        showModelFields, budgetError, endpointError, keyOptional, keyError, modelError,
        canSave = !loading && draft.name.isNotBlank() && endpoint != null && endpointError == null &&
            keyError == null && modelError == null && budgetError == null &&
            (keyOptional || draft.apiKey.isNotBlank()),
    )
}

private val headerName = Regex("^(?:authorization|x-goog-api-key|x-api-key|api-key) *:", RegexOption.IGNORE_CASE)

private fun googleTargetValid(format: ApiFormat, endpoint: String, model: String): Boolean = try {
    OpenAiAdapterFactory.requestEndpoint(format, endpoint, model)
    true
} catch (_: IllegalArgumentException) {
    false
}

internal fun ProviderDraft.withBaseUrl(next: String): ProviderDraft {
    if (apiKey.isEmpty() || baseUrl == next) return copy(baseUrl = next)
    fun canonical(value: String) = try {
        ProviderEndpointPolicy.parseBaseUrl(value).toASCIIString()
    } catch (_: IllegalArgumentException) {
        null
    }
    val sameTarget = canonical(baseUrl)?.let { it == canonical(next) } == true
    return copy(baseUrl = next, apiKey = if (sameTarget) apiKey else "")
}
