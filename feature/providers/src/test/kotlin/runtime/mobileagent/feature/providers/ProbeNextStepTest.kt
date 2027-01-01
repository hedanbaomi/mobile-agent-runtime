// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.providers

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import runtime.mobileagent.provider.CapabilityCheck
import runtime.mobileagent.provider.CapabilityCheckStatus
import runtime.mobileagent.provider.ProviderConnectionErrorCode

class ProbeNextStepTest {
    private val failed = ProviderProbeUiState(
        phase = ProbePhase.FAILURE, operation = ProbeOperation.CONNECTION,
        connection = ConnectionCheckUi(success = false, error = ProviderConnectionErrorCode.AUTH_FAILED),
    )

    @Test fun connectionGuidanceUsesTypedReasonsAndOnlyAppearsAfterFailure() {
        for (phase in listOf(ProbePhase.SUCCESS, ProbePhase.IDLE, ProbePhase.RUNNING)) {
            assertNull(failed.copy(phase = phase).nextStep())
        }
        assertEquals(R.string.check_help_auth, failed.nextStep())
        assertEquals(R.string.check_help_quota, failed.copy(error = ProviderConnectionErrorCode.RATE_LIMITED).nextStep())
        assertEquals(R.string.check_help_model, failed.copy(error = ProviderConnectionErrorCode.MODEL_NOT_FOUND).nextStep())
        assertEquals(R.string.check_help_endpoint, failed.copy(error = ProviderConnectionErrorCode.ENDPOINT_UNSUPPORTED).nextStep())
    }

    @Test fun initialGenerationFailureNeverImpliesAnUnavailableDirectory() {
        val generation = failed.copy(
            operation = ProbeOperation.CAPABILITY,
            checks = listOf(
                ProbeCheckUi(CapabilityCheck.METADATA, CapabilityCheckStatus.UNSUPPORTED, 404),
                ProbeCheckUi(CapabilityCheck.STREAM, CapabilityCheckStatus.NOT_RUN),
            ),
        )
        assertEquals(R.string.check_help_unknown, generation.nextStep())
        assertEquals(R.string.check_help_model, generation.copy(error = ProviderConnectionErrorCode.MODEL_NOT_FOUND).nextStep())
        assertEquals(R.string.check_help_endpoint, generation.copy(error = ProviderConnectionErrorCode.ENDPOINT_UNSUPPORTED).nextStep())
    }

    @Test fun capabilityAdviceDoesNotReplayAnOldAuthenticationError() {
        val partial = failed.copy(
            phase = ProbePhase.PARTIAL, operation = ProbeOperation.CAPABILITY,
            checks = listOf(ProbeCheckUi(CapabilityCheck.METADATA, CapabilityCheckStatus.UNSUPPORTED)),
        )
        assertEquals(R.string.check_help_catalog, partial.nextStep())
        val checks = partial.checks + ProbeCheckUi(CapabilityCheck.TOOLS, CapabilityCheckStatus.UNKNOWN)
        assertEquals(R.string.check_help_features, partial.copy(checks = checks).nextStep())
        assertEquals(R.string.check_help_timeout, partial.copy(error = ProviderConnectionErrorCode.TIMEOUT).nextStep())
    }
}
