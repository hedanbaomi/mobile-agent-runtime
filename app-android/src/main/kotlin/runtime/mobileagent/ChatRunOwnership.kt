// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import runtime.mobileagent.agent.RuntimeEvent
import runtime.mobileagent.domain.EntityId
import runtime.mobileagent.skills.ToolCall
import runtime.mobileagent.skills.ToolExecutor

/** Execution ownership survives a timeout; permission to update a page does not. */
internal data class ChatRunOwner(val runId: String, val conversationId: String, val generation: Long)

internal class ChatRunOwnership {
    private var generation = 0L
    var active: ChatRunOwner? = null
        private set
    private var projection: ChatRunOwner? = null

    fun begin(conversationId: String): ChatRunOwner {
        check(active == null) { "Previous run is still finishing" }
        return ChatRunOwner(EntityId.random().value, conversationId, ++generation).also {
            active = it
            projection = it
        }
    }

    fun canProject(owner: ChatRunOwner, selectedConversationId: String?): Boolean =
        projection == owner && active == owner && selectedConversationId == owner.conversationId

    fun detach(owner: ChatRunOwner) {
        if (projection == owner) projection = null
    }

    fun finish(owner: ChatRunOwner): Boolean {
        if (active != owner) return false
        detach(owner)
        active = null
        return true
    }
}

/** Internal runtime seam for deterministic deadline/late-event integration tests. */
internal class ChatRunExecution(
    /** Deterministic seam for another page changing visibility during asynchronous preflight. */
    val beforeRunAdmission: suspend () -> Unit = {},
    /**
     * Returns once the run has made no observable progress for the idle limit.  A run that is
     * still receiving a long reply keeps postponing this; only a silent pipeline trips it.
     */
    val awaitWatchdog: suspend (idleLimitMs: Long, lastProgressAtMs: () -> Long) -> Unit = { idleLimitMs, lastProgressAtMs ->
        while (true) {
            val wait = idleLimitMs - (SystemClock.elapsedRealtime() - lastProgressAtMs())
            if (wait <= 0) break
            delay(wait)
        }
    },
    val approvalReady: (ToolExecutor, suspend (ToolCall) -> Boolean) -> Unit = { _, _ -> },
    val collectEvents: suspend (Flow<RuntimeEvent>, suspend (RuntimeEvent) -> Unit) -> Unit =
        { events, accept -> events.collect { accept(it) } },
)

internal enum class ChatForegroundStatus { IDLE, RUNNING, WAITING }

/** The notification carries only an aggregate state. No approval or chat data leaves the host. */
internal class ChatForegroundOwners {
    private val owners = mutableMapOf<String, Boolean>()
    private val mutableStatus = MutableStateFlow(ChatForegroundStatus.IDLE)
    val status = mutableStatus.asStateFlow()

    @Synchronized
    fun register(owner: String) {
        owners.putIfAbsent(owner, false)
        publish()
    }

    @Synchronized
    fun waiting(owner: String, pending: Boolean) {
        if (owner !in owners) return
        owners[owner] = pending
        publish()
    }

    @Synchronized
    fun release(owner: String): Boolean {
        if (owners.remove(owner) == null) return false
        publish()
        return owners.isEmpty()
    }

    private fun publish() {
        mutableStatus.value = when {
            owners.isEmpty() -> ChatForegroundStatus.IDLE
            owners.containsValue(true) -> ChatForegroundStatus.WAITING
            else -> ChatForegroundStatus.RUNNING
        }
    }
}

/**
 * The platform can take a short time to register a service notification. Recheck only while
 * this aggregate status is still current. An absent entry is never recreated by an update.
 */
internal suspend fun ChatForegroundOwners.refreshNotice(
    expected: ChatForegroundStatus,
    publish: () -> Boolean,
) {
    if (expected == ChatForegroundStatus.IDLE) return
    for (pause in longArrayOf(0, 100, 250, 500)) {
        if (pause > 0) delay(pause)
        if (status.value != expected || publish()) return
    }
}

/** Coordinates the single foreground status collector so timeout cancellation can restart cleanly. */
internal class ChatForegroundObserver(
    private val scope: CoroutineScope,
    private val owners: ChatForegroundOwners,
    private val waitDebounceMs: Long = 350L,
) {
    private var observing: Job? = null
    var showingWait: Boolean = false
        private set

    fun syncInitialWait(): Boolean {
        showingWait = showingWait && owners.status.value == ChatForegroundStatus.WAITING
        return showingWait
    }

    fun start(update: (Boolean) -> Boolean) {
        if (observing?.isActive == true) return
        observing = scope.launch {
            owners.status.collectLatest { status ->
                if (status == ChatForegroundStatus.IDLE) return@collectLatest
                val waiting = status == ChatForegroundStatus.WAITING
                if (waiting == showingWait) return@collectLatest
                // Do not flash or perform notification I/O for a prompt already answered in-app.
                if (waiting && waitDebounceMs > 0) delay(waitDebounceMs)
                owners.refreshNotice(status) {
                    update(waiting).also { published -> if (published) showingWait = waiting }
                }
            }
        }
    }

    fun stop() {
        observing?.cancel()
        observing = null
    }

    /** Stop observation only when the service's own stopSelfResult(startId) actually stops it. */
    fun onTimeout(serviceStopped: Boolean) {
        if (serviceStopped) stop()
    }
}
