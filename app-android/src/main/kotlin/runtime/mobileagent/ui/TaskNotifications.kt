// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import runtime.mobileagent.R

/** The system dialog is only launched from an explicit request, never on startup or resume. */
@Composable
internal fun TaskNotifications() {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(NotificationManager::class.java) }
    val preferences = remember(context) { context.getSharedPreferences("notification-permission", Context.MODE_PRIVATE) }
    var enabled by remember { mutableStateOf(manager.areNotificationsEnabled()) }
    var unavailable by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        enabled = manager.areNotificationsEnabled()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { enabled = manager.areNotificationsEnabled() }
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.task_notifications), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(if (enabled) R.string.task_notifications_on else R.string.task_notifications_off),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(
            onClick = {
                unavailable = false
                if (Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                    !preferences.getBoolean("requested", false)
                ) {
                    preferences.edit().putBoolean("requested", true).apply()
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    try {
                        context.startActivity(intent)
                    } catch (_: android.content.ActivityNotFoundException) {
                        unavailable = true
                    } catch (_: SecurityException) {
                        unavailable = true
                    }
                }
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("settings.notifications"),
        ) {
            Text(stringResource(if (enabled) R.string.task_notifications_manage else R.string.task_notifications_enable))
        }
        if (unavailable) Text(stringResource(R.string.task_notifications_unavailable), color = MaterialTheme.colorScheme.error)
    }
}
