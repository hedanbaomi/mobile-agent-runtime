// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.providers

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

import runtime.mobileagent.domain.BudgetValidationError
import runtime.mobileagent.domain.ContextLimitSource
import runtime.mobileagent.domain.ContextLimitMode
import runtime.mobileagent.domain.contextWindowTarget
import runtime.mobileagent.domain.contextWindowTargetMatches
import runtime.mobileagent.domain.validateBudgetSelection
import runtime.mobileagent.domain.OutputLimitMode
import runtime.mobileagent.domain.advancedOutputLimitOverride
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import runtime.mobileagent.domain.ApiFormat
import runtime.mobileagent.domain.ModelEndpoint
import runtime.mobileagent.domain.ModelRole
import runtime.mobileagent.domain.isGoogleNative
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import runtime.mobileagent.provider.CapabilityCheck
import runtime.mobileagent.provider.CapabilityCheckStatus
import runtime.mobileagent.provider.ProviderConnectionErrorCode

data class ProviderCardUi(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiFormat: String,
    val status: String = "",
    val modelCount: Int = 0,
    val secretConfigured: Boolean = false,
    val revision: Int = 0,
)

data class ProviderModelUi(
    val id: String,
    val modelId: String,
    val role: String = "CHAT",
    val capabilities: Set<String> = emptySet(),
    val contextLimit: Int? = null,
    val outputLimit: Int? = null,
    /** AUTO means the app sends no output cap of its own. */
    val outputLimitMode: String = OutputLimitMode.MANUAL.name,
    /** AUTO means use the upstream window when known; unknown stays unknown. */
    val contextLimitMode: String = ContextLimitMode.AUTO.name,
    /** Optional externally known window (provider documentation) for AUTO. */
    val contextWindowValue: String = "",
    /**
     * The target the recorded window was declared for, and whether a window was
     * recorded at all.  The row re-validates against the live target, so a window
     * recorded for another endpoint or model is shown as stale, never as if it
     * were in force.
     */
    val contextWindowTarget: String = "",
    val contextWindowRecorded: Boolean = false,
    val contextWindowSource: ContextLimitSource = ContextLimitSource.USER_DECLARED,
    val revision: Int = 0,
    val endpoint: ModelEndpoint? = null,
)

/** What the context window column says: no fabricated, no silently stale number. */
enum class ContextWindowDisplayState { MANUAL, EFFECTIVE, STALE, UNKNOWN }

/**
 * The row label.  It reuses `contextWindowTargetMatches`, the same decision the
 * runtime budget applies, so the UI can never advertise a window the next
 * request would refuse to rely on.
 */
fun contextWindowLabel(model: ProviderModelUi, currentTarget: String, zh: Boolean): String = when {
    parseContextLimitMode(model.contextLimitMode) == ContextLimitMode.MANUAL -> {
        val value = model.contextLimit
        if (zh) "上下文 手动 $value" else "context manual $value"
    }
    !model.contextWindowRecorded ->
        if (zh) "上下文 未知（未识别到可信窗口）" else "context unknown (no trusted window)"
    !contextWindowTargetMatches(model.contextWindowTarget, currentTarget) -> {
        if (zh) "上下文 失效（目标已变，当前未知）"
        else "context stale (target changed; current unknown)"
    }
    parsePositiveProviderBudget(model.contextWindowValue) == null ->
        if (zh) "上下文 未知（已记录窗口无效）" else "context unknown (recorded window is not a valid number)"
    else -> {
        val value = model.contextWindowValue
        val source = if (model.contextWindowSource == ContextLimitSource.PROVIDER_METADATA) {
            if (zh) "服务商目录" else "provider catalog"
        } else {
            if (zh) "用户声明" else "user declared"
        }
        if (zh) "上下文 有效 $value（$source）" else "context effective $value ($source)"
    }
}

fun outputLimitLabel(model: ProviderModelUi, zh: Boolean): String {
    if (parseOutputLimitMode(model.outputLimitMode) == OutputLimitMode.AUTO) {
        return if (zh) "输出 跟随服务商" else "output follow provider"
    }
    return if (zh) "输出 手动 ${model.outputLimit}" else "output manual ${model.outputLimit}"
}

data class ProviderDraft(
    val id: String? = null,
    val modelProfileId: String? = null,
    val name: String = "",
    val baseUrl: String = "",
    val apiFormat: String = "OPENAI_COMPATIBLE",
    val modelId: String = "",
    val apiKey: String = "",
    val vision: Boolean = false,
    val tools: Boolean = false,
    val role: String = "CHAT",
    val parametersJson: String = "{}",
    // Keep budgets as text while editing so clearing a field does not
    // immediately restore the previous value.  Persistence validation
    // happens when the draft is submitted.
    val contextLimit: String = "32768",
    // Only used when [outputLimitMode] is MANUAL.  It is a suggested value for
    // the manual path, never a hidden default: an AUTO profile sends no cap.
    val outputLimit: String = "4096",
    val outputLimitMode: String = OutputLimitMode.AUTO.name,
    /** New configurations try the upstream capability first. */
    val contextLimitMode: String = ContextLimitMode.AUTO.name,
    /** Optional window value taken from provider documentation (USER_DECLARED). */
    val contextWindowValue: String = "",
    val mcpConfigured: Boolean = false,
)

/**
 * Parses the exact positive-integer form accepted by the Provider editor.
 * The persisted ModelProfile remains Int-typed; this helper is only for the
 * transient editor draft and its validation UI.
 */
fun parsePositiveProviderBudget(raw: String): Int? {
    val normalized = raw.trim()
    if (normalized.isEmpty() || normalized.any { it !in '0'..'9' }) return null
    return normalized.toLongOrNull()
        ?.takeIf { it in 1..Int.MAX_VALUE }
        ?.toInt()
}

fun providerBudgetError(contextLimit: String, outputLimit: String, zh: Boolean): String? =
    providerBudgetError(contextLimit, outputLimit, OutputLimitMode.MANUAL.name, zh)

/**
 * AUTO validates only the context budget: following the provider means the app
 * has no output number to validate and will not send one.  MANUAL keeps the
 * exact positive-integer and `output <= context` contract.
 */
