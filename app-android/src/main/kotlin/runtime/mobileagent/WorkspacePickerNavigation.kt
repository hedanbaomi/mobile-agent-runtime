// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import runtime.mobileagent.domain.Authority
import runtime.mobileagent.feature.agents.WorkspacePickerModeUi
import runtime.mobileagent.workspace.WorkspaceUiPresentation
import runtime.mobileagent.skills.tooling.ToolError
import runtime.mobileagent.skills.tooling.ToolErrorCode
import runtime.mobileagent.skills.tooling.WorkspaceBrowseRequest
import runtime.mobileagent.skills.tooling.WorkspaceDirectoryHandle
import runtime.mobileagent.skills.tooling.WorkspaceDirectoryPage
import runtime.mobileagent.skills.tooling.WorkspaceEntryType
import runtime.mobileagent.skills.tooling.WorkspaceResult

/** Keep the displayed trail and opaque handles in the same successful browse result. */
internal class PickerLevel(val label: String, val handle: WorkspaceDirectoryHandle)

internal class PickerDirectory(val page: WorkspaceDirectoryPage, val trail: List<PickerLevel>)

/**
 * Browse only. The picker still requires an explicit selection and the usual attach transaction.
 * A location may descend through the current Android user's storage using only handles returned
 * on this channel. A missing segment leaves the storage listing available for manual navigation.
 */
internal class WorkspacePickerNavigation(private val port: WorkspacePickerPort, private val androidUser: Int) {
    suspend fun root(authority: Authority): WorkspaceResult<PickerDirectory> =
        when (val result = onSelectedChannel(authority) {
            port.browsePrivilegedRoot(authority, WorkspacePickerPort.DEFAULT_PAGE_SIZE)
        }) {
            is WorkspaceResult.Failure -> result
            is WorkspaceResult.Success -> opened(result.value, emptyList(), "根目录")
        }

    suspend fun open(
        authority: Authority,
        parents: List<PickerLevel>,
        level: PickerLevel,
        storageShortcut: Boolean = false,
    ): WorkspaceResult<PickerDirectory> {
        val listing = when (val initial = browse(authority, level.handle)) {
            is WorkspaceResult.Failure -> return initial
            is WorkspaceResult.Success -> opened(initial.value, parents, level.label)
        }
        if (!storageShortcut || parents.size != 1 || level.label != "storage") return listing
        if (authority != Authority.SHIZUKU && authority != Authority.WIRED_ADB) return listing

        var current = listing.value
        for (segment in listOf("emulated", androidUser.toString())) {
            val child = current.page.entries.singleOrNull { it.name == segment } ?: return listing
            val handle = child.handle ?: return listing
            if (!child.readable || child.type != WorkspaceEntryType.DIRECTORY) return listing
            current = when (val next = browse(authority, handle)) {
                is WorkspaceResult.Failure -> return next
                is WorkspaceResult.Success -> opened(next.value, current.trail, child.name).value
            }
        }
        return WorkspaceResult.Success(current)
    }

    suspend fun browse(
        authority: Authority,
        handle: WorkspaceDirectoryHandle,
        continuation: String? = null,
    ) = onSelectedChannel(authority) {
        port.browsePrivileged(authority, WorkspaceBrowseRequest(handle, WorkspacePickerPort.DEFAULT_PAGE_SIZE, continuation))
    }

    private suspend fun onSelectedChannel(
        authority: Authority,
        read: suspend () -> WorkspaceResult<WorkspaceDirectoryPage>,
    ): WorkspaceResult<WorkspaceDirectoryPage> {
        fun selected() = port.authoritySnapshot().let { it.selectedAuthority == authority && it.ready }
        fun unavailable() = WorkspaceResult.Failure(ToolError(ToolErrorCode.AUTHORITY_TEMPORARILY_UNAVAILABLE))
        currentCoroutineContext().ensureActive()
        if (!selected()) return unavailable()
        val result = read()
        currentCoroutineContext().ensureActive()
        return if (result is WorkspaceResult.Success && !selected()) unavailable() else result
    }

    private fun opened(page: WorkspaceDirectoryPage, parents: List<PickerLevel>, label: String) =
        WorkspaceResult.Success(PickerDirectory(page, parents + PickerLevel(label, page.current)))
}

internal fun WorkspacePickerAuthoritySnapshot.pickerMode(): WorkspacePickerModeUi = when {
    selectedAuthority == Authority.NONE -> WorkspacePickerModeUi.SAF_FALLBACK
    ready -> WorkspacePickerModeUi.PRIVILEGED
    else -> WorkspacePickerModeUi.AUTHORITY_UNAVAILABLE
}

internal fun Authority.isPickerChannel(): Boolean =
    this == Authority.SHIZUKU || this == Authority.WIRED_ADB || this == Authority.ROOT_DIRECT || this == Authority.SHIZUKU_ROOT

/** The first level alone is synthetic. A user may really have a folder named "root". */
internal fun List<PickerLevel>.localTitle(): String {
    val path = drop(1).joinToString("/", prefix = "/") { it.label }
    if (path.length <= WorkspaceUiPresentation.MAX_TITLE) return path
    // The attach contract limits display hints to 256 UTF-16 units. Keep the leaf recognizable.
    // The selected handle, never this hint, identifies the directory to the provider.
    val abbreviated = "/…/" + last().label
    if (abbreviated.length <= WorkspaceUiPresentation.MAX_TITLE) return abbreviated
    val safe = abbreviated.take(WorkspaceUiPresentation.MAX_TITLE - 1).dropLastWhile(Char::isHighSurrogate)
    return safe + "…"
}
