// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class SessionLabels(
    val unbound: String,
    val bound: String,
    val unavailable: String,
    val chinese: Boolean,
)

internal fun Context.sessionLabels() = with(hostChatResources()) {
    SessionLabels(getString(R.string.chat_workspace_unbound), getString(R.string.chat_workspace_bound),
        getString(R.string.chat_workspace_unavailable), configuration.locales[0].language == "zh")
}

private val drawerTime = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val drawerDate = DateTimeFormatter.ofPattern("MM-dd", Locale.ROOT)

internal fun sessionTimeLabel(
    timestamp: String,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
): String = runCatching {
    // Android 8 Instant.parse does not accept every valid numeric UTC offset.
    val instant = runCatching { Instant.parse(timestamp) }.getOrElse { OffsetDateTime.parse(timestamp).toInstant() }
    val time = instant.atZone(zone)
    when {
        time.toLocalDate() == today -> drawerTime.format(time)
        time.year == today.year -> drawerDate.format(time)
        else -> time.toLocalDate().toString()
    }
}.getOrElse { timestamp.take(16).replace('T', ' ') }

internal class PageWorkspaceLabels(val text: Map<String, String>, val unbound: Set<String>)

internal fun AppContainer.workspaceLabelsForPage(sessionIds: List<String>, labels: SessionLabels): PageWorkspaceLabels {
    val unbound = mutableSetOf<String>()
    val bindings = runCatching { threadWorkspacePort.workspaceIdsForDisplay(sessionIds) }.getOrNull()
    val text = chatSessionWorkspaceLabels(sessionIds,
        bindingWorkspaceId = { id ->
            val workspace = if (bindings != null) bindings[id] else threadWorkspacePort.conversationWorkspaceBinding(id)?.workspaceId
            if (workspace == null) unbound += id
            workspace
        },
        title = { workspacePresentationPort.workspaceUiPresentation(it, labels.chinese)?.title },
        labels = labels,
    )
    return PageWorkspaceLabels(text, unbound)
}

/**
 * Resolve a workspace's display title once per refresh. The cache never survives this call:
 * rename, deletion and connection changes remain visible on the next reload.
 * Execution still performs full validation independently of this presentation projection.
 */
internal fun chatSessionWorkspaceLabels(
    sessionIds: Collection<String>,
    bindingWorkspaceId: (String) -> String?,
    title: (String) -> String?,
    labels: SessionLabels = SessionLabels("无工作区", "已绑定工作区", "工作区状态不可用", true),
): Map<String, String> {
    val workspaceLabels = mutableMapOf<String, String>()
    return sessionIds.associateWith { sessionId ->
        runCatching {
            val workspaceId = bindingWorkspaceId(sessionId)
            if (workspaceId == null) labels.unbound
            else workspaceLabels.getOrPut(workspaceId) {
                runCatching { title(workspaceId) ?: labels.bound }
                    .getOrDefault(labels.unavailable)
            }
        }.getOrDefault(labels.unavailable)
    }
}
