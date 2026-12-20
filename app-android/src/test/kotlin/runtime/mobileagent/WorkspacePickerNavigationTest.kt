// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import runtime.mobileagent.domain.Authority
import runtime.mobileagent.skills.tooling.ToolError
import runtime.mobileagent.skills.tooling.ToolErrorCode
import runtime.mobileagent.skills.tooling.WorkspaceBrowseRequest
import runtime.mobileagent.skills.tooling.WorkspaceDirectoryEntry
import runtime.mobileagent.skills.tooling.WorkspaceDirectoryHandle
import runtime.mobileagent.skills.tooling.WorkspaceDirectoryPage
import runtime.mobileagent.skills.tooling.WorkspaceEntryType
import runtime.mobileagent.skills.tooling.WorkspaceResult

class WorkspacePickerNavigationTest {
    private class Handle : WorkspaceDirectoryHandle()

    private val root = PickerLevel("root", Handle())
    private val storage = PickerLevel("storage", Handle())
    private val emulated = Handle()
    private val owner = Handle()
    private val entry = WorkspaceDirectoryEntry("emulated", WorkspaceEntryType.DIRECTORY, handle = emulated)
    private val user = WorkspaceDirectoryEntry("12", WorkspaceEntryType.DIRECTORY, handle = owner)

    @Test fun followsOnlyHandlesOfTheCurrentAndroidUserOnBothChannels() = runBlocking {
        for (authority in listOf(Authority.SHIZUKU, Authority.WIRED_ADB)) {
            val port = Browser(authority)
            val found = checkNotNull((open(port) as? WorkspaceResult.Success)?.value)
            assertEquals(listOf("root", "storage", "emulated", "12"), found.trail.map { it.label })
            assertEquals(listOf(storage.handle, emulated, owner), port.requests)
            assertSame(port.pages.getValue(owner).current, found.trail.last().handle)
            assertSame(port.pages.getValue(emulated).current, found.trail[2].handle)
        }
    }

    @Test fun missingAmbiguousOrUnreadableSegmentStopsAtTheStorageListing() = runBlocking {
        for (children in listOf(emptyList(), listOf(entry.copy(readable = false)), listOf(entry, entry),
            listOf(entry.copy(name = "Emulated")), listOf(entry.copy(handle = null)))) {
            val port = Browser()
            port.pages[storage.handle] = port.pages.getValue(storage.handle).copy(entries = children)
            val found = (open(port) as WorkspaceResult.Success).value
            assertEquals(listOf(storage.handle), port.requests)
            assertEquals("storage", found.trail.last().label)
        }
    }

    @Test fun aDifferentUserIsNeverSubstituted() = runBlocking {
        val port = Browser()
        port.pages[emulated] = port.pages.getValue(emulated).copy(entries = listOf(user.copy(name = "0")))
        val found = (open(port) as WorkspaceResult.Success).value
        assertEquals(listOf(storage.handle, emulated), port.requests)
        assertSame(port.pages[storage.handle], found.page)
    }

    @Test fun changingAuthorityMidBrowseStopsBeforeTheNextRead() = runBlocking {
        val port = Browser()
        port.switchAfter = 1
        val result = open(port) as WorkspaceResult.Failure
        assertEquals(ToolErrorCode.AUTHORITY_TEMPORARILY_UNAVAILABLE, result.error.code)
        assertEquals(listOf(storage.handle), port.requests)
    }

    @Test fun aChangedChannelInvalidatesEvenTheFinalSuccessfulRead() = runBlocking {
        val port = Browser()
        port.switchAfter = 3
        val result = open(port) as WorkspaceResult.Failure
        assertEquals(ToolErrorCode.AUTHORITY_TEMPORARILY_UNAVAILABLE, result.error.code)
        assertEquals(listOf(storage.handle, emulated, owner), port.requests)
    }

    @Test fun onlyTheSyntheticRootIsOmittedFromTheLocalTitle() {
        val child = PickerLevel("root", Handle())
        val nested = PickerLevel("根目录", Handle())
        val leaf = PickerLevel("Project", Handle())
        assertEquals("/storage/root/根目录/Project", listOf(root, storage, child, nested, leaf).localTitle())
        val deep = List(40) { storage }
        assertEquals("/…/Project", (deep + leaf).localTitle())
        val veryLong = (deep + PickerLevel("🍎".repeat(150), Handle())).localTitle()
        assertTrue(veryLong.length <= 256 && veryLong.endsWith("…"))
        assertEquals(veryLong, String(veryLong.toByteArray()))
    }

    @Test fun aFailedReadCannotSilentlySelectAnAncestor() = runBlocking {
        val port = Browser()
        port.pages.remove(owner)
        val result = open(port) as WorkspaceResult.Failure
        assertEquals(ToolErrorCode.CAPABILITY_DENIED, result.error.code)
    }

    @Test fun ordinaryEntryAndRootChannelsNeverTriggerTheShortcut() = runBlocking {
        for (authority in listOf(Authority.SHIZUKU, Authority.ROOT_DIRECT, Authority.SHIZUKU_ROOT)) {
            val port = Browser(authority)
            val result = open(port, shortcut = authority != Authority.SHIZUKU)
            assertTrue(result is WorkspaceResult.Success)
            assertEquals(listOf(storage.handle), port.requests)
        }
    }

    private suspend fun open(port: Browser, shortcut: Boolean = true) =
        WorkspacePickerNavigation(port, androidUser = 12).open(port.authority, listOf(root), storage, shortcut)

    private inner class Browser(val authority: Authority = Authority.SHIZUKU) :
        WorkspacePickerPort by UnavailableWorkspacePickerPort {
        var switchAfter = Int.MAX_VALUE
        val requests = mutableListOf<WorkspaceDirectoryHandle>()
        val pages = mutableMapOf<WorkspaceDirectoryHandle, WorkspaceDirectoryPage>(
            storage.handle to WorkspaceDirectoryPage(Handle(), root.handle, listOf(entry)),
            emulated to WorkspaceDirectoryPage(Handle(), storage.handle, listOf(user.copy(name = "0", handle = Handle()), user)),
            owner to WorkspaceDirectoryPage(Handle(), emulated, emptyList()),
        )

        override fun authoritySnapshot() = WorkspacePickerAuthoritySnapshot(
            selectedAuthority = if (requests.size >= switchAfter) Authority.WIRED_ADB else authority,
            status = WorkspacePickerAuthorityStatus.READY,
            ready = true,
        )

        override suspend fun browsePrivileged(
            authority: Authority,
            request: WorkspaceBrowseRequest,
        ): WorkspaceResult<WorkspaceDirectoryPage> {
            assertEquals(this.authority, authority)
            requests += request.handle
            val page = pages[request.handle] ?: return WorkspaceResult.Failure(ToolError(ToolErrorCode.CAPABILITY_DENIED))
            return WorkspaceResult.Success(page)
        }
    }
}
