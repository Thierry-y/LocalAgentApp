package com.yty.localagent.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.yty.localagent.core.settings.ThemeMode

private val LightColorScheme = lightColorScheme(
    primary = AppColors.LightPrimary,
    onPrimary = AppColors.LightOnPrimary,
    primaryContainer = AppColors.LightPrimaryContainer,
    onPrimaryContainer = AppColors.LightOnPrimaryContainer,
    secondary = AppColors.LightSecondary,
    onSecondary = AppColors.LightOnSecondary,
    secondaryContainer = AppColors.LightSecondaryContainer,
    onSecondaryContainer = AppColors.LightOnSecondaryContainer,
    tertiary = AppColors.LightTertiary,
    onTertiary = AppColors.LightOnTertiary,
    tertiaryContainer = AppColors.LightTertiaryContainer,
    onTertiaryContainer = AppColors.LightOnTertiaryContainer,
    error = AppColors.LightError,
    onError = AppColors.LightOnError,
    errorContainer = AppColors.LightErrorContainer,
    onErrorContainer = AppColors.LightOnErrorContainer,
    background = AppColors.LightBackground,
    onBackground = AppColors.LightOnBackground,
    surface = AppColors.LightSurface,
    onSurface = AppColors.LightOnSurface,
    surfaceVariant = AppColors.LightSurfaceVariant,
    onSurfaceVariant = AppColors.LightOnSurfaceVariant,
    outline = AppColors.LightOutline,
    outlineVariant = AppColors.LightOutlineVariant,
    inverseSurface = AppColors.LightInverseSurface,
    inverseOnSurface = AppColors.LightInverseOnSurface,
    inversePrimary = AppColors.LightInversePrimary,
    surfaceDim = AppColors.LightSurfaceDim,
    surfaceBright = AppColors.LightSurfaceBright,
    surfaceContainerLowest = AppColors.LightSurfaceContainerLowest,
    surfaceContainerLow = AppColors.LightSurfaceContainerLow,
    surfaceContainer = AppColors.LightSurfaceContainer,
    surfaceContainerHigh = AppColors.LightSurfaceContainerHigh,
    surfaceContainerHighest = AppColors.LightSurfaceContainerHighest,
)

private val DarkColorScheme = darkColorScheme(
    primary = AppColors.DarkPrimary,
    onPrimary = AppColors.DarkOnPrimary,
    primaryContainer = AppColors.DarkPrimaryContainer,
    onPrimaryContainer = AppColors.DarkOnPrimaryContainer,
    secondary = AppColors.DarkSecondary,
    onSecondary = AppColors.DarkOnSecondary,
    secondaryContainer = AppColors.DarkSecondaryContainer,
    onSecondaryContainer = AppColors.DarkOnSecondaryContainer,
    tertiary = AppColors.DarkTertiary,
    onTertiary = AppColors.DarkOnTertiary,
    tertiaryContainer = AppColors.DarkTertiaryContainer,
    onTertiaryContainer = AppColors.DarkOnTertiaryContainer,
    error = AppColors.DarkError,
    onError = AppColors.DarkOnError,
    errorContainer = AppColors.DarkErrorContainer,
    onErrorContainer = AppColors.DarkOnErrorContainer,
    background = AppColors.DarkBackground,
    onBackground = AppColors.DarkOnBackground,
    surface = AppColors.DarkSurface,
    onSurface = AppColors.DarkOnSurface,
    surfaceVariant = AppColors.DarkSurfaceVariant,
    onSurfaceVariant = AppColors.DarkOnSurfaceVariant,
    outline = AppColors.DarkOutline,
    outlineVariant = AppColors.DarkOutlineVariant,
    inverseSurface = AppColors.DarkInverseSurface,
    inverseOnSurface = AppColors.DarkInverseOnSurface,
    inversePrimary = AppColors.DarkInversePrimary,
    surfaceDim = AppColors.DarkSurfaceDim,
    surfaceBright = AppColors.DarkSurfaceBright,
    surfaceContainerLowest = AppColors.DarkSurfaceContainerLowest,
    surfaceContainerLow = AppColors.DarkSurfaceContainerLow,
    surfaceContainer = AppColors.DarkSurfaceContainer,
    surfaceContainerHigh = AppColors.DarkSurfaceContainerHigh,
    surfaceContainerHighest = AppColors.DarkSurfaceContainerHighest,
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * 主题由设置里的 [ThemeMode] 驱动（跟随系统 / 浅色 / 深色），
 * 同时同步状态栏与导航栏图标明暗，切换主题不需要重启 Activity。
 */
@Composable
fun LocalAgentTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        shapes = AppShapes,
        content = content,
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
