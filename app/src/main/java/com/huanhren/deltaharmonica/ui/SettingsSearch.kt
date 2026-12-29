package com.huanhren.deltaharmonica.ui

import android.animation.ValueAnimator
import androidx.annotation.StringRes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.ui.theme.LocalAppearance
import com.huanhren.deltaharmonica.ui.theme.Spacing
import com.huanhren.deltaharmonica.ui.theme.StudioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import java.util.Locale
import kotlin.math.roundToInt

internal enum class SettingsEntry(
    val page: SettingsPage,
    @StringRes val title: Int,
    val anchor: String,
    @StringRes val aliases: Int = 0,
) {
    DEFAULT_RANGE(SettingsPage.PLAYBACK, R.string.studio_default_range, "studio/range", R.string.settings_range_aliases),
    DEFAULT_SPEED(SettingsPage.PLAYBACK, R.string.default_speed, "studio/speed", R.string.settings_speed_aliases),
    OCTAVE(SettingsPage.PLAYBACK, R.string.preview_octave, "studio/settings/octave"),
    SKIP_SEMITONE(SettingsPage.PLAYBACK, R.string.player_skip_semitone, "studio/settings/semitone", R.string.settings_semitone_aliases),
    BACKEND(SettingsPage.PLAYBACK, R.string.backend, "studio/settings/backend", R.string.settings_backend_aliases),
    VOLUME_STOP(SettingsPage.PLAYBACK, R.string.volume_stop, "studio/settings/volume-stop"),
    VOLUME_PAUSE(SettingsPage.PLAYBACK, R.string.volume_pause, "studio/volume-pause"),
    OVERLAY_PERMISSION(SettingsPage.OVERLAY, R.string.settings_overlay_permission_title, "studio/settings/overlay-permission", R.string.settings_overlay_aliases),
    CALIBRATION(SettingsPage.CALIBRATION, R.string.calibrate, "studio/settings/calibration", R.string.settings_calibration_aliases),
    CALIBRATION_TEST(SettingsPage.CALIBRATION, R.string.calibration_test, "studio/settings/calibration-test"),
    IMPORT(SettingsPage.LIBRARY, R.string.library_import_track, "studio/settings/import", R.string.settings_import_aliases),
    DOWNLOADS(SettingsPage.LIBRARY, R.string.download_folder, "studio/settings/downloads", R.string.download_aliases),
    BACKUP(SettingsPage.LIBRARY, R.string.backup_title, "studio/settings/backup"),
    ACCESSIBILITY(SettingsPage.SYSTEM, R.string.settings_accessibility_title, "studio/settings/accessibility", R.string.settings_accessibility_aliases),
    INPUT_STATUS(SettingsPage.SYSTEM, R.string.settings_input_status, "studio/settings/input-status", R.string.settings_backend_aliases),
    ROOT(SettingsPage.SYSTEM, R.string.root_request_authorization, "studio/settings/root", R.string.settings_root_aliases),
    THEME(SettingsPage.APPEARANCE, R.string.settings_theme_all_modes, "studio/theme", R.string.settings_theme_aliases),
    LANGUAGE(SettingsPage.APPEARANCE, R.string.language, "studio/language"),
    HOME_LAYOUT(SettingsPage.APPEARANCE, R.string.home_layout, "studio/home-layout"),
    LAUNCHER(SettingsPage.APPEARANCE, R.string.launcher_icon, "studio/launcher"),
    DYNAMIC_COLOR(SettingsPage.APPEARANCE, R.string.dynamic_color, "studio/settings/color"),
    BLUR(SettingsPage.APPEARANCE, R.string.blur_live, "studio/blur"),
    GLASS(SettingsPage.APPEARANCE, R.string.glass_effect, "studio/glass"),
    HAPTICS(SettingsPage.APPEARANCE, R.string.haptics, "studio/haptics", R.string.haptics_aliases),
    ANIMATION(SettingsPage.APPEARANCE, R.string.reduced_effects, "studio/reduce-effects", R.string.settings_animation_aliases),
    NAVIGATION(SettingsPage.APPEARANCE, R.string.settings_navigation_style, "studio/navigation-style", R.string.settings_navigation_aliases),
    NAV_LABELS(SettingsPage.APPEARANCE, R.string.show_labels, "studio/labels"),
    NAV_SCROLL(SettingsPage.APPEARANCE, R.string.hide_nav_scroll, "studio/hide-scroll"),
    BACK_GESTURE(SettingsPage.APPEARANCE, R.string.predictive_back, "studio/predictive-back"),
    SCALE(SettingsPage.APPEARANCE, R.string.interface_scale, "studio/scale", R.string.settings_scale_aliases),
    AUTO_UPDATE(SettingsPage.UPDATES, R.string.update_automatic, "updates/automatic"),
    CHECK_UPDATE(SettingsPage.UPDATES, R.string.update_check, "updates/check"),
    DIAGNOSTICS(SettingsPage.ABOUT, R.string.settings_diagnostics, "studio/settings/diagnostics"),
}

