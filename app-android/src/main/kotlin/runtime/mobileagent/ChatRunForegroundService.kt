// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.*

/** Keeps a user-started model/tool run eligible to execute while the Activity is backgrounded. */
class ChatRunForegroundService : Service() {
    private val serviceScope = MainScope()
    private val observer = ChatForegroundObserver(serviceScope, owners)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, hostChatText(R.string.task_notifications), NotificationManager.IMPORTANCE_LOW))
        }
        // The first notice always starts as running. Even when a prompt arrives before
        // onStartCommand, the same debounce and lifecycle checks apply to its update.
        val notification = buildNotification(observer.syncInitialWait())
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        observer.start { waiting -> updateExisting(manager, waiting) }
        return START_NOT_STICKY
    }

    /** False means the platform may still be publishing the entry, so a bounded recheck is useful. */
    private fun updateExisting(manager: NotificationManager, waiting: Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return true
        // Updating a dismissed notification would silently create a new one. Respect dismissal,
        // notification preferences and service shutdown even when the system UI is unavailable.
        return try {
            if (!manager.areNotificationsEnabled()) return true
            if (manager.activeNotifications.none { it.id == NOTIFICATION_ID && it.notification.channelId == CHANNEL }) return false
            manager.notify(NOTIFICATION_ID, buildNotification(waiting))
            true
        } catch (_: RuntimeException) {
            // A notification failure must never approve, reject, fail or replay a tool call.
            false
        }
    }

    private fun buildNotification(waiting: Boolean): Notification {
        val builder = Notification.Builder(this, CHANNEL)
        // A deferred service notice can still be absent when the first tool needs attention.
        // Publish the existing low-importance entry promptly, then update it only while posted.
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return builder.setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Agent Runtime")
            .setContentText(hostChatText(if (waiting) R.string.task_notifications_waiting else R.string.task_notifications_running))
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(PendingIntent.getActivity(
                this, NOTIFICATION_ID,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        observer.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 limits dataSync foreground time. Never leave a timed-out
        // service running until the platform raises a RemoteServiceException.
        observer.onTimeout(stopSelfResult(startId))
    }

    companion object {
        private const val CHANNEL = "chat-run"
        private const val NOTIFICATION_ID = 2481
        private val owners = ChatForegroundOwners()

        @Synchronized
        fun start(context: Context, owner: String) {
            require(owner.isNotBlank())
            val intent = Intent(context, ChatRunForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            owners.register(owner)
        }

        internal fun waiting(owner: String, pending: Boolean) { owners.waiting(owner, pending) }

        @Synchronized
        fun stop(context: Context, owner: String) {
            if (owners.release(owner)) {
                context.stopService(Intent(context, ChatRunForegroundService::class.java))
            }
        }
    }
}
