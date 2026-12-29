package com.huanhren.deltaharmonica.ui.theme

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import com.huanhren.deltaharmonica.ui.StudioAppearance
import com.huanhren.deltaharmonica.ui.StudioSeed
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

enum class ThemeMode(val mode: ColorSchemeMode, val monet: Boolean, val forcedDark: Boolean?) {
    SYSTEM(ColorSchemeMode.System, false, null),
    LIGHT(ColorSchemeMode.Light, false, false),
    DARK(ColorSchemeMode.Dark, false, true),
    MONET_SYSTEM(ColorSchemeMode.MonetSystem, true, null),
    MONET_LIGHT(ColorSchemeMode.MonetLight, true, false),
    MONET_DARK(ColorSchemeMode.MonetDark, true, true),
}

object Spacing {
    val fine = 4.dp
    val small = 8.dp
    val item = 12.dp
    val card = item
    val page = TopAppBarDefaults.TitlePadding
    val section = 24.dp
    val contentWidth = 760.dp
    val minimumTouchTarget = 48.dp
    val touchTarget
        @Composable @ReadOnlyComposable
        get() = minimumTouchTarget *
            (LocalDeviceDensity.current.density / LocalDensity.current.density).coerceAtLeast(1f)
}

// The native bars center their controls in a fixed-height row.
@Composable
internal fun minimumToolbarDensity(rowHeight: Dp): Density {
    val density = LocalDensity.current
    val minimum = with(LocalDeviceDensity.current) { Spacing.minimumTouchTarget.toPx() } / rowHeight.value
    return if (density.density < minimum) Density(minimum, density.fontScale) else density
}

object ShapeTokens {
    val controlRadius = 16.dp
    val cardRadius = CardDefaults.CornerRadius
    val pill = RoundedCornerShape(50)
    val card = RoundedCornerShape(cardRadius)
    val preferenceGroup = RoundedCornerShape(CardDefaults.CornerRadius)
    val raised = 4.dp
}

object StudioTypography {
    val headlineLarge: TextStyle
        @Composable @ReadOnlyComposable get() = MiuixTheme.textStyles.title1.copy(fontWeight = FontWeight.Bold)
    val headlineMedium: TextStyle
        @Composable @ReadOnlyComposable get() = MiuixTheme.textStyles.title2.copy(fontWeight = FontWeight.Bold)
    val titleLarge: TextStyle
        @Composable @ReadOnlyComposable get() = MiuixTheme.textStyles.title3.copy(fontWeight = FontWeight.SemiBold)
    val titleMedium: TextStyle
        @Composable @ReadOnlyComposable get() = MiuixTheme.textStyles.main.copy(fontWeight = FontWeight.SemiBold)
    val bodyLarge: TextStyle @Composable @ReadOnlyComposable get() = MiuixTheme.textStyles.body1
    val bodyMedium: TextStyle @Composable @ReadOnlyComposable get() = MiuixTheme.textStyles.body2
    val bodySmall: TextStyle @Composable @ReadOnlyComposable get() = MiuixTheme.textStyles.footnote1
    val labelLarge: TextStyle
        @Composable @ReadOnlyComposable get() = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.Medium)
    val value: TextStyle
        @Composable @ReadOnlyComposable get() = MiuixTheme.textStyles.body2.copy(fontFeatureSettings = "tnum")
}

val LocalAppearance = staticCompositionLocalOf { StudioAppearance() }
val LocalDeviceDensity = staticCompositionLocalOf { Density(1f) }

object StudioTheme {
    val colorScheme: Colors @Composable @ReadOnlyComposable get() = MiuixTheme.colorScheme
    val typography = StudioTypography
}
internal val Colors.onSurfaceVariant get() = onSurfaceSecondary

@Composable
fun DeltaTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) =
    DeltaTheme(StudioAppearance(theme = mode), content)

@Composable
fun DeltaTheme(appearance: StudioAppearance, content: @Composable () -> Unit) {
    val platformDensity = LocalDensity.current
    val scaled = remember(platformDensity, appearance.scale) {
        Density(platformDensity.density * appearance.scale, platformDensity.fontScale)
    }
    val controller = appearanceThemeController(appearance)
    val modalPresence = remember { ModalPresenceRegistry() }
    CompositionLocalProvider(
        LocalAppearance provides appearance,
        LocalHapticFeedback provides if (appearance.haptics) LocalHapticFeedback.current else SilentHaptics,
        LocalDensity provides scaled,
        LocalDeviceDensity provides platformDensity,
        LocalModalPresence provides modalPresence,
    ) {
        MiuixTheme(controller = controller) {
            val indication = if (appearance.reducedEffects || !ValueAnimator.areAnimatorsEnabled()) {
                StudioIndication(MiuixTheme.colorScheme.onSurface, radial = false)
            } else LocalIndication.current
            // Keep navigation in the same composition when switching the motion preference.
            CompositionLocalProvider(LocalIndication provides indication, content = content)
        }
    }
}

@Composable
internal fun appearanceThemeController(appearance: StudioAppearance, mode: ThemeMode = appearance.theme): ThemeController {
    val dark = mode.forcedDark ?: isSystemInDarkTheme()
    val seed = appearance.seed?.let { Color(it.hex) }
    val dynamicSeed = seed ?: if (Build.VERSION.SDK_INT < 31) Color(StudioSeed.TEAL.hex) else null
    val lightColors = remember(seed) { nativeThemeColors(dark = false, seed = seed) }
    val darkColors = remember(seed) { nativeThemeColors(dark = true, seed = seed) }
    return remember(mode, dynamicSeed, dark, lightColors, darkColors) {
        ThemeController(
            colorSchemeMode = mode.mode,
            lightColors = lightColors,
            darkColors = darkColors,
            keyColor = dynamicSeed,
            isDark = dark,
        )
    }
}

internal fun nativeThemeColors(dark: Boolean, seed: Color? = null): Colors {
    val colors = if (dark) darkColorScheme() else lightColorScheme()
    val buttonText = if (dark) colors.surface else colors.onPrimary
    val behindAccent = if (dark) colors.background else colors.surface
    val primary = readableAccent(seed ?: colors.primary, behindAccent, buttonText, colors.onSurface)
    return colors.copy(
        primary = primary,
        primaryVariant = primary,
        onPrimary = buttonText,
        primaryContainer = if (seed == null) colors.tertiaryContainer else lerp(colors.surface, primary, .16f),
        onPrimaryContainer = colors.onSurface,
        onSecondaryContainer = colors.onSecondaryVariant,
        error = readableAccent(colors.error, behindAccent, buttonText, colors.onSurface),
        onError = buttonText,
    )
}

private fun readableAccent(accent: Color, surface: Color, buttonText: Color, ink: Color): Color {
    fun readable(color: Color) = contrast(color, surface) >= 4.6f && contrast(color, buttonText) >= 4.6f
    if (readable(accent)) return accent
    var low = 0f
    var high = 1f
    repeat(16) {
        val fraction = (low + high) / 2
        if (readable(lerp(accent, ink, fraction))) high = fraction else low = fraction
    }
    return lerp(accent, ink, high)
}

private fun contrast(first: Color, second: Color): Float {
    val firstLuminance = first.luminance()
    val secondLuminance = second.luminance()
    return (maxOf(firstLuminance, secondLuminance) + .05f) / (minOf(firstLuminance, secondLuminance) + .05f)
}
