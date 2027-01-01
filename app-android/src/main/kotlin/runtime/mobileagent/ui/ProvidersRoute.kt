// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.withResumed
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import runtime.mobileagent.MobileAgentApp
import runtime.mobileagent.ProviderRemoval
import runtime.mobileagent.removeConfirmed

@Composable
internal fun ProvidersRoute(entry: NavBackStackEntry, chinese: Boolean, shell: ShellDraftState,
    onRequestEditorClose: () -> Unit, onEditorState: (String, Boolean, (() -> Unit)?) -> Unit,
    onShellDetail: (String, String?, (() -> Unit)?) -> Unit,
    onOpenMcp: () -> Unit, startSetup: Boolean, consumeSetup: () -> Unit, onConfigured: () -> Unit,
) {
    val vm: runtime.mobileagent.ProvidersViewModel = viewModel(viewModelStoreOwner = entry)
    EditorSaveFeedback(vm.saving, shell, runtime.mobileagent.R.string.provider_saving)
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!vm.saving.value) vm.reload()
        resumeTick++
    }
    var editorOpen by rememberSaveable { mutableStateOf(false) }
    var guided by rememberSaveable { mutableStateOf(false) }
    var selectedProviderId by rememberSaveable { mutableStateOf<String?>(null) }
    var providerDraft by rememberSaveable(stateSaver = providerDraftSaver) { mutableStateOf(runtime.mobileagent.feature.providers.ProviderDraft()) }
    var providerBaseline by rememberSaveable(stateSaver = providerDraftSaver) { mutableStateOf(runtime.mobileagent.feature.providers.ProviderDraft()) }
    var providerError by rememberSaveable { mutableStateOf<String?>(null) }
    var probeModelId by rememberSaveable { mutableStateOf<String?>(null) }
    val receipt = vm.editorResult.value
    LaunchedEffect(entry, receipt) {
        if (receipt == null) return@LaunchedEffect
        // An Activity saving its state must leave the result for the resumed destination.
        entry.lifecycle.withResumed {
            if (vm.editorResult.value !== receipt) return@withResumed
            if (receipt.providerId == null) {
                providerError = vm.status.value
            } else {
                guided = false
                editorOpen = false
                providerDraft = providerDraft.copy(apiKey = "")
                providerBaseline = providerDraft
                providerError = null
                selectedProviderId = receipt.providerId
                onEditorState(AppRoutes.PROVIDERS, false, null)
                if (receipt.returnToChat) onConfigured()
            }
            vm.editorResult.value = null
        }
    }
    val providers = vm.providers.toList()
    val models = vm.models.toList()
    val selectedId = selectedProviderId?.takeIf { id -> providers.any { it.id == id } } ?: providers.firstOrNull()?.id
    val dirty = editorOpen && providerDraft != providerBaseline
    val discard = remember(vm) { { vm.endEdit(); guided = false; editorOpen = false; providerDraft = providerDraft.copy(apiKey = ""); providerError = null } }
    LaunchedEffect(dirty) { onEditorState(AppRoutes.PROVIDERS, dirty, discard) }
    LaunchedEffect(editorOpen, providerDraft.id, providerDraft.modelProfileId, chinese) {
        if (editorOpen) {
            val title = when {
                providerDraft.modelProfileId != null -> if (chinese) "编辑模型" else "Edit model"
                providerDraft.id == null -> if (chinese) "添加服务商" else "Add provider"
                else -> if (chinese) "服务商与模型" else "Provider and models"
            }
            onShellDetail(AppRoutes.PROVIDERS, title, onRequestEditorClose)
        } else {
            onShellDetail(AppRoutes.PROVIDERS, null, null)
        }
    }
    val selectedModels = models.filter { it.providerId == selectedId }
    val app = LocalContext.current.applicationContext as MobileAgentApp
    val mcpAvailable by produceState(initialValue = false, app, editorOpen, resumeTick) {
        if (editorOpen) return@produceState
        value = try {
            withContext(Dispatchers.IO) { runtime.mobileagent.McpConfigStore.read(app.container).value != null }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }
    var previewRequest by remember { mutableIntStateOf(0) }
    // A newly opened confirmation always starts without a previous count. A failed or
    // late read cannot re-enable deletion for this request, even for the same provider.
    val preview = key(selectedId, editorOpen, providers, models, resumeTick, previewRequest) {
        produceState<runtime.mobileagent.domain.ProviderDeletePreview?>(initialValue = null) {
            if (editorOpen || selectedId == null || previewRequest == 0) return@produceState
            value = try {
                withContext(Dispatchers.IO) { vm.deletePreview(selectedId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }.value
    }
    val (deleteModelCount, deleteSnapshotCount) = providerDeleteCounts(selectedId, selectedModels.size, preview)
    val removalOwner = providers.singleOrNull { it.id == selectedId }
    val state = runtime.mobileagent.feature.providers.ProvidersUiState(
        providers = providers.map { profile -> providerCardFrom(profile, models) }, selectedProviderId = selectedId,
        models = selectedModels.map(::providerModelFrom), draft = providerDraft,
        modelIdsByProvider = remember(models) { models.groupBy({ it.providerId }, { it.modelId }) },
        // The ViewModel owns the typed operation state.  Do not infer a
        // terminal result from busy=false or parse a status string here.
        probe = if (probeModelId == null) runtime.mobileagent.feature.providers.ProbeUiState()
            else vm.probeState.value,
        editorOpen = editorOpen, loading = vm.busy.value, error = providerError, status = vm.status.value,
        language = if (chinese) "zh-CN" else "en-US", mcpReason = when {
            mcpAvailable -> if (chinese) "MCP 配置入口可用。" else "MCP settings are available."
            else -> if (chinese) "MCP 尚未配置服务器。" else "No MCP server configured."
        },
        mcpEntryEnabled = true, editorError = providerError,
        deleteModelCount = deleteModelCount,
        deleteSnapshotCount = deleteSnapshotCount,
        deletePreviewReady = selectedId != null && preview?.providerId == selectedId,
        deleting = vm.deleting.value,
    )
    fun displayedSelection(modelId: String) = runtime.mobileagent.ProviderCheckSelection(
        providers.singleOrNull { it.id == selectedId },
        selectedModels.singleOrNull { it.id == modelId },
    )
    val actions = runtime.mobileagent.feature.providers.ProvidersActions(
        onSelectProvider = {
            if (selectedId != it) vm.status.value = ""
            selectedProviderId = it
            probeModelId = null
            vm.clearProbe()
        },
        onDraftChange = { nextDraft ->
            if (!vm.saving.value && vm.editorResult.value == null) {
                if (providerDraft.vision != nextDraft.vision) vm.recordCapabilityToggle("image", nextDraft.vision)
                if (providerDraft.tools != nextDraft.tools) vm.recordCapabilityToggle("tools", nextDraft.tools)
                providerDraft = nextDraft
                providerError = null
            }
        },
        onOpenEditor = { id ->
            val provider = providers.firstOrNull { it.id == id }
            vm.beginEdit(provider, null)
            providerDraft = providerDraftFrom(provider, null)
            providerBaseline = providerDraft; providerError = null; editorOpen = true
        },
        onCloseEditor = onRequestEditorClose,
        onSave = submit@{
            if (vm.saving.value || vm.editorResult.value != null || vm.busy.value) return@submit
            val savingModel = providerDraft.modelId.isNotBlank() || providerDraft.modelProfileId != null
            val role = if (savingModel) runCatching { runtime.mobileagent.domain.ModelRole.valueOf(providerDraft.role.trim().uppercase()) }.getOrNull()
                else runtime.mobileagent.domain.ModelRole.CHAT
            if (savingModel && role == null) {
                providerError = if (chinese) "模型角色必须是 CHAT、VISION、EMBEDDING 或 RERANKER。" else "Model role must be CHAT, VISION, EMBEDDING, or RERANKER."
            } else {
                providerError = null
                vm.clearProbe()
                vm.saveFromEditor(runtime.mobileagent.ProviderDraft(
                    providerId = providerDraft.id, modelProfileId = providerDraft.modelProfileId,
                    name = providerDraft.name, baseUrl = providerDraft.baseUrl, apiFormat = providerDraft.apiFormat,
                    modelId = providerDraft.modelId,
                    apiKey = providerDraft.apiKey.trim(), role = role ?: runtime.mobileagent.domain.ModelRole.CHAT,
                    capabilities = buildSet {
                        add("stream"); if (providerDraft.vision) add("image"); if (providerDraft.tools) add("tools")
                        models.firstOrNull { it.id == providerDraft.modelProfileId }?.capabilities.orEmpty()
                            .filter { it !in setOf("image", "tools") }.forEach(::add)
                    }, parametersJson = providerDraft.parametersJson, contextLimit = providerDraft.contextLimit,
                    outputLimit = providerDraft.outputLimit,
                    outputLimitMode = runtime.mobileagent.domain.OutputLimitMode.valueOf(providerDraft.outputLimitMode),
                    contextLimitMode = runtime.mobileagent.domain.ContextLimitMode.valueOf(providerDraft.contextLimitMode),
                    contextWindowValue = providerDraft.contextWindowValue,
                ), guided = guided)
            }
        },
        onDelete = { id ->
            if (removalOwner != null && removalOwner.id == id) {
                vm.deleteProvider(removalOwner)
            }
        },
        onRefreshDeletePreview = { previewRequest++ },
        onEditModel = { id ->
            val model = models.firstOrNull { it.id == id }
            val provider = providers.firstOrNull { it.id == (model?.providerId ?: selectedId) }
            vm.beginEdit(provider, model)
            providerDraft = providerDraftFrom(provider, model)
            providerBaseline = providerDraft; providerError = null; editorOpen = true
        },
        onDeleteModel = { id ->
            val model = selectedModels.singleOrNull { it.id == id }
            if (removalOwner != null && model != null) {
                vm.removeConfirmed(ProviderRemoval.Model(removalOwner, model))
            }
        },
        onProbe = {
            probeModelId = it
            vm.probe(it, approved = true, confirmed = displayedSelection(it))
        },
        onTestConnection = {
            probeModelId = it
            vm.testConnection(it, approved = true, confirmed = displayedSelection(it))
        },
        onCloseProbe = { probeModelId = null; vm.clearProbe() }, onOpenMcpSettings = onOpenMcp,
    )
    LaunchedEffect(startSetup) {
        if (startSetup) {
            // Never guess which existing endpoint should be configured or replace a draft.
            if (!editorOpen && (providers.isEmpty() || (providers.size == 1 && models.isEmpty()))) {
                guided = true
                actions.onOpenEditor(providers.singleOrNull()?.id)
            }
            consumeSetup()
        }
    }
    runtime.mobileagent.feature.providers.ProvidersScreen(
        state,
        actions,
        showPageTitle = false,
        renderEditorAsPage = true,
    )
}

internal fun providerDeleteCounts(
    selectedProviderId: String?,
    selectedModelCount: Int,
    preview: runtime.mobileagent.domain.ProviderDeletePreview?,
): Pair<Int, Int> {
    val matching = preview?.takeIf { it.providerId == selectedProviderId }
    return (matching?.modelCount ?: selectedModelCount) to (matching?.snapshotCount ?: 0)
}

private fun providerCardFrom(profile: runtime.mobileagent.domain.ProviderProfile, models: List<runtime.mobileagent.domain.ModelProfile>) =
    runtime.mobileagent.feature.providers.ProviderCardUi(profile.id, profile.name, profile.baseUrl, profile.apiFormat.name,
        modelCount = models.count { it.providerId == profile.id }, secretConfigured = profile.secretRef.isNotBlank(),
        revision = profile.revision)

private fun providerModelFrom(model: runtime.mobileagent.domain.ModelProfile) =
    runtime.mobileagent.feature.providers.ProviderModelUi(
        id = model.id,
        modelId = model.modelId,
        revision = model.revision,
        role = model.role.name,
        capabilities = model.capabilities,
        endpoint = model.endpoint,
        contextLimit = model.contextLimit,
        outputLimit = model.effectiveOutputTokenLimit(),
        outputLimitMode = model.outputLimitMode.name,
        contextLimitMode = model.contextLimitMode.name,
        contextWindowValue = model.contextWindowValue?.toString().orEmpty(),
        contextWindowSource = model.contextWindowSource,
        // The row re-validates against the live target so a recorded window is
        // never shown as effective on a different provider/endpoint/model.
        contextWindowTarget = model.contextWindowTarget.orEmpty(),
        contextWindowRecorded = model.contextWindowValue != null &&
            model.contextWindowSource != runtime.mobileagent.domain.ContextLimitSource.UNKNOWN,
    )

private fun providerDraftFrom(provider: runtime.mobileagent.domain.ProviderProfile?, model: runtime.mobileagent.domain.ModelProfile?) =
    runtime.mobileagent.feature.providers.ProviderDraft(id = provider?.id, modelProfileId = model?.id,
        name = provider?.name.orEmpty(), baseUrl = provider?.baseUrl.orEmpty(), apiFormat = provider?.apiFormat?.name ?: "OPENAI_COMPATIBLE",
        modelId = model?.modelId.orEmpty(), role = model?.role?.name ?: "CHAT", parametersJson = model?.parametersJson ?: "{}",
        contextLimit = model?.contextLimit?.toString() ?: "32768", outputLimit = model?.effectiveOutputTokenLimit()?.toString() ?: "4096",
        outputLimitMode = (model?.outputLimitMode ?: runtime.mobileagent.domain.OutputLimitMode.AUTO).name,
        contextLimitMode = (model?.contextLimitMode ?: runtime.mobileagent.domain.ContextLimitMode.AUTO).name,
        contextWindowValue = model?.takeIf { it.contextWindowSource == runtime.mobileagent.domain.ContextLimitSource.USER_DECLARED }?.contextWindowValue?.toString() ?: "",
        vision = model?.capabilities?.contains("image") == true, tools = model?.capabilities?.contains("tools") == true)

private val providerDraftSaver: Saver<runtime.mobileagent.feature.providers.ProviderDraft, List<Any?>> = Saver(
    save = { draft -> listOf(draft.id, draft.modelProfileId, draft.name, draft.baseUrl, draft.apiFormat, draft.modelId,
        draft.vision, draft.tools, draft.role, draft.parametersJson, draft.contextLimit, draft.outputLimit, draft.outputLimitMode, draft.contextLimitMode, draft.contextWindowValue) },
    restore = { value -> runtime.mobileagent.feature.providers.ProviderDraft(
        id = value[0] as String?, modelProfileId = value[1] as String?, name = value[2] as String,
        baseUrl = value[3] as String, apiFormat = value[4] as String, modelId = value[5] as String,
        vision = value[6] as Boolean, tools = value[7] as Boolean, role = value[8] as String,
        parametersJson = value[9] as String, contextLimit = value[10]?.toString() ?: "32768",
        outputLimit = value[11]?.toString() ?: "4096", outputLimitMode = value[12]?.toString() ?: "AUTO",
        contextLimitMode = value[13]?.toString() ?: "AUTO",
        contextWindowValue = value[14]?.toString() ?: "") },
)