fun providerBudgetError(
    contextLimit: String,
    outputLimit: String,
    outputLimitMode: String,
    zh: Boolean,
): String? {
    val context = parsePositiveProviderBudget(contextLimit)
        ?: return if (zh) "上下文预算必须是正整数。" else "Context budget must be a positive integer."
    if (parseOutputLimitMode(outputLimitMode) == OutputLimitMode.AUTO) return null
    val output = parsePositiveProviderBudget(outputLimit)
        ?: return if (zh) "手动输出预算必须是正整数。" else "A manual output budget must be a positive integer."
    return if (output > context) {
        if (zh) "输出预算不能超过上下文预算。" else "Output budget cannot exceed the context budget."
    } else {
        null
    }
}

/**
 * Mode-aware budget validation.  Only the *effective* sources decide:
 * - a MANUAL context window must be a positive number;
 * - an AUTO window may be absent (unknown) and never borrows the hidden legacy
 *   number the editor does not show;
 * - a manual output cap is compared against the effective window only when one
 *   is actually known.
 */
fun providerBudgetError(
    contextLimit: String,
    outputLimit: String,
    outputLimitMode: String,
    contextLimitMode: String,
    contextWindowValue: String,
    zh: Boolean,
): String? {
    // Shared semantics with ProvidersViewModel: the same domain decision decides
    // whether the editor may save.
    val error = budgetIssue(contextLimit, outputLimit, outputLimitMode, contextLimitMode, contextWindowValue)
    return when (error) {
        null -> null
        BudgetValidationError.MANUAL_CONTEXT_REQUIRED ->
            if (zh) "手动上下文窗口必须是正整数。" else "A manual context window must be a positive integer."
        BudgetValidationError.DECLARED_WINDOW_INVALID ->
            if (zh) "已知上下文窗口必须是正整数。" else "The known context window must be a positive integer."
        BudgetValidationError.MANUAL_OUTPUT_REQUIRED ->
            if (zh) "手动输出预算必须是正整数。" else "A manual output budget must be a positive integer."
        BudgetValidationError.OUTPUT_EXCEEDS_WINDOW ->
            if (zh) "输出预算不能超过已知的上下文窗口。" else "Output budget cannot exceed the known context window."
    }
}

private fun budgetIssue(
    contextLimit: String,
    outputLimit: String,
    outputLimitMode: String,
    contextLimitMode: String,
    contextWindowValue: String,
): BudgetValidationError? = validateBudgetSelection(
    manualContext = parsePositiveProviderBudget(contextLimit),
    manualOutput = parsePositiveProviderBudget(outputLimit),
    contextMode = parseContextLimitMode(contextLimitMode),
    outputMode = parseOutputLimitMode(outputLimitMode),
    declaredWindow = parsePositiveProviderBudget(contextWindowValue),
    declaredWindowRawFilled = contextWindowValue.isNotBlank(),
)

fun parseContextLimitMode(raw: String): ContextLimitMode =
    runCatching { ContextLimitMode.valueOf(raw.trim().uppercase()) }.getOrDefault(ContextLimitMode.MANUAL)

/**
 * What the next request will actually rely on for the context window.  A user
 * must never see "automatic" while a fabricated number is in force: unknown is
 * shown as unknown, and the local protection ceiling is described as local.
 */
fun effectiveContextWindowSource(draft: ProviderDraft, zh: Boolean, recordedModel: ProviderModelUi? = null): String {
    if (parseContextLimitMode(draft.contextLimitMode) == ContextLimitMode.MANUAL) {
        val value = parsePositiveProviderBudget(draft.contextLimit)
        return if (value == null) {
            if (zh) "实际来源：手动窗口（尚未填写有效数字，无法保存）" else "Effective source: manual window (no valid number yet; cannot save)"
        } else {
            if (zh) "实际来源：手动窗口 $value（用户覆盖）" else "Effective source: manual window $value (user override)"
        }
    }
    val declared = parsePositiveProviderBudget(draft.contextWindowValue)
    if (draft.contextWindowValue.isBlank() && recordedModel != null &&
        recordedModel.id == draft.modelProfileId &&
        parseContextLimitMode(recordedModel.contextLimitMode) == ContextLimitMode.AUTO &&
        recordedModel.contextWindowSource == ContextLimitSource.PROVIDER_METADATA &&
        recordedModel.contextWindowRecorded
    ) {
        val target = contextWindowTarget(
            draft.id.orEmpty(), draft.baseUrl.trim(),
            draft.modelId.trim().ifBlank { recordedModel.modelId },
        )
        val catalogWindow = parsePositiveProviderBudget(recordedModel.contextWindowValue)
        if (catalogWindow != null && contextWindowTargetMatches(recordedModel.contextWindowTarget, target)) {
            return if (zh) "窗口：$catalogWindow（服务商目录）" else "Window: $catalogWindow (provider catalog)"
        }
    }
    return if (declared == null) {
        if (zh) "窗口未知；本地保护上限仍生效。" else "Window unknown; local protection still applies."
    } else {
        if (zh) "窗口：$declared（用户声明，仅对当前目标）" else "Window: $declared (user declared, current target)"
    }
}
fun parseOutputLimitMode(raw: String): OutputLimitMode =
    runCatching { OutputLimitMode.valueOf(raw.trim().uppercase()) }.getOrDefault(OutputLimitMode.MANUAL)



/**
 * What the next request will actually use.  A user must never see "follow the
 * provider" while an advanced-parameter cap is silently sent.
 */
fun effectiveOutputLimitSource(draft: ProviderDraft, zh: Boolean): String {
    advancedOutputLimitOverride(draft.parametersJson)?.let { (key, value) ->
        return if (zh) "实际来源：高级参数 $key=$value（覆盖模式设置）" else "Effective source: advanced parameter $key=$value (overrides the mode)"
    }
    return when (parseOutputLimitMode(draft.outputLimitMode)) {
        OutputLimitMode.MANUAL -> {
            val value = parsePositiveProviderBudget(draft.outputLimit)
            if (value == null) {
                if (zh) "实际来源：手动限制（尚未填写有效数字，无法保存）" else "Effective source: manual (no valid number yet; cannot save)"
            } else {
                if (zh) "实际来源：手动限制 $value" else "Effective source: manual limit $value"
            }
        }
        OutputLimitMode.AUTO ->
            if (zh) "实际来源：跟随服务商（应用不发送输出上限）" else "Effective source: follow the provider (no output cap is sent)"
    }
}

enum class ProbePhase { IDLE, RUNNING, SUCCESS, PARTIAL, FAILURE }

enum class ProbeOperation { NONE, CONNECTION, CAPABILITY }

