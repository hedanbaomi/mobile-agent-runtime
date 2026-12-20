// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ChatRunOwnershipTest {
    @Test fun timeoutDetachesPageUntilExecutionFinishesEvenWhenReturningToSameConversation() {
        val ownership = ChatRunOwnership()
        val a = ownership.begin("A")
        assertTrue(ownership.canProject(a, "A"))
        ownership.detach(a)
        assertEquals(a, ownership.active)
        assertFalse(ownership.canProject(a, "B"))
        assertFalse(ownership.canProject(a, "A"))
        assertThrows(IllegalStateException::class.java) { ownership.begin("B") }
        assertTrue(ownership.finish(a))
        assertNull(ownership.active)
    }

    @Test fun staleCompletionCannotReleaseAnotherRunOrItsProjection() {
        val ownership = ChatRunOwnership()
        val a = ownership.begin("same-conversation")
        ownership.finish(a)
        val b = ownership.begin("same-conversation")
        assertNotEquals(a.runId, b.runId)
        assertTrue(b.generation > a.generation)
        ownership.detach(a)
        assertFalse(ownership.finish(a))
        assertEquals(b, ownership.active)
        assertFalse(ownership.canProject(a, "same-conversation"))
        assertTrue(ownership.canProject(b, "same-conversation"))
    }

    @Test fun aPendingPromptOnlyAffectsItsActiveOwnerAndLateCallbacksNeverReviveIt() {
        val owners = ChatForegroundOwners()
        owners.waiting("not-running", true)
        assertEquals(ChatForegroundStatus.IDLE, owners.status.value)
        owners.register("A")
        assertEquals(ChatForegroundStatus.RUNNING, owners.status.value)
        owners.waiting("A", true)
        owners.register("B")
        owners.register("A")
        assertEquals(ChatForegroundStatus.WAITING, owners.status.value)
        owners.waiting("B", true)
        owners.waiting("A", false)
        assertEquals(ChatForegroundStatus.WAITING, owners.status.value)
        assertFalse(owners.release("B"))
        owners.waiting("B", true)
        assertEquals(ChatForegroundStatus.RUNNING, owners.status.value)
        owners.waiting("A", true)
        assertTrue(owners.release("A"))
        owners.waiting("A", true)
        assertEquals(ChatForegroundStatus.IDLE, owners.status.value)
    }

    @Test fun notificationVisibilityRacesAreBoundedAndNeverSurviveTheLastOwner() = runBlocking {
        val owners = ChatForegroundOwners()
        owners.register("A")
        owners.waiting("A", true)
        var attempts = 0
        owners.refreshNotice(ChatForegroundStatus.WAITING) { ++attempts == 2 }
        assertEquals(2, attempts)
        owners.waiting("A", false)
        attempts = 0
        owners.refreshNotice(ChatForegroundStatus.RUNNING) {
            attempts++
            owners.release("A")
            false
        }
        assertEquals(1, attempts)
        owners.refreshNotice(ChatForegroundStatus.IDLE) { fail("Never post after stop") }
        owners.register("B")
        attempts = 0
        owners.refreshNotice(ChatForegroundStatus.RUNNING) { attempts++; false }
        assertEquals(4, attempts)
    }

    @Test fun oldForegroundOwnerCannotStopAnotherRun() {
        val owners = ChatForegroundOwners()
        owners.register("A")
        owners.register("B")
        assertFalse(owners.release("A"))
        assertFalse(owners.release("A"))
        assertTrue(owners.release("B"))
        assertFalse(owners.release("B"))
    }

    @Test fun foregroundObserverCanRestartAfterTimeoutStop() = runBlocking {
        val owners = ChatForegroundOwners()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val observer = ChatForegroundObserver(scope, owners, waitDebounceMs = 0L)
            val updates = mutableListOf<Boolean>()
            owners.register("run-1")
            assertFalse(observer.syncInitialWait())
            observer.start { waiting -> updates += waiting; true }
            owners.waiting("run-1", true)
            assertEquals(listOf(true), updates)
            assertTrue(observer.showingWait)

            // Simulate Service.onTimeout when a newer onStartCommand already kept the Service alive (stopSelfResult == false).
            observer.onTimeout(serviceStopped = false)
            owners.waiting("run-1", false)
            assertEquals(listOf(true, false), updates)
            assertFalse(observer.showingWait)

            // Simulate Service.onTimeout actually stopping the Service (stopSelfResult == true) before a later start reuses it.
            observer.onTimeout(serviceStopped = true)
            owners.register("run-2")
            assertFalse(observer.syncInitialWait())
            assertEquals(listOf(true, false), updates)

            // Subsequent onStartCommand must be able to restart the collector.
            observer.start { waiting -> updates += waiting; true }
            owners.waiting("run-2", true)
            owners.waiting("run-2", false)
            assertEquals(listOf(true, false, true, false), updates)
            assertFalse(observer.showingWait)
        } finally {
            scope.cancel()
        }
    }
}
