// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only
package runtime.mobileagent.ui

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

// With a non-platform width, Compose measures against the display. Starting the
// dialog below the cutout offsets that entire surface, including the save button.
// Let safeDrawingPadding handle the bars, cutout and IME together, exactly once.
@Composable
private fun UseDialogContentInsets() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val view = LocalView.current
    val window = remember(view) {
        generateSequence(view.parent) { it.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window
    } ?: return
    SideEffect {
        val attrs = window.attributes
        val allowCutout = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        if (attrs.fitInsetsTypes != 0 || attrs.layoutInDisplayCutoutMode != allowCutout) {
            attrs.fitInsetsTypes = 0
            attrs.layoutInDisplayCutoutMode = allowCutout
            window.attributes = attrs
        }
    }
}

/** Use the available width in landscape before wrapping a sheet's title, tabs and controls. */
@Composable
internal fun TrpgRecordDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    title: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = Modifier.safeDrawingPadding().padding(horizontal = 16.dp).widthIn(max = 560.dp).fillMaxWidth().then(modifier),
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        title = title,
        text = {
            UseDialogContentInsets()
            text()
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}