data class ConnectionCheckUi(
    val success: Boolean,
    val latencyMs: Long? = null,
    val error: ProviderConnectionErrorCode? = null,
    val httpStatus: Int? = null,
    val retryable: Boolean = false,
    val charged: Boolean = false,
)

data class ProbeCheckUi(
    val capability: CapabilityCheck,
    val status: CapabilityCheckStatus,
    val httpStatus: Int? = null,
)

/**
 * Typed, render-ready state for both independent provider operations.  The
 * legacy [ProbeUiState] name remains a type alias so callers can migrate
 * without reintroducing string phases or free-form result text.
 */
data class ProviderProbeUiState(
    val phase: ProbePhase = ProbePhase.IDLE,
    val operation: ProbeOperation = ProbeOperation.NONE,
    /** Stable local targets prevent a late result from being shown for another model. */
    val providerId: String? = null,
    val modelId: String? = null,
    val connection: ConnectionCheckUi? = null,
    val checks: List<ProbeCheckUi> = emptyList(),
    val error: ProviderConnectionErrorCode? = null,
    val charged: Boolean = false,
    val latencyMs: Long? = null,
    val lastChecked: String? = null,
)

typealias ProbeUiState = ProviderProbeUiState

data class ProvidersUiState(
    val providers: List<ProviderCardUi> = emptyList(),
    val selectedProviderId: String? = null,
    val models: List<ProviderModelUi> = emptyList(),
    val draft: ProviderDraft = ProviderDraft(),
    val probe: ProbeUiState = ProbeUiState(),
    val editorOpen: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val status: String = "",
    val language: String = "zh-CN",
    val mcpReason: String = "MCP 适配器报告已配置端点后，MCP 设置才可用。",
    /** The configuration entry is available even when no MCP endpoint is configured. */
    val mcpEntryEnabled: Boolean = false,
    /** Model IDs are for display only. The currently selected provider still owns [models]. */
    val modelIdsByProvider: Map<String, List<String>> = emptyMap(),
    val editorError: String? = null,
    val deleteModelCount: Int = 0,
    val deleteSnapshotCount: Int = 0,
    val deletePreviewReady: Boolean = false,
    val deleting: Boolean = false,
)

data class ProvidersActions(
    val onSelectProvider: (String) -> Unit = {},
    val onDraftChange: (ProviderDraft) -> Unit = {},
    val onOpenEditor: (String?) -> Unit = {},
    val onCloseEditor: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onDelete: (String) -> Unit = {},
    val onRefreshDeletePreview: () -> Unit = {},
    val onEditModel: (String?) -> Unit = {},
    val onDeleteModel: (String) -> Unit = {},
    val onProbe: (String) -> Unit = {},
    val onCloseProbe: () -> Unit = {},
    val onOpenMcpSettings: () -> Unit = {},
    val onTestConnection: (String) -> Unit = {},
)

@Composable
fun ProvidersScreen(
    state: ProvidersUiState,
    actions: ProvidersActions = ProvidersActions(),
    modifier: Modifier = Modifier,
    showPageTitle: Boolean = true,
    renderEditorAsPage: Boolean = false,
) {
    val zh = state.language.equals("zh-CN", true)
    if (state.deleting) {
        ProviderRemovalProgress(modifier)
        return
    }
    if (state.editorOpen && renderEditorAsPage) {
        ProviderEditorPage(state, actions, zh, modifier)
        return
    }
    var deleteProviderId by remember { mutableStateOf<String?>(null) }
    var deleteModelId by remember { mutableStateOf<String?>(null) }
    val destination = state.providers.singleOrNull { it.id == state.selectedProviderId }
    var requested by remember(destination?.id, destination?.baseUrl, destination?.apiFormat) {
        mutableStateOf<ProbeOperation?>(null)
    }
    val connectionRequested = requested == ProbeOperation.CONNECTION
    BoxWithConstraints(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        val wide = maxWidth >= 720.dp
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ProviderListPane(state, actions, zh, showPageTitle, Modifier.weight(0.42f).fillMaxSize())
                Column(Modifier.weight(0.58f).fillMaxSize().verticalScroll(rememberScrollState())) {
                    ProviderDetail(
                        state,
                        actions,
                        onRequestDeleteProvider = { actions.onRefreshDeletePreview(); deleteProviderId = it },
                        onRequestDeleteModel = { deleteModelId = it },
                        onRequestConnection = { requested = ProbeOperation.CONNECTION },
                        onRequestProbe = { requested = ProbeOperation.CAPABILITY },
                        zh = zh,
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ProviderListPane(state, actions, zh, showPageTitle, Modifier.fillMaxWidth())
                ProviderDetail(
                    state,
                    actions,
                    onRequestDeleteProvider = { actions.onRefreshDeletePreview(); deleteProviderId = it },
                    onRequestDeleteModel = { deleteModelId = it },
                    onRequestConnection = { requested = ProbeOperation.CONNECTION },
                    onRequestProbe = { requested = ProbeOperation.CAPABILITY },
                    zh = zh,
                )
            }
        }
    }
    if (state.editorOpen) ProviderEditorDialog(state, actions, zh)
    if (state.probe.phase != ProbePhase.IDLE) ProbeDialog(state, actions, zh)
    if (connectionRequested) {
        ProviderCheckDialog(ProbeOperation.CONNECTION, state, actions) { requested = null }
    } else if (requested == ProbeOperation.CAPABILITY) {
        ProviderCheckDialog(ProbeOperation.CAPABILITY, state, actions) { requested = null }
    }
    deleteProviderId?.let { id ->
        ProviderRemovalDialog(state, actions, id, modelId = null) { deleteProviderId = null }
    }
    deleteModelId?.let { id ->
        ProviderRemovalDialog(state, actions, state.selectedProviderId, modelId = id) { deleteModelId = null }
    }
}

