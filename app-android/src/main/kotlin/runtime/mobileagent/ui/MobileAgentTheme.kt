// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/** User-selectable theme modes. The 66ccff value is intentionally literal. */
enum class AppThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
    CC66FF,
}

/** Keeps the optional 66ccff header treatment tied to the selected palette. */
val LocalAppThemeMode = staticCompositionLocalOf { AppThemeMode.LIGHT }

@Immutable
data class AppNavigationDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val contentDescription: String = label,
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1A56DB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE1EFFE),
    onPrimaryContainer = Color(0xFF1E429F),
    secondary = Color(0xFF4B5563),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF3F4F6),
    onSecondaryContainer = Color(0xFF1F2A37),
    tertiary = Color(0xFF0E9F6E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDEF7EC),
    onTertiaryContainer = Color(0xFF03543F),
    error = Color(0xFFE02424),
    onError = Color.White,
    errorContainer = Color(0xFFFDE8E8),
    onErrorContainer = Color(0xFF9B1C1C),
    background = Color.White,
    onBackground = Color(0xFF191919),
    surface = Color.White,
    onSurface = Color(0xFF191919),
    surfaceVariant = Color(0xFFF2F2F2),
    onSurfaceVariant = Color(0xFF606060),
    outline = Color(0xFFD1D5DB),
    outlineVariant = Color(0xFFE5E7EB),
    // Calm cards use the same white surface across feature modules.
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE5E7EB),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF3F4F6),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFFFFFFF),
    inverseSurface = Color(0xFF1F2937),
    inverseOnSurface = Color(0xFFF9FAFB),
    inversePrimary = Color(0xFF90CDF4),
    surfaceTint = Color(0xFF1A56DB),
    scrim = Color(0xFF000000),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF76A9FA),
    onPrimary = Color(0xFF171717),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFE1EFFE),
    secondary = Color(0xFFB0B0B0),
    onSecondary = Color(0xFF1F2A37),
    secondaryContainer = Color(0xFF303030),
    onSecondaryContainer = Color(0xFFF3F4F6),
    tertiary = Color(0xFF31C48D),
    onTertiary = Color(0xFF03543F),
    tertiaryContainer = Color(0xFF046C4E),
    onTertiaryContainer = Color(0xFFDEF7EC),
    error = Color(0xFFF98080),
    onError = Color(0xFF9B1C1C),
    errorContainer = Color(0xFF771D1D),
    onErrorContainer = Color(0xFFFDE8E8),
    background = Color(0xFF171717),
    onBackground = Color(0xFFF6F6F6),
    surface = Color(0xFF222222),
    onSurface = Color(0xFFF6F6F6),
    surfaceVariant = Color(0xFF262626),
    onSurfaceVariant = Color(0xFFB0B0B0),
    outline = Color(0xFF4B5563),
    outlineVariant = Color(0xFF303030),
    // Dark Calm cards share the dark surface instead of a lighter elevation fill.
    surfaceBright = Color(0xFF303030),
    surfaceDim = Color(0xFF171717),
    surfaceContainerLowest = Color(0xFF0F172A),
    surfaceContainerLow = Color(0xFF222222),
    surfaceContainer = Color(0xFF222222),
    surfaceContainerHigh = Color(0xFF222222),
    surfaceContainerHighest = Color(0xFF222222),
    inverseSurface = Color(0xFFF6F6F6),
    inverseOnSurface = Color(0xFF171717),
    inversePrimary = Color(0xFF1A56DB),
    surfaceTint = Color(0xFF76A9FA),
    scrim = Color(0xFF000000),
)

/** The 66ccff theme remains a light surface system, with the accent as its focus color. */
private val Cc66ffColors = lightColorScheme(
    // Interactive text and outlined controls need a readable ink on white.
    // The 66ccff fill is applied explicitly to the shell, bubbles and send action.
    primary = Color(0xFF0369A1),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F4FF),
    onPrimaryContainer = Color(0xFF004863),
    secondary = Color(0xFF4A6069),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E9F0),
    onSecondaryContainer = Color(0xFF142930),
    tertiary = Color(0xFF0E9F6E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDEF7EC),
    onTertiaryContainer = Color(0xFF03543F),
    error = Color(0xFFE02424),
    onError = Color.White,
    errorContainer = Color(0xFFFDE8E8),
    onErrorContainer = Color(0xFF9B1C1C),
    background = Color(0xFFF2F9FD),
    onBackground = Color(0xFF0E1E24),
    surface = Color.White,
    onSurface = Color(0xFF0E1E24),
    surfaceVariant = Color(0xFFE3EFF5),
    onSurfaceVariant = Color(0xFF3D545E),
    outline = Color(0xFFB8D3E0),
    outlineVariant = Color(0xFFD3E5EE),
    // The 66ccff option keeps white cards on its cool background.
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFD4E9F3),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFE8F4FA),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFFFFFFF),
    inverseSurface = Color(0xFF1E2B30),
    inverseOnSurface = Color(0xFFF0F7FA),
    inversePrimary = Color(0xFF66CCFF),
    surfaceTint = Color(0xFF66CCFF),
    scrim = Color(0xFF000000),
)

