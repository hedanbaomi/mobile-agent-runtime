// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import runtime.mobileagent.domain.ApiFormat
import runtime.mobileagent.domain.EntityId
import runtime.mobileagent.domain.ModelProfile
import runtime.mobileagent.domain.BudgetValidationError
import runtime.mobileagent.domain.ContextLimitMode
import runtime.mobileagent.domain.validateBudgetSelection
import runtime.mobileagent.domain.ContextLimitSource
import runtime.mobileagent.domain.OutputLimitMode
import runtime.mobileagent.domain.contextWindowTarget
import runtime.mobileagent.domain.ProviderDestinationBinding
import runtime.mobileagent.domain.ProviderEndpointPolicy
import runtime.mobileagent.domain.ProviderProfile
import runtime.mobileagent.domain.withEndpoint
import runtime.mobileagent.diagnostics.ProviderModelSavePhase
import runtime.mobileagent.feature.providers.parsePositiveProviderBudget
import runtime.mobileagent.provider.ContextWindowProducer
import runtime.mobileagent.provider.openai.OpenAiAdapterFactory
import runtime.mobileagent.provider.SecretRedactor
import kotlinx.coroutines.CancellationException

internal class ProviderWriteSource(val provider: ProviderProfile?, val model: ModelProfile?)

private class ProviderEditConflict : IllegalStateException("配置已更改，请重新打开表单。")

internal sealed interface ProviderWriteResult {
    val message: String

    class Failed(
        override val message: String,
        val refreshed: Pair<List<ProviderProfile>, List<ModelProfile>>?,
    ) : ProviderWriteResult
    class Saved(
        val provider: ProviderProfile,
        val model: ModelProfile?,
        val providers: List<ProviderProfile>,
        val models: List<ModelProfile>,
        override val message: String,
    ) : ProviderWriteResult
}

/** The editor only consumes this receipt. Never put the draft or a credential in saved state. */
internal class ProviderEditorResult(
    val providerId: String?,
    val configuredChat: Boolean,
    guided: Boolean = false,
) {
    val returnToChat: Boolean = guided && configuredChat && providerId != null
}

