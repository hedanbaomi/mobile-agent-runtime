// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent

import android.content.Context
import runtime.mobileagent.feature.providers.connectionErrorLabel
import runtime.mobileagent.provider.CapabilityProbeStatus
import runtime.mobileagent.provider.ProviderConnectionResult

internal fun Context.providerConnectionSummary(result: ProviderConnectionResult): String = when (result) {
    is ProviderConnectionResult.Success -> getString(R.string.provider_check_connected)
    is ProviderConnectionResult.Failure -> {
        val chinese = resources.configuration.locales[0].language == "zh"
        getString(R.string.provider_check_failed, connectionErrorLabel(result.code, chinese))
    }
}

internal fun Context.providerCapabilitySummary(result: CapabilityProbeStatus, charged: Boolean): String {
    val message = when (result) {
        CapabilityProbeStatus.SUCCEEDED -> R.string.provider_check_complete
        CapabilityProbeStatus.PARTIAL -> R.string.provider_check_partial
        CapabilityProbeStatus.FAILED -> R.string.provider_check_probe_failed
        CapabilityProbeStatus.PROFILE_ONLY -> R.string.provider_check_profile
    }
    val billing = if (charged) R.string.provider_check_billing else R.string.provider_check_free
    return getString(R.string.provider_check_result, getString(message), getString(billing))
}
