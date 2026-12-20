// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.agents

/** Keep recent grants on the landing page, leaving room for folders while browsing inside it. */
internal fun WorkspacePickerUiState.browsingSubdirectory(): Boolean =
    mode == WorkspacePickerModeUi.PRIVILEGED && !rootDirectorySelectionAvailable && breadcrumbs.size > 1

/** A confirmed attach is still running. Don't replace its result with an unrelated browse. */
internal fun WorkspacePickerUiState.canNavigate(eligible: Boolean = true): Boolean =
    eligible && attachPhase != WorkspacePickerAttachPhaseUi.ATTACHING

internal fun WorkspacePickerUiState.enabledCrumbs(): List<WorkspacePickerBreadcrumbUi> =
    if (canNavigate()) breadcrumbs else breadcrumbs.map { it.copy(enabled = false) }
