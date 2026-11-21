package com.phantomstage.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

@Immutable
data class StatusPalette(
    val okContainer: Color,
    val onOkContainer: Color,
    val warnContainer: Color,
    val onWarnContainer: Color,
    val activeContainer: Color,
    val onActiveContainer: Color
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF2B59C3),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE4FF),
    onPrimaryContainer = Color(0xFF00174B),
    secondary = Color(0xFF0F766E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF042F2E),
    surface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFFE2E8F0)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF93B4FF),
    onPrimary = Color(0xFF002B75),
    primaryContainer = Color(0xFF193E8F),
    onPrimaryContainer = Color(0xFFDCE4FF),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF0B4F49),
    onSecondaryContainer = Color(0xFF99F6E4),
    surface = Color(0xFF0F141C),
    surfaceVariant = Color(0xFF1E2633)
)

private val LightStatusPalette = StatusPalette(
    okContainer = Color(0xFFD1FAE5),
    onOkContainer = Color(0xFF065F46),
    warnContainer = Color(0xFFFEF3C7),
    onWarnContainer = Color(0xFF92400E),
    activeContainer = Color(0xFFE0E7FF),
    onActiveContainer = Color(0xFF1E3A8A)
)

private val DarkStatusPalette = StatusPalette(
    okContainer = Color(0xFF064E3B),
    onOkContainer = Color(0xFF6EE7B7),
    warnContainer = Color(0xFF78350F),
    onWarnContainer = Color(0xFFFDE68A),
    activeContainer = Color(0xFF1E3A8A),
    onActiveContainer = Color(0xFFBFDBFE)
)

val LocalStatusPalette = staticCompositionLocalOf { DarkStatusPalette }

@Composable
fun PhantomStageTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    val statusPalette = if (darkTheme) DarkStatusPalette else LightStatusPalette

    CompositionLocalProvider(LocalStatusPalette provides statusPalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