internal fun searchSettings(
    query: String,
    entries: List<SettingsEntry>,
    text: (Int) -> String,
): List<SettingsEntry> {
    val normalized = query.trim().lowercase(Locale.ROOT)
    if (normalized.isEmpty()) return emptyList()
    val terms = normalized.split(Regex("\\s+"))
    val phrase = terms.joinToString(" ")
    return entries.mapNotNull { entry ->
        val title = text(entry.title).lowercase(Locale.ROOT)
        val aliases = if (entry.aliases == 0) "" else text(entry.aliases).lowercase(Locale.ROOT)
        val score = when {
            title == phrase -> 0
            title.contains(phrase) -> 1
            terms.all { it in title } -> 2
            terms.all { it in title || it in aliases } -> 3
            else -> return@mapNotNull null
        }
        entry to score
    }.sortedBy { it.second }.map { it.first }
}

internal class SettingsHighlight(val entry: SettingsEntry, val finish: () -> Unit)

internal class SettingsScrollTarget(val highlight: SettingsHighlight, val scroll: ScrollState) {
    val viewportTop = mutableStateOf<Float?>(null)
}

internal val LocalSettingsScrollTarget = staticCompositionLocalOf<SettingsScrollTarget?> { null }

@Composable
internal fun Modifier.settingsAnchor(entry: SettingsEntry): Modifier {
    val tagged = testTag(entry.anchor)
    val target = LocalSettingsScrollTarget.current?.takeIf { it.highlight.entry == entry } ?: return tagged
    val unscrolledTop = remember(target) { mutableStateOf<Float?>(null) }
    val gap = with(LocalDensity.current) { Spacing.small.toPx() }
    val accent = StudioTheme.colorScheme.primary
    val reduced = LocalAppearance.current.reducedEffects || !ValueAnimator.areAnimatorsEnabled()
    LaunchedEffect(target) {
        val offset = snapshotFlow {
            val top = unscrolledTop.value
            val viewport = target.viewportTop.value
            if (top != null && viewport != null) (top - viewport - gap).roundToInt().coerceAtLeast(0) else null
        }.filterNotNull().first()
        try {
            val destination = offset.coerceAtMost(target.scroll.maxValue)
            if (reduced) target.scroll.scrollTo(destination)
            else target.scroll.animateScrollTo(destination, tween(MusicMotion.navigation))
            delay(if (reduced) 850L else 1350L)
        } finally {
            target.highlight.finish()
        }
    }
    return tagged.onGloballyPositioned { coordinates ->
        unscrolledTop.value = coordinates.positionInRoot().y + target.scroll.value
    }
        .drawBehind { drawRect(accent, Offset.Zero, Size(2.dp.toPx(), size.height)) }
}