@Composable
fun MobileAgentTheme(
    mode: AppThemeMode = AppThemeMode.LIGHT,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT, AppThemeMode.CC66FF -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colors = when {
        mode == AppThemeMode.CC66FF -> Cc66ffColors
        dark -> DarkColors
        else -> LightColors
    }
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
        }
    }
    val designTokens = AgentDesignDefaults.tokens
    CompositionLocalProvider(
        LocalAgentDesignTokens provides designTokens,
        LocalAppThemeMode provides mode,
    ) {
        MaterialTheme(
            colorScheme = colors,
            shapes = MaterialTheme.shapes.copy(
                small = RoundedCornerShape(designTokens.shapes.control),
                medium = RoundedCornerShape(designTokens.shapes.card),
                large = RoundedCornerShape(designTokens.shapes.sheet),
            ),
            typography = MaterialTheme.typography.copy(
                displaySmall = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp, lineHeight = 44.sp),
                headlineSmall = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp, lineHeight = 32.sp),
                titleMedium = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 24.sp),
                bodyLarge = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
                bodyMedium = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                labelMedium = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
            ),
            content = content,
        )
    }
}

/**
 * Responsive application shell.  The global drawer is the only navigation
 * surface on compact windows; wide windows render it as a permanent sidebar.
 * Content owns its own state and can provide richer Agent/session/workspace
 * drawer content without duplicating navigation mechanics.
 */
@Composable
fun appShellWindowInsets(consumeBottomSystemInsets: Boolean): WindowInsets {
    val systemInsets = WindowInsets.safeDrawing.union(WindowInsets.displayCutout).exclude(WindowInsets.ime)
    return if (consumeBottomSystemInsets) {
        systemInsets
    } else {
        systemInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
    }
}

@Composable
fun AppNavigationScaffold(
    destinations: List<AppNavigationDestination>,
    selectedRoute: String,
    onRouteSelected: (String) -> Unit,
    title: String = "",
    headerSubtitle: String = "",
    navigationAffordance: ShellNavigationAffordance = ShellNavigationAffordance.NONE,
    onBack: () -> Unit = {},
    navigationBackLabel: String = "返回",
    modifier: Modifier = Modifier,
    drawerOpen: Boolean = false,
    modalDrawerEnabled: Boolean = true,
    onDrawerOpenChange: (Boolean) -> Unit = {},
    showCompactMenuButton: Boolean = false,
    compactMenuButtonLabel: String = "打开菜单",
    consumeBottomSystemInsets: Boolean = true,
    drawerContent: (@Composable (onClose: () -> Unit) -> Unit)? = null,
    headerContent: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    if (drawerContent == null) {
        GlobalDrawerShell(
            selectedRoute = selectedRoute,
            destinations = destinations,
            onRouteSelected = onRouteSelected,
            drawerOpen = drawerOpen,
            modalDrawerEnabled = modalDrawerEnabled,
            onDrawerOpenChange = onDrawerOpenChange,
            showCompactOpenButton = showCompactMenuButton,
            compactOpenButtonLabel = compactMenuButtonLabel,
            title = title,
            headerSubtitle = headerSubtitle,
            headerContent = headerContent,
            navigationAffordance = navigationAffordance,
            onBack = onBack,
            navigationBackLabel = navigationBackLabel,
            consumeBottomSystemInsets = consumeBottomSystemInsets,
            modifier = modifier,
            content = content,
        )
    } else {
        GlobalDrawerShell(
            selectedRoute = selectedRoute,
            destinations = destinations,
            onRouteSelected = onRouteSelected,
            drawerOpen = drawerOpen,
            modalDrawerEnabled = modalDrawerEnabled,
            onDrawerOpenChange = onDrawerOpenChange,
            showCompactOpenButton = showCompactMenuButton,
            compactOpenButtonLabel = compactMenuButtonLabel,
            title = title,
            headerSubtitle = headerSubtitle,
            headerContent = headerContent,
            navigationAffordance = navigationAffordance,
            onBack = onBack,
            navigationBackLabel = navigationBackLabel,
            consumeBottomSystemInsets = consumeBottomSystemInsets,
            modifier = modifier,
            drawerContent = drawerContent,
            content = content,
        )
    }
}

/** Stable textual label used by a back affordance without adding decorative glyphs. */
@Composable
fun BackLabel(onClick: () -> Unit, label: String, modifier: Modifier = Modifier) {
    androidx.compose.material3.TextButton(
        onClick = onClick,
        modifier = modifier.testTag("shell.navigation.back"),
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = label)
        Text(label, modifier = Modifier.padding(start = 4.dp))
    }
}