@Composable
private fun ProviderListPane(
    state: ProvidersUiState,
    actions: ProvidersActions,
    zh: Boolean,
    showPageTitle: Boolean,
    modifier: Modifier,
) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (showPageTitle) {
                Text(stringResource(R.string.ui_providers_e98de897), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            Button(onClick = { actions.onOpenEditor(null) }) { Text(stringResource(R.string.ui_add_provider_bf4c9732)) }
        }
        if (state.status.isNotBlank()) ProviderStatus(state.status, Modifier.padding(vertical = 8.dp))
        if (state.loading) {
            CircularProgressIndicator(Modifier.padding(top = 16.dp).size(24.dp))
        } else if (state.error != null) {
            ProviderStatus(state.error, Modifier.padding(top = 16.dp), error = true)
        } else if (state.providers.isEmpty()) {
            EmptyProviderState(zh)
        } else {
            val list = rememberProviderList(state.providers, state.selectedProviderId)
            // Keep small setups compact. Four cards no longer fit in the 340 dp pane.
            if (state.providers.size >= 4) {
                ProviderFinder(state.providers, state.modelIdsByProvider, state.selectedProviderId,
                    formatLabel = { providerApiFormatLabel(it, zh) },
                ) { providerId ->
                    val index = state.providers.indexOfFirst { it.id == providerId }
                    if (index >= 0) {
                        list.requestScrollToItem(index)
                        if (providerId != state.selectedProviderId) actions.onSelectProvider(providerId)
                    }
                }
            }
            LazyColumn(state = list, modifier = Modifier.heightIn(max = 340.dp).padding(top = 12.dp)) {
                itemsIndexed(state.providers, key = { _, provider -> provider.id }) { index, provider ->
                    ProviderCard(provider, provider.id == state.selectedProviderId, zh,
                        ordinal = (index + 1).takeIf { state.providers.size >= 4 },
                    ) { actions.onSelectProvider(provider.id) }
                }
            }
        }
    }
}

