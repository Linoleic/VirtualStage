package com.phantomstage.ui.theme

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.view.WindowCompat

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

private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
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

object ThemeSettings {
    private const val PREFS_NAME = "phantomstage_ui_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_DYNAMIC_COLOR = "dynamic_color"
    private const val KEY_LANGUAGE_TAG = "language_tag"

    var mode by mutableStateOf("system")
    var dynamicColor by mutableStateOf(true)
    var languageTag by mutableStateOf("")

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        mode = prefs.getString(KEY_THEME_MODE, "system") ?: "system"
        dynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, true)
        languageTag = prefs.getString(KEY_LANGUAGE_TAG, "") ?: ""
    }

    fun readLanguageTag(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LANGUAGE_TAG, "") ?: ""
    }

    fun setMode(context: Context, value: String) {
        mode = value
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_THEME_MODE, value)
        }
    }

    fun setDynamicColor(context: Context, enabled: Boolean) {
        dynamicColor = enabled
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_DYNAMIC_COLOR, enabled)
        }
    }

    fun setLanguageTag(context: Context, tag: String) {
        languageTag = tag
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_LANGUAGE_TAG, tag)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PhantomStageTheme(
    darkTheme: Boolean = when (ThemeSettings.mode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    },
    dynamicColor: Boolean = ThemeSettings.dynamicColor,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    val targetScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    val targetStatus = if (darkTheme) DarkStatusPalette else LightStatusPalette
    val animatedStatus = StatusPalette(
        okContainer = themeColor(targetStatus.okContainer),
        onOkContainer = themeColor(targetStatus.onOkContainer),
        warnContainer = themeColor(targetStatus.warnContainer),
        onWarnContainer = themeColor(targetStatus.onWarnContainer),
        activeContainer = themeColor(targetStatus.activeContainer),
        onActiveContainer = themeColor(targetStatus.onActiveContainer)
    )

    CompositionLocalProvider(LocalStatusPalette provides animatedStatus) {
        MaterialExpressiveTheme(
            colorScheme = animatedScheme(targetScheme),
            motionScheme = MotionScheme.expressive(),
            shapes = ExpressiveShapes,
            content = content
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun themeColor(value: Color): Color = animateColorAsState(
    targetValue = value,
    animationSpec = MotionScheme.expressive().defaultEffectsSpec(),
    label = "themeColor"
).value

@Composable
private fun animatedScheme(target: ColorScheme): ColorScheme = target.copy(
    primary = themeColor(target.primary),
    onPrimary = themeColor(target.onPrimary),
    primaryContainer = themeColor(target.primaryContainer),
    onPrimaryContainer = themeColor(target.onPrimaryContainer),
    inversePrimary = themeColor(target.inversePrimary),
    secondary = themeColor(target.secondary),
    onSecondary = themeColor(target.onSecondary),
    secondaryContainer = themeColor(target.secondaryContainer),
    onSecondaryContainer = themeColor(target.onSecondaryContainer),
    tertiary = themeColor(target.tertiary),
    onTertiary = themeColor(target.onTertiary),
    tertiaryContainer = themeColor(target.tertiaryContainer),
    onTertiaryContainer = themeColor(target.onTertiaryContainer),
    background = themeColor(target.background),
    onBackground = themeColor(target.onBackground),
    surface = themeColor(target.surface),
    onSurface = themeColor(target.onSurface),
    surfaceVariant = themeColor(target.surfaceVariant),
    onSurfaceVariant = themeColor(target.onSurfaceVariant),
    surfaceTint = themeColor(target.surfaceTint),
    inverseSurface = themeColor(target.inverseSurface),
    inverseOnSurface = themeColor(target.inverseOnSurface),
    error = themeColor(target.error),
    onError = themeColor(target.onError),
    errorContainer = themeColor(target.errorContainer),
    onErrorContainer = themeColor(target.onErrorContainer),
    outline = themeColor(target.outline),
    outlineVariant = themeColor(target.outlineVariant),
    scrim = themeColor(target.scrim),
    surfaceBright = themeColor(target.surfaceBright),
    surfaceDim = themeColor(target.surfaceDim),
    surfaceContainer = themeColor(target.surfaceContainer),
    surfaceContainerHigh = themeColor(target.surfaceContainerHigh),
    surfaceContainerHighest = themeColor(target.surfaceContainerHighest),
    surfaceContainerLow = themeColor(target.surfaceContainerLow),
    surfaceContainerLowest = themeColor(target.surfaceContainerLowest)
)