/** Blocking validation, Keystore access, transaction and readback. No Compose or navigation state here. */
internal class ProviderDraftWriter(private val app: MobileAgentApp) {
    fun persist(
        draft: ProviderDraft,
        previous: ProviderProfile?,
        modelAtSubmit: ModelProfile?,
    ): ProviderWriteResult {
        runCatching {
            app.diagnostics.recordProviderModelSave(
                ProviderModelSavePhase.START,
                draft.capabilities,
                draft.role.name,
            )
        }
        return try {
            if (previous?.id != draft.providerId || modelAtSubmit?.id != draft.modelProfileId) throw ProviderEditConflict()
            require(draft.name.isNotBlank()) { "请填写名称。" }
            val endpoint = ProviderEndpointPolicy.parseBaseUrl(draft.baseUrl)
            val apiFormat = runCatching { ApiFormat.valueOf(draft.apiFormat.trim()) }
                .getOrElse { throw IllegalArgumentException("API 格式不受支持。") }
            require(draft.providerId == null || previous != null) { "服务已被删除，请重新打开表单。" }
            require(previous != null || draft.apiKey.isNotBlank()) { "新服务需要凭据；密钥只会以 Keystore 密文保存。" }
            require(previous == null || (previous.baseUrl == endpoint.toASCIIString() && previous.apiFormat == apiFormat) || draft.apiKey.isNotBlank()) {
                "服务目标或认证格式发生变化，请重新填写该目标的凭据；不会复用旧目标的密钥。"
            }
            val providerId = previous?.id ?: EntityId.random().value
            val saveModel = draft.modelId.isNotBlank() || draft.modelProfileId != null
            var parameters: JsonObject = JsonObject(emptyMap())
            var modelPrevious: ModelProfile? = null
            var effectiveModelId = draft.modelId.trim()
            var contextLimit = 0
            var outputLimit = 0
            var declaredWindow: Int? = null
            if (saveModel) {
                modelPrevious = modelAtSubmit
                require(draft.modelProfileId == null || modelPrevious != null) { "模型已被删除，请重新打开表单。" }
                require(modelPrevious == null || modelPrevious.providerId == providerId) { "模型不属于当前服务。" }

                // Use modelId from draft or fall back to existing model's modelId
                effectiveModelId = draft.modelId.trim().takeIf { it.isNotBlank() }
                    ?: modelPrevious?.modelId
                    ?: error("请填写模型 ID。")

                // Validation follows the selected mode and the sources the user can
                // actually see: a hidden legacy number must never decide the result.
                val manualWindow = parsePositiveProviderBudget(draft.contextLimit)
                val declaredWindowRaw = if (draft.contextLimitMode == ContextLimitMode.AUTO) {
                    draft.contextWindowValue.trim().takeIf { it.isNotEmpty() }?.let {
                        parsePositiveProviderBudget(it)
                    }
                } else {
                    null
                }
                when (validateBudgetSelection(
                    manualContext = manualWindow,
                    manualOutput = parsePositiveProviderBudget(draft.outputLimit),
                    contextMode = draft.contextLimitMode,
                    outputMode = draft.outputLimitMode,
                    declaredWindow = declaredWindowRaw,
                    declaredWindowRawFilled = draft.contextLimitMode == ContextLimitMode.AUTO && draft.contextWindowValue.isNotBlank(),
                )) {
                    BudgetValidationError.MANUAL_CONTEXT_REQUIRED -> error("手动上下文窗口必须是正整数。")
                    BudgetValidationError.DECLARED_WINDOW_INVALID -> error("已知上下文窗口必须是正整数。")
                    BudgetValidationError.MANUAL_OUTPUT_REQUIRED -> error("手动输出预算必须是正整数。")
                    BudgetValidationError.OUTPUT_EXCEEDS_WINDOW -> error("输出预算不能超过已知的上下文窗口。")
                    null -> Unit
                }
                // Persisted values: MANUAL keeps its number, AUTO stores 0 for the
                // ignored numeric columns (the mode is the source of truth).
                contextLimit = manualWindow ?: 0
                outputLimit = if (draft.outputLimitMode == OutputLimitMode.MANUAL) {
                    parsePositiveProviderBudget(draft.outputLimit) ?: 0
                } else {
                    0
                }
                declaredWindow = if (draft.contextLimitMode == ContextLimitMode.AUTO) {
                    draft.contextWindowValue.trim().takeIf { it.isNotEmpty() }?.let {
                        parsePositiveProviderBudget(it) ?: error("已知上下文窗口必须是正整数。")
                    }
                } else {
                    null
                }
                val parsed = Json.parseToJsonElement(draft.parametersJson)
                require(parsed is JsonObject) { "模型参数必须是 JSON 对象。" }
                rejectReserved(parsed, apiFormat)
                parameters = parsed
            }
            OpenAiAdapterFactory.validateDraftSave(
                format = apiFormat,
                baseUrl = endpoint.toASCIIString(),
                saveModel = saveModel,
                draftRole = draft.role,
                effectiveModelId = effectiveModelId,
                existingModels = app.container.profiles.listModels(providerId),
                editingModelId = modelPrevious?.id,
            )
            val provider = ProviderProfile(
                id = providerId, name = draft.name.trim(), apiFormat = apiFormat,
                baseUrl = endpoint.toASCIIString(), secretRef = if (draft.apiKey.isNotBlank()) "provider:$providerId:${EntityId.random().value}" else previous!!.secretRef,
                headerSecretRefs = ProviderDestinationBinding.headerSecretRefsForSave(previous, endpoint.toASCIIString(), newApiFormat = apiFormat),
                nonSecretHeaders = previous?.nonSecretHeaders.orEmpty(),
                revision = (previous?.revision ?: 0) + 1,
            )
            val target = contextWindowTarget(providerId, endpoint.toASCIIString(), effectiveModelId)
            val declaredFact = ContextWindowProducer().userDeclared(target, declaredWindow)
            // An unrelated edit must retain a verified catalog fact without
            // relabeling it as a user declaration or requiring a new network read.
            val windowFact = if (draft.contextLimitMode == ContextLimitMode.AUTO && declaredWindow == null &&
                previous?.apiFormat == apiFormat &&
                modelPrevious?.contextWindowSource == ContextLimitSource.PROVIDER_METADATA &&
                modelPrevious.contextWindowValue?.let { it > 0 } == true &&
                runtime.mobileagent.domain.contextWindowTargetMatches(modelPrevious.contextWindowTarget, target)
            ) {
                declaredFact.copy(value = modelPrevious.contextWindowValue,
                    source = ContextLimitSource.PROVIDER_METADATA,
                    checkedAt = modelPrevious.contextWindowCheckedAt ?: declaredFact.checkedAt)
            } else declaredFact
            val model = if (saveModel) ModelProfile(
                id = modelPrevious?.id ?: EntityId.random().value, providerId = providerId,
                role = draft.role, modelId = effectiveModelId, capabilities = draft.capabilities,
                parameterSchemaJson = modelPrevious?.parameterSchemaJson ?: "{}",
                parametersJson = parameters.toString(), contextLimit = contextLimit, outputLimit = outputLimit,
                outputLimitMode = draft.outputLimitMode,
                contextLimitMode = draft.contextLimitMode,
                contextWindowValue = windowFact.value,
                contextWindowSource = windowFact.source,
                contextWindowTarget = windowFact.target,
                contextWindowCheckedAt = windowFact.checkedAt,
                revision = (modelPrevious?.revision ?: 0) + 1,
            ).withEndpoint() else null
            // Resolve feedback before committing, so formatting cannot turn a saved edit into a failure.
            val resources = runtime.mobileagent.ui.ActivityLocaleConfiguration().attach(app).resources
            val savedMessage = if (model == null) resources.getString(R.string.provider_saved_name, provider.name)
                else resources.getString(R.string.provider_saved_model, provider.name, effectiveModelId)
            val cleanupNotice = resources.getString(R.string.provider_cleanup_deferred)
            // Check the same records again under the write lock. A delayed write must
            // never recreate a deleted target or rotate a key on another revision.
            val lists = app.container.db.transaction {
                val profiles = app.container.profiles
                if (profiles.getProvider(providerId) != previous ||
                    (model != null && profiles.getModel(model.id) != modelPrevious)
                ) throw ProviderEditConflict()
                if (draft.apiKey.isNotBlank()) app.container.secrets.put(provider.secretRef, draft.apiKey.toCharArray())
                profiles.upsertProviderAndModel(provider, model)
                profiles.listProviders() to profiles.listModels()
            }
            // A replacement key gets a fresh reference. Retire the previous
            // reference only after the provider row points at the new one;
            // SecretInventory also considers shared/header and immutable-snapshot
            // references before retiring, so this cannot invalidate a shared key.
            val oldSecretCleanupFailed = previous?.secretRef
                ?.takeIf { it.isNotBlank() && it != provider.secretRef }
                ?.let { oldRef ->
                    runCatching { app.container.secrets.inventory().retireIfUnreferenced(oldRef) }.isFailure
                } == true
            val message = if (oldSecretCleanupFailed) "$savedMessage $cleanupNotice" else savedMessage
            runCatching {
                app.diagnostics.recordProviderModelSave(
                    ProviderModelSavePhase.SUCCESS,
                    draft.capabilities,
                    draft.role.name,
                )
            }
            ProviderWriteResult.Saved(provider, model, lists.first, lists.second, message)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            runCatching {
                app.diagnostics.recordProviderModelSave(
                    ProviderModelSavePhase.FAILURE,
                    draft.capabilities,
                    draft.role.name,
                    error,
                )
            }
            val message = runCatching { localizedSaveError(error.message ?: "保存失败。") }
                .getOrDefault(app.getString(R.string.provider_storage_failure))
            val refreshed = if (error is ProviderEditConflict) runCatching {
                app.container.db.transaction {
                    app.container.profiles.listProviders() to app.container.profiles.listModels()
                }
            }.getOrNull() else null
            ProviderWriteResult.Failed(
                SecretRedactor.redact(message, listOf(draft.apiKey).filter { it.isNotBlank() }), refreshed,
            )
        }
    }