@Composable
private fun EmptyProviderState(zh: Boolean) {
    Card(Modifier.fillMaxWidth().padding(top = 16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.ui_no_providers_configured_d8e9b861), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.ui_add_a_provider_to_select_a_ffa7447f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderCard(provider: ProviderCardUi, selected: Boolean, zh: Boolean, ordinal: Int?, onClick: () -> Unit) {
    val statusColor = when {
        provider.status.equals("ready", true) || provider.status.equals("connected", true) -> MaterialTheme.colorScheme.tertiary
        provider.status.contains("error", true) || provider.status.contains("fail", true) -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 96.dp)
                .selectable(selected, role = Role.RadioButton, onClick = onClick)
                .testTag("providers.row.${provider.id}")
                .padding(horizontal = 4.dp, vertical = 14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (ordinal != null) Text(
                    stringResource(R.string.provider_find_number, ordinal), modifier = Modifier.padding(end = 6.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(provider.name, style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (selected && ordinal != null) {
                    Icon(
                        Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 4.dp).size(20.dp),
                    )
                }
                if (provider.status.isNotBlank()) {
                    Text(provider.status, style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold, color = statusColor)
                }
            }
            Text("${protocolLabel(provider.apiFormat)} · ${provider.baseUrl}", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp))
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val unit = pluralStringResource(R.plurals.provider_model_unit, provider.modelCount).trim()
                Text(
                    stringResource(R.string.provider_model_total, provider.modelCount, unit),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Text(if (provider.secretConfigured) { if (zh) "密钥已配置" else "Key configured" }
                    else { if (zh) "未配置密钥" else "No key" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun ProviderStatus(message: String, modifier: Modifier = Modifier, error: Boolean = false) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        ),
    ) {
        Text(
            message,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 5,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderDetail(
    state: ProvidersUiState,
    actions: ProvidersActions,
    onRequestDeleteProvider: (String) -> Unit,
    onRequestDeleteModel: (String) -> Unit,
    onRequestConnection: () -> Unit,
    onRequestProbe: () -> Unit,
    zh: Boolean,
) {
    val provider = state.providers.firstOrNull { it.id == state.selectedProviderId }
    if (state.providers.isEmpty()) return
    if (provider == null) {
        Text(stringResource(R.string.ui_select_a_provider_to_inspect_models_7a56067a), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(24.dp))
        return
    }
    // The window state is judged against the live target of this provider, exactly
    // as the runtime budget does; a recorded window for another endpoint is stale.

    Text(provider.name, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(
        provider.baseUrl,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 4.dp),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    var providerMenuOpen by remember(provider) { mutableStateOf(false) }
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
            .testTag("provider.actions"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.models.isEmpty()) {
            Button(
                onClick = { actions.onOpenEditor(provider.id) },
                modifier = Modifier.testTag("provider.addModel"),
            ) { Text(stringResource(R.string.provider_add_model)) }
        }
        Button(
            onClick = onRequestConnection,
            enabled = state.models.isNotEmpty(),
            modifier = Modifier.testTag("provider.testConnection"),
        ) { Text(stringResource(R.string.ui_test_connection_00a680a7)) }
        OutlinedButton(
            onClick = onRequestProbe,
            enabled = state.models.isNotEmpty(),
            modifier = Modifier.testTag("provider.capabilityProbe"),
        ) { Text(stringResource(R.string.ui_capability_probe_cd9280e9)) }
        Box {
            IconButton(
                onClick = { providerMenuOpen = true },
                modifier = Modifier
                    .size(48.dp)
                    .testTag("provider.overflow"),
            ) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = if (zh) "服务商更多操作" else "Provider more actions",
                )
            }
            DropdownMenu(
                expanded = providerMenuOpen,
                onDismissRequest = { providerMenuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_edit_e9740dbb)) },
                    onClick = { providerMenuOpen = false; actions.onOpenEditor(provider.id) },
                    modifier = Modifier.testTag("provider.overflow.edit"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_delete_5b875326)) },
                    onClick = { providerMenuOpen = false; onRequestDeleteProvider(provider.id) },
                    modifier = Modifier.testTag("provider.overflow.delete"),
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.ui_models_and_capabilities_1b9330b3),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        if (state.models.isNotEmpty()) {
            TextButton(
                onClick = { actions.onOpenEditor(provider.id) },
                enabled = !state.loading,
                modifier = Modifier.testTag("provider.addModel"),
            ) { Text(stringResource(R.string.provider_add_model)) }
        }
    }
    if (state.models.isEmpty()) Text(stringResource(R.string.ui_no_model_metadata_is_available_62aa07af), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
    val numbers = rememberConfigurationNumbers(state.models)
    state.models.forEach { model ->
        var modelMenuOpen by remember(provider, model) { mutableStateOf(false) }
        Card(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("provider.model.${model.id}")) {
            Column(Modifier.padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            model.modelId,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        numbers[model.id]?.let { number ->
                            Text(
                                stringResource(R.string.provider_configuration, number),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.testTag("provider.model.${model.id}.configuration"),
                            )
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { modelMenuOpen = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("provider.model.overflow.${model.id}"),
                        ) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = if (zh) "模型更多操作" else "Model more actions",
                            )
                        }
                        DropdownMenu(
                            expanded = modelMenuOpen,
                            onDismissRequest = { modelMenuOpen = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.ui_edit_e9740dbb)) },
                                onClick = { modelMenuOpen = false; actions.onEditModel(model.id) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.ui_delete_5b875326)) },
                                onClick = { modelMenuOpen = false; onRequestDeleteModel(model.id) },
                                modifier = Modifier.testTag("provider.model.delete.${model.id}"),
                            )
                        }
                    }
                }
                ModelDescription(model, zh)
                // The effective/unknown/stale state comes from the same target match the
                // runtime applies; the raw legacy number is never shown as if it were in force.
                Text(
                    listOf(
                        contextWindowLabel(model, contextWindowTarget(provider.id, provider.baseUrl, model.modelId), zh),
                        outputLimitLabel(model, zh),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.testTag("provider.model.${model.id}.limits"),
                )
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    Text(stringResource(R.string.ui_mcp_tools_1e943d14), style = MaterialTheme.typography.titleMedium)
    Text(state.mcpReason, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
    OutlinedButton(onClick = actions.onOpenMcpSettings, enabled = state.mcpEntryEnabled, modifier = Modifier.padding(top = 8.dp)) {
        Text(stringResource(R.string.ui_open_mcp_settings_4c0d5a3a))
    }
}

@Composable
private fun ProviderEditorDialog(state: ProvidersUiState, actions: ProvidersActions, zh: Boolean) {
    val draft = state.draft
    val validation = state.editorValidation(zh)
    ProviderAlertDialog(
        onDismissRequest = actions.onCloseEditor,
        title = { Text(providerEditorTitle(draft, zh)) },
        text = {
            ProviderEditorFields(
                state = state,
                actions = actions,
                zh = zh,
                validation = validation,
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { Button(onClick = actions.onSave, enabled = validation.canSave, modifier = Modifier.testTag("provider.save")) { Text(stringResource(R.string.ui_save_ec8e6d58)) } },
        dismissButton = { TextButton(onClick = actions.onCloseEditor) { Text(stringResource(R.string.ui_cancel_998b9c48)) } },
    )
}

@Composable
private fun ProviderEditorPage(
    state: ProvidersUiState,
    actions: ProvidersActions,
    zh: Boolean,
    modifier: Modifier,
) {
    val validation = state.editorValidation(zh)
    Surface(modifier.fillMaxSize().testTag("provider.editor.page")) {
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            ProviderEditorFields(
                state = state,
                actions = actions,
                zh = zh,
                validation = validation,
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = actions.onCloseEditor) { Text(stringResource(R.string.ui_cancel_998b9c48)) }
                Button(onClick = actions.onSave, enabled = validation.canSave, modifier = Modifier.testTag("provider.save")) { Text(stringResource(R.string.ui_save_ec8e6d58)) }
            }
        }
    }
}

private fun providerEditorTitle(draft: ProviderDraft, zh: Boolean): String = when {
    draft.modelProfileId != null -> if (zh) "编辑模型" else "Edit model"
    draft.id == null -> if (zh) "添加服务商" else "Add provider"
    else -> if (zh) "编辑服务商" else "Edit provider"
}

@Composable
private fun ProviderEditorFields(
    state: ProvidersUiState,
    actions: ProvidersActions,
    zh: Boolean,
    validation: ProviderEditorValidation,
    modifier: Modifier = Modifier,
) {
    val draft = state.draft
    val budgetError = validation.budgetError
    val noCorrectionText = KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Text,
    )
    val noCorrectionAscii = KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Ascii,
    )
    val uriOptions = KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Uri,
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.editorError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        budgetError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        OutlinedTextField(draft.name, { actions.onDraftChange(draft.copy(name = it)) }, label = { Text(stringResource(R.string.ui_name_dd4dc4c5)) }, keyboardOptions = noCorrectionText, modifier = Modifier.fillMaxWidth().testTag("provider.name"))
        var apiFormatMenuOpen by remember(draft.id) { mutableStateOf(false) }
        Box {
            OutlinedButton(
                onClick = { apiFormatMenuOpen = true },
                modifier = Modifier.fillMaxWidth().testTag("provider.apiFormat"),
            ) {
                Text(
                    stringResource(R.string.ui_api_format_s_b2e6629e, (providerApiFormatLabel(draft.apiFormat, zh))),
                )
            }
            DropdownMenu(
                expanded = apiFormatMenuOpen,
                onDismissRequest = { apiFormatMenuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text(providerApiFormatLabel("OPENAI_COMPATIBLE", zh)) },
                    onClick = {
                        apiFormatMenuOpen = false
                        actions.onDraftChange(providerDraftForFormat(draft, "OPENAI_COMPATIBLE"))
                    },
                    modifier = Modifier.testTag("provider.apiFormat.compatible"),
                )
                DropdownMenuItem(
                    text = { Text(providerApiFormatLabel("OPENAI_RESPONSES", zh)) },
                    onClick = {
                        apiFormatMenuOpen = false
                        actions.onDraftChange(providerDraftForFormat(draft, "OPENAI_RESPONSES"))
                    },
                    modifier = Modifier.testTag("provider.apiFormat.responses"),
                )
                listOf("GOOGLE_AI_STUDIO", "GOOGLE_VERTEX_EXPRESS").forEach { format ->
                    DropdownMenuItem(
                        text = { Text(providerApiFormatLabel(format, zh)) },
                        onClick = {
                            apiFormatMenuOpen = false
                            actions.onDraftChange(providerDraftForFormat(draft, format))
                        },
                        modifier = Modifier.testTag("provider.apiFormat.$format"),
                    )
                }
            }
        }
        Text(
            providerApiFormatExplanation(draft.apiFormat, zh),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("provider.apiFormat.explanation"),
        )
        val endpointError = validation.endpointError?.takeIf { draft.baseUrl.isNotBlank() }
        var clearedForTarget by remember(draft.id, draft.apiFormat) { mutableStateOf(false) }
        OutlinedTextField(draft.baseUrl, {
            val updated = draft.withBaseUrl(it)
            if (draft.apiKey.isNotEmpty() && updated.apiKey.isEmpty()) clearedForTarget = true
            actions.onDraftChange(updated)
        },
            label = { Text(stringResource(R.string.ui_base_url_434ba70e)) },
            isError = endpointError != null,
            supportingText = {
                Text(stringResource(endpointError ?: if (draft.baseUrl.trim().startsWith("http:", ignoreCase = true))
                    R.string.ui_provider_http_warning else R.string.ui_provider_endpoint_help))
            },
            keyboardOptions = uriOptions, modifier = Modifier.fillMaxWidth().testTag("provider.baseUrl"))
        OutlinedTextField(
            value = draft.apiKey,
            onValueChange = { clearedForTarget = false; actions.onDraftChange(draft.copy(apiKey = it)) },
            label = {
                Text(stringResource(if (validation.keyOptional) R.string.provider_key_optional else R.string.provider_key_required))
            },
            isError = validation.keyError != null,
            supportingText = {
                Text(stringResource(validation.keyError ?: when {
                    clearedForTarget && !validation.keyOptional -> R.string.provider_key_cleared
                    draft.id == null -> R.string.provider_key_new
                    validation.keyOptional -> R.string.provider_key_keep
                    else -> R.string.provider_key_enter
                }))
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = noCorrectionAscii.copy(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().testTag("provider.credential"),
        )
        Text(stringResource(R.string.ui_verify_capabilities_after_confirmation_provid_f616849a), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = draft.modelId,
            onValueChange = { actions.onDraftChange(draft.copy(modelId = it)) },
            label = { Text(stringResource(R.string.ui_model_id_263d1656)) },
            singleLine = true,
            keyboardOptions = noCorrectionAscii.copy(imeAction = ImeAction.Done),
            keyboardActions = finishProviderEntry(),
            modifier = Modifier.fillMaxWidth().testTag("provider.modelId"),
        )
        validation.modelError?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        if (draft.modelProfileId == null && draft.modelId.isBlank()) {
            Text(stringResource(R.string.provider_model_hint), style = MaterialTheme.typography.bodySmall)
        }
        if (validation.showModelFields) {
            ProviderRolePicker(draft, actions)
            CheckRow(if (zh) "输入包含图片" else "Input includes images", draft.vision) { actions.onDraftChange(draft.copy(vision = it)) }
            CheckRow(if (zh) "可调用工具" else "Can call tools", draft.tools) { actions.onDraftChange(draft.copy(tools = it)) }
            var expanded by rememberSaveable(draft.id, draft.modelProfileId) {
                mutableStateOf(draft.modelProfileId != null || draft.parametersJson != "{}" ||
                    draft.contextWindowValue.isNotBlank() || draft.contextLimitMode != ContextLimitMode.AUTO.name ||
                    draft.outputLimitMode != OutputLimitMode.AUTO.name)
            }
            val showAdvanced = expanded || budgetError != null
            TextButton(
                onClick = { expanded = !expanded },
                enabled = budgetError == null,
                modifier = Modifier.fillMaxWidth().testTag("provider.advanced"),
            ) {
                Text(stringResource(if (showAdvanced) R.string.provider_hide_advanced else R.string.provider_show_advanced))
            }
            if (showAdvanced) {
                ProviderModelLimits(state, actions, zh, budgetError, noCorrectionText)
            }
        }
    }
}

