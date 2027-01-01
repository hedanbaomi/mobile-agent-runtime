// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.providers

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import runtime.mobileagent.provider.CapabilityCheck
import runtime.mobileagent.provider.CapabilityCheckStatus
import runtime.mobileagent.provider.ProviderConnectionErrorCode

/** A previous connection result can coexist with a capability check. Explain only the current operation. */
internal fun ProviderProbeUiState.nextStep(): Int? {
    if (phase != ProbePhase.FAILURE && phase != ProbePhase.PARTIAL) return null
    val reason = error ?: connection?.error?.takeIf { operation == ProbeOperation.CONNECTION }
    return when (reason) {
        ProviderConnectionErrorCode.AUTH_FAILED -> R.string.check_help_auth
        ProviderConnectionErrorCode.CREDENTIAL_UNAVAILABLE -> R.string.check_help_key
        ProviderConnectionErrorCode.MODEL_NOT_FOUND -> R.string.check_help_model
        ProviderConnectionErrorCode.ENDPOINT_UNSUPPORTED -> R.string.check_help_endpoint
        ProviderConnectionErrorCode.NETWORK_UNREACHABLE -> R.string.check_help_network
        ProviderConnectionErrorCode.TLS_FAILURE -> R.string.check_help_certificate
        ProviderConnectionErrorCode.TIMEOUT -> R.string.check_help_timeout
        ProviderConnectionErrorCode.RATE_LIMITED -> R.string.check_help_quota
        ProviderConnectionErrorCode.FEATURE_UNSUPPORTED -> R.string.check_help_features
        ProviderConnectionErrorCode.PROVIDER_REJECTED -> R.string.check_help_rejected
        ProviderConnectionErrorCode.CONFIG_INVALID -> null
        ProviderConnectionErrorCode.INVALID_RESPONSE -> R.string.check_help_format
        ProviderConnectionErrorCode.UNKNOWN, null -> when {
            operation == ProbeOperation.CAPABILITY && phase == ProbePhase.PARTIAL &&
                checks.any { it.capability == CapabilityCheck.METADATA && it.status == CapabilityCheckStatus.UNSUPPORTED } &&
                checks.all { it.capability == CapabilityCheck.METADATA || it.status in resolvedFeatures } ->
                R.string.check_help_catalog
            phase == ProbePhase.PARTIAL -> R.string.check_help_features
            else -> R.string.check_help_unknown
        }
    }
}

private val resolvedFeatures = setOf(
    CapabilityCheckStatus.VERIFIED, CapabilityCheckStatus.NOT_DECLARED,
)

@Composable
internal fun ProbeNextStep(state: ProvidersUiState, actions: ProvidersActions) {
    val probe = state.probe
    val step = probe.nextStep() ?: return
    Text(
        stringResource(step),
        modifier = Modifier.padding(top = 12.dp).testTag("provider.check.help"),
        style = MaterialTheme.typography.bodyMedium,
    )
    val id = probe.modelId ?: return
    if (probe.providerId == null || probe.providerId != state.selectedProviderId ||
        state.models.none { it.id == id } || step == R.string.check_help_catalog ||
        step == R.string.check_help_quota || state.loading
    ) return
    TextButton(
        modifier = Modifier.testTag("provider.check.edit"),
        onClick = {
            actions.onCloseProbe()
            actions.onEditModel(id)
        },
    ) { Text(stringResource(R.string.check_help_edit)) }
}