    private fun localizedSaveError(message: String): String {
        val chinese = when (app.container.settings.get().locale) {
            runtime.mobileagent.domain.LocalePreference.ZH_CN -> true
            runtime.mobileagent.domain.LocalePreference.EN_US -> false
            runtime.mobileagent.domain.LocalePreference.SYSTEM -> app.resources.configuration.locales.get(0)?.language == "zh"
        }
        if (chinese) return when (message) {
            ProviderEndpointPolicy.INVALID_BASE_URL -> "服务地址必须是有效的 Base URL，不能含凭据、查询或片段。"
            ProviderEndpointPolicy.INVALID_SCHEME -> "服务地址必须使用 HTTP 或 HTTPS。"
            ProviderEndpointPolicy.INVALID_PORT -> "服务地址端口必须在 1—65535 之间。"
            else -> message
        }
        return when (message) {
            "请填写名称。" -> "Enter a name."
            "请填写模型 ID。" -> "Enter a model ID."
            "服务地址必须是有效的 Base URL，不能含凭据、查询或片段。" -> "Enter a valid base URL without credentials, a query, or a fragment."
            "API 格式不受支持。" -> "The API format is unsupported."
            "模型已被删除，请重新打开表单。" -> "This model was deleted. Reopen the form."
            "配置已更改，请重新打开表单。" -> "The configuration changed. Reopen the form."
            "服务已被删除，请重新打开表单。" -> "This provider was deleted. Reopen the form."
            "新服务需要凭据；密钥只会以 Keystore 密文保存。" -> "A new provider needs a credential, stored encrypted with Keystore."
            "服务目标或认证格式发生变化，请重新填写该目标的凭据；不会复用旧目标的密钥。" -> "The destination or authentication format changed. Enter a credential for the new target; the previous target's secret will not be reused."
            "Google 原生格式当前支持聊天与视觉模型。" -> "Google native formats currently support chat and vision models only."
            "请将 Base URL 中的 PROJECT_ID 替换为 Google Cloud 项目 ID。" -> "Replace PROJECT_ID in the Base URL with your Google Cloud project ID."
            "请填写有效的 Google 模型 ID。" -> "Enter a valid Google model ID."
            "Google AI Studio Base URL 需以 /v1beta 或 /v1 结尾。" -> "Google AI Studio Base URL must end with /v1beta or /v1."
            "Google Vertex Express Base URL 需以 /v1/publishers/google 或 /v1beta1/publishers/google 结尾。" ->
                "Google Vertex Express Base URL must end with /v1/publishers/google or /v1beta1/publishers/google."
            "保存失败。" -> "Could not save the provider."
            else -> message
        }
    }

    private fun rejectReserved(element: JsonElement, format: ApiFormat) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                val reserved = setOf("model", "messages", "input", "instructions", "tools", "tool_choice", "stream", "authorization", "api_key", "headers") +
                    if (format.name.startsWith("GOOGLE_")) setOf("contents", "systeminstruction", "system_instruction", "toolconfig", "tool_config", "cachedcontent", "cached_content", "key", "x-goog-api-key") else emptySet()
                require(key.lowercase() !in reserved) { "参数 $key 由运行时控制，不能覆盖。" }
                rejectReserved(value, format)
            }
            is JsonArray -> element.forEach { rejectReserved(it, format) }
            else -> Unit
        }
    }

}