@Composable
private fun ProviderRolePicker(draft: ProviderDraft, actions: ProvidersActions) {
    var open by remember { mutableStateOf(false) }
    val google = ApiFormat.entries.firstOrNull { it.name == draft.apiFormat }?.isGoogleNative() == true
    val roles = if (google) listOf(ModelRole.CHAT, ModelRole.VISION) else ModelRole.entries
    val selected = roles.firstOrNull { it.name.equals(draft.role.trim(), ignoreCase = true) }
    Box {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth().testTag("provider.role"),
        ) {
            Text(stringResource(R.string.ui_role_s_4222ab95, selected?.let { roleLabel(it) } ?: draft.role))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            roles.forEach { role ->
                DropdownMenuItem(
                    text = { Text(roleLabel(role)) },
                    onClick = {
                        open = false
                        actions.onDraftChange(draft.copy(role = role.name))
                    },
                    modifier = Modifier.testTag("provider.role.${role.name}"),
                )
            }
        }
    }
    if (selected == null) Text(stringResource(R.string.provider_choose_role), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun roleLabel(role: ModelRole) = stringResource(
    when (role) {
        ModelRole.CHAT -> R.string.provider_role_chat
        ModelRole.VISION -> R.string.provider_role_vision
        ModelRole.EMBEDDING -> R.string.provider_role_embedding
        ModelRole.RERANKER -> R.string.provider_role_reranker
    },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderModelLimits(
    state: ProvidersUiState,
    actions: ProvidersActions,
    zh: Boolean,
    budgetError: String?,
    noCorrectionText: KeyboardOptions,
) {
    val draft = state.draft
    val problem = if (budgetError == null) null else budgetIssue(
        draft.contextLimit, draft.outputLimit, draft.outputLimitMode, draft.contextLimitMode, draft.contextWindowValue,
    )
    OutlinedTextField(draft.parametersJson, { actions.onDraftChange(draft.copy(parametersJson = it)) }, label = { Text(stringResource(R.string.ui_parameters_json_055688f2)) }, keyboardOptions = noCorrectionText, minLines = 2, modifier = Modifier.fillMaxWidth())
    Text(stringResource(R.string.ui_context_window_4753e4c3), style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("provider.contextLimit.title"))
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = parseContextLimitMode(draft.contextLimitMode) == ContextLimitMode.AUTO,
            onClick = { actions.onDraftChange(draft.copy(contextLimitMode = ContextLimitMode.AUTO.name)) },
            label = { Text(stringResource(R.string.ui_automatic_70aefbbf)) },
            modifier = Modifier.testTag("provider.contextLimitMode.auto"),
        )
        FilterChip(
            selected = parseContextLimitMode(draft.contextLimitMode) == ContextLimitMode.MANUAL,
            onClick = { actions.onDraftChange(draft.copy(contextLimitMode = ContextLimitMode.MANUAL.name)) },
            label = { Text(stringResource(R.string.ui_manual_override_ba44e3e9)) },
            modifier = Modifier.testTag("provider.contextLimitMode.manual"),
        )
    }
    Text(effectiveContextWindowSource(draft, zh, state.models.firstOrNull { it.id == draft.modelProfileId }), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("provider.contextLimit.effectiveSource"))
    if (parseContextLimitMode(draft.contextLimitMode) == ContextLimitMode.AUTO) {
        ProviderBudgetField(
            value = draft.contextWindowValue,
            label = R.string.ui_declared_window_optional_overrides_catalog_3d6373f6,
            tag = "provider.contextWindowValue",
            error = budgetError.takeIf { problem == BudgetValidationError.DECLARED_WINDOW_INVALID },
        ) { actions.onDraftChange(draft.copy(contextWindowValue = it)) }
    } else {
        ProviderBudgetField(
            value = draft.contextLimit,
            label = R.string.ui_context_window_manual_02e8213a,
            tag = "provider.contextLimit",
            error = budgetError.takeIf { problem == BudgetValidationError.MANUAL_CONTEXT_REQUIRED },
        ) { actions.onDraftChange(draft.copy(contextLimit = it)) }
    }
    Text(stringResource(R.string.ui_maximum_output_388d082c), style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("provider.outputLimit.title"))
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = parseOutputLimitMode(draft.outputLimitMode) == OutputLimitMode.AUTO,
            onClick = { actions.onDraftChange(draft.copy(outputLimitMode = OutputLimitMode.AUTO.name)) },
            label = { Text(stringResource(R.string.ui_follow_provider_3a7dba1c)) },
            modifier = Modifier.testTag("provider.outputLimitMode.auto"),
        )
        FilterChip(
            selected = parseOutputLimitMode(draft.outputLimitMode) == OutputLimitMode.MANUAL,
            onClick = { actions.onDraftChange(draft.copy(outputLimitMode = OutputLimitMode.MANUAL.name)) },
            label = { Text(stringResource(R.string.ui_manual_c4e00403)) },
            modifier = Modifier.testTag("provider.outputLimitMode.manual"),
        )
    }
    Text(
        effectiveOutputLimitSource(draft, zh),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("provider.outputLimit.effectiveSource"),
    )
    if (parseOutputLimitMode(draft.outputLimitMode) == OutputLimitMode.MANUAL) {
        ProviderBudgetField(
            value = draft.outputLimit,
            label = R.string.ui_output_budget_963a4487,
            tag = "provider.outputLimit",
            error = budgetError.takeIf {
                problem == BudgetValidationError.MANUAL_OUTPUT_REQUIRED || problem == BudgetValidationError.OUTPUT_EXCEEDS_WINDOW
            },
        ) { actions.onDraftChange(draft.copy(outputLimit = it)) }
    }
    Text(stringResource(R.string.ui_follow_the_provider_limit_local_run_2aa62ff2), style = MaterialTheme.typography.labelSmall)
}

/** Finishing one entry never submits the form, tests a model or starts a paid request. */
@Composable
private fun finishProviderEntry(): KeyboardActions {
    val focus = LocalFocusManager.current
    return KeyboardActions(onDone = { focus.clearFocus() })
}

@Composable
private fun ProviderBudgetField(
    value: String,
    label: Int,
    tag: String,
    error: String?,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { message -> { Text(message) } },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = finishProviderEntry(),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChecked),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun ProbeDialog(state: ProvidersUiState, actions: ProvidersActions, zh: Boolean) {
    val probe = state.probe
    val onClose = actions.onCloseProbe
    ProviderAlertDialog(
        onDismissRequest = onClose,
        title = {
            Text(
                when (probe.operation) {
                    ProbeOperation.CONNECTION -> if (zh) "测试连接" else "Test connection"
                    ProbeOperation.CAPABILITY -> if (zh) "能力探测" else "Capability probe"
                    ProbeOperation.NONE -> if (zh) "服务商检查" else "Provider check"
                },
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (probe.phase == ProbePhase.RUNNING) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text(stringResource(R.string.ui_checking_042eed1e), modifier = Modifier.padding(top = 8.dp))
                    Text(stringResource(R.string.provider_probe_cancel_warning), style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(probePhaseLabel(probe.phase, zh), modifier = Modifier.padding(top = 8.dp))
                    probe.error?.takeIf { probe.operation == ProbeOperation.CAPABILITY }?.let {
                        Text(connectionErrorLabel(it, zh), color = MaterialTheme.colorScheme.error)
                    }
                }
                probe.connection?.let { connection ->
                    if (connection.success) {
                        Text(stringResource(R.string.ui_connection_succeeded_0d500b13), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                        connection.latencyMs?.let { latency ->
                            Text(
                                stringResource(R.string.ui_model_response_normal_s_ms_9996fbc3, (latency)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    } else {
                        Text(
                            stringResource(R.string.ui_connection_failed_s_0bb2bcac, (connectionErrorLabel(connection.error, zh))),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        connection.httpStatus?.let { status ->
                            Text(
                                if (zh) "HTTP ${status / 100}xx" else "HTTP ${status / 100}xx",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                probe.checks.forEach { check ->
                    Text(
                        "${capabilityLabel(check.capability, zh)}：${capabilityStatusLabel(check.status, zh)}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (probe.error == ProviderConnectionErrorCode.CONFIG_INVALID) {
                    Text(stringResource(R.string.provider_confirm_again), modifier = Modifier.padding(top = 8.dp))
                }
                if (probe.charged && probe.phase != ProbePhase.RUNNING) {
                    Text(
                        stringResource(R.string.ui_this_check_may_have_incurred_provider_f64a9cb5),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                ProbeNextStep(state, actions)
                probe.lastChecked?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            Button(onClick = onClose, modifier = Modifier.testTag("provider.probe.dismiss")) {
                val label = if (probe.phase == ProbePhase.RUNNING) R.string.ui_cancel_998b9c48 else R.string.ui_close_6cf4a777
                Text(stringResource(label))
            }
        },
    )
}

private fun probePhaseLabel(phase: ProbePhase, zh: Boolean): String = when (phase) {
    ProbePhase.IDLE -> if (zh) "尚未检查" else "Not checked"
    ProbePhase.RUNNING -> if (zh) "正在检查…" else "Checking…"
    ProbePhase.SUCCESS -> if (zh) "检查成功" else "Check succeeded"
    ProbePhase.PARTIAL -> if (zh) "部分能力已确认" else "Partially verified"
    ProbePhase.FAILURE -> if (zh) "检查失败" else "Check failed"
}

internal fun capabilityLabel(capability: CapabilityCheck, zh: Boolean): String = when (capability) {
    CapabilityCheck.METADATA -> if (zh) "模型信息" else "Metadata"
    CapabilityCheck.STREAM -> if (zh) "流式输出" else "Streaming"
    CapabilityCheck.TOOLS -> if (zh) "工具调用" else "Tools"
    CapabilityCheck.IMAGE -> if (zh) "图片输入" else "Images"
}

private fun capabilityStatusLabel(status: CapabilityCheckStatus, zh: Boolean): String = when (status) {
    CapabilityCheckStatus.VERIFIED -> if (zh) "支持" else "Supported"
    CapabilityCheckStatus.UNSUPPORTED -> if (zh) "不支持" else "Unsupported"
    CapabilityCheckStatus.NOT_DECLARED -> if (zh) "未声明" else "Not declared"
    CapabilityCheckStatus.NOT_RUN -> if (zh) "未测试" else "Not tested"
    CapabilityCheckStatus.FAILED -> if (zh) "检查失败" else "Check failed"
    CapabilityCheckStatus.UNKNOWN -> if (zh) "未确认" else "Inconclusive"
}

fun connectionErrorLabel(error: ProviderConnectionErrorCode?, zh: Boolean): String = when (error) {
    ProviderConnectionErrorCode.NETWORK_UNREACHABLE -> if (zh) "网络不可达" else "Network unreachable"
    ProviderConnectionErrorCode.TLS_FAILURE -> if (zh) "TLS 安全连接失败" else "TLS failure"
    ProviderConnectionErrorCode.TIMEOUT -> if (zh) "请求超时" else "Timeout"
    ProviderConnectionErrorCode.AUTH_FAILED -> if (zh) "认证失败" else "Authentication failed"
    ProviderConnectionErrorCode.ENDPOINT_UNSUPPORTED -> if (zh) "端点不支持" else "Endpoint unsupported"
    ProviderConnectionErrorCode.MODEL_NOT_FOUND -> if (zh) "模型不存在" else "Model not found"
    ProviderConnectionErrorCode.RATE_LIMITED -> if (zh) "请求受限" else "Rate limited"
    ProviderConnectionErrorCode.FEATURE_UNSUPPORTED -> if (zh) "请求能力不支持" else "Requested feature unsupported"
    ProviderConnectionErrorCode.PROVIDER_REJECTED -> if (zh) "服务商拒绝请求" else "Provider rejected request"
    ProviderConnectionErrorCode.INVALID_RESPONSE -> if (zh) "响应无效" else "Invalid response"
    ProviderConnectionErrorCode.CONFIG_INVALID -> if (zh) "配置无效" else "Invalid configuration"
    ProviderConnectionErrorCode.CREDENTIAL_UNAVAILABLE -> if (zh) "凭据不可用" else "Credential unavailable"
    ProviderConnectionErrorCode.UNKNOWN, null -> if (zh) "未知错误" else "Unknown error"
}

private fun protocolLabel(format: String): String = when (format.uppercase()) {
    "OPENAI_COMPATIBLE" -> "Chat Completions"
    "OPENAI_RESPONSES" -> "Responses"
    "GOOGLE_AI_STUDIO" -> "Google AI Studio"
    "GOOGLE_VERTEX_EXPRESS" -> "Vertex AI Express"
    else -> format
}

@Composable
private fun ModelDescription(model: ProviderModelUi, zh: Boolean) {
    val role = ModelRole.entries.firstOrNull { it.name == model.role }
    Text(
        stringResource(R.string.ui_role_s_4222ab95, role?.let { roleLabel(it) } ?: model.role),
        style = MaterialTheme.typography.bodySmall,
    )
    val features = model.capabilities.sorted().joinToString(if (zh) "、" else ", ") { name ->
        when (name) {
            "image" -> capabilityLabel(CapabilityCheck.IMAGE, zh)
            "stream" -> capabilityLabel(CapabilityCheck.STREAM, zh)
            "tools" -> capabilityLabel(CapabilityCheck.TOOLS, zh)
            else -> name
        }
    }
    if (features.isNotEmpty()) {
        Text(stringResource(R.string.provider_selected_features, features), style = MaterialTheme.typography.bodySmall)
    } else {
        Text(stringResource(R.string.provider_no_features), style = MaterialTheme.typography.bodySmall)
    }
}

private fun providerApiFormatLabel(format: String, zh: Boolean): String = when (format.uppercase()) {
    "GOOGLE_AI_STUDIO" -> "Google AI Studio (Gemini API)"
    "GOOGLE_VERTEX_EXPRESS" -> "Google Vertex AI Express (API key)"
    "OPENAI_RESPONSES" -> if (zh) "OpenAI Responses（/responses）" else "OpenAI Responses (/responses)"
    else -> if (zh) "OpenAI Compatible（/chat/completions）" else "OpenAI Compatible (/chat/completions)"
}

@Composable
private fun providerApiFormatExplanation(format: String, zh: Boolean): String = when (format.uppercase()) {
    "GOOGLE_AI_STUDIO" -> stringResource(R.string.ui_google_ai_studio_help)
    "GOOGLE_VERTEX_EXPRESS" -> stringResource(R.string.ui_google_vertex_express_help)
    "OPENAI_RESPONSES" -> if (zh) {
        "Responses 使用 input、function_call_output 和独立 SSE 事件；仅适用于支持 POST /responses 的服务。"
    } else {
        "Responses uses input, function_call_output, and its own SSE events; choose it only for providers supporting POST /responses."
    }
    else -> if (zh) {
        "Compatible 使用传统 messages 与 /chat/completions；保留用于兼容 OpenAI 风格旧端点。"
    } else {
        "Compatible uses traditional messages and /chat/completions for legacy OpenAI-style endpoints."
    }
}

private fun providerSuggestedBaseUrl(format: String): String = when (format) {
    "GOOGLE_AI_STUDIO" -> "https://generativelanguage.googleapis.com/v1beta"
    "GOOGLE_VERTEX_EXPRESS" -> "https://aiplatform.googleapis.com/v1/publishers/google"
    else -> ""
}

private fun providerDraftForFormat(draft: ProviderDraft, format: String): ProviderDraft = draft.copy(
    apiFormat = format,
    apiKey = if (draft.apiFormat == format) draft.apiKey else "",
    baseUrl = if (draft.baseUrl.isBlank() || draft.baseUrl == providerSuggestedBaseUrl(draft.apiFormat)) {
        providerSuggestedBaseUrl(format)
    } else draft.baseUrl,
)
