package com.huanhren.deltaharmonica.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.playback.PlaybackPreparation
import com.huanhren.deltaharmonica.playback.PlaybackProgress
import com.huanhren.deltaharmonica.playback.PlaybackStatus
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun <T> TransportChoices(
    options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, enabled: Boolean,
) {
    val colors = StudioTheme.colorScheme
    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { option ->
            val active = selected == option
            val tint = if (active) colors.primary else colors.onSurfaceSecondary
            Box(Modifier.sizeIn(minWidth = Spacing.touchTarget, minHeight = Spacing.touchTarget)
                .selectable(active, enabled = enabled, role = Role.RadioButton) { onSelect(option) }
                .padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                Text(label(option), color = tint.copy(alpha = if (enabled || active) 1f else .58f),
                    style = StudioTypography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                if (active) Box(Modifier.align(Alignment.BottomCenter).width(22.dp).height(2.dp)
                    .background(colors.primary))
            }
        }
    }
}

@Composable
internal fun rememberControlsProgress(): State<PlaybackProgress> {
    val progress = PlaybackPreparation.progress.collectAsStateWithLifecycle()
    return remember(progress) { derivedStateOf(structuralEqualityPolicy()) { progress.value.forControls() } }
}

private fun PlaybackProgress.forControls() = copy(
    elapsedMs = 0L,
    completed = if (phase == PlaybackStatus.FAILED) completed else 0,
    current = null,
)

@StringRes
internal fun sessionStatus(progress: PlaybackProgress): Int = when (progress.phase) {
    PlaybackStatus.READY -> R.string.player_phase_ready
    PlaybackStatus.CHECKING -> R.string.player_phase_checking
    PlaybackStatus.CONFIRMING -> R.string.player_phase_confirming
    PlaybackStatus.WAITING_FOR_GAME -> R.string.player_phase_waiting
    PlaybackStatus.PLAYING -> R.string.player_phase_playing
    PlaybackStatus.PAUSING -> R.string.session_pausing
    PlaybackStatus.PAUSED -> R.string.session_paused
    PlaybackStatus.STOPPING -> R.string.player_phase_stopping
    PlaybackStatus.COMPLETED -> if (progress.stopped) R.string.player_phase_stopped else R.string.player_phase_completed
    PlaybackStatus.FAILED -> R.string.player_phase_failed
}

internal fun sessionFraction(progress: PlaybackProgress): Float = when {
    progress.phase == PlaybackStatus.COMPLETED && !progress.stopped && progress.total > 0 -> 1f
    progress.durationMs > 0 -> (progress.elapsedMs.toFloat() / progress.durationMs).coerceIn(0f, 1f)
    else -> playbackFraction(progress)
}

@Composable
internal fun MusicIconButton(
    icon: ProductIcon,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    background: Color = Color.Transparent,
    foreground: Color = StudioTheme.colorScheme.onSurface,
    extent: Dp = Spacing.touchTarget,
    glyphSize: Dp = 22.dp,
    animateGlyph: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduced = LocalAppearance.current.reducedEffects
    val scale by animateFloatAsState(if (pressed && !reduced) .95f else 1f,
        if (reduced) snap() else tween(MusicMotion.feedback), label = "control press")
    val shape = RoundedCornerShape(if (extent > 56.dp) 24.dp else 14.dp)
    val ink = if (enabled) foreground else StudioTheme.colorScheme.onSurfaceSecondary.copy(alpha = .46f)
    val fill = if (enabled) background else background.copy(alpha = background.alpha * .14f)
    Box(modifier.size(extent).semantics { contentDescription = description }
        .clip(shape).clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale }.background(fill, shape),
            contentAlignment = Alignment.Center) {
            if (animateGlyph && (icon == ProductIcon.Play || icon == ProductIcon.Pause)) {
                PlayPauseGlyph(icon == ProductIcon.Pause, reduced, ink, Modifier.size(glyphSize))
            } else ProductGlyph(icon, ink, Modifier.size(glyphSize))
        }
    }
}

private val playLeft = floatArrayOf(.28f, .19f, .49f, .323f, .49f, .677f, .28f, .81f)
private val playRight = floatArrayOf(.49f, .323f, .77f, .50f, .77f, .50f, .49f, .677f)
private val pauseLeft = floatArrayOf(.26f, .19f, .42f, .19f, .42f, .81f, .26f, .81f)
private val pauseRight = floatArrayOf(.58f, .19f, .74f, .19f, .74f, .81f, .58f, .81f)

@Composable
private fun PlayPauseGlyph(pausedGlyph: Boolean, reducedMotion: Boolean, ink: Color, modifier: Modifier) {
    val morph = animateFloatAsState(if (pausedGlyph) 1f else 0f,
        if (reducedMotion) snap() else tween(MusicMotion.transport, easing = FastOutSlowInEasing), label = "play pause shape")
    val path = remember { Path() }
    Canvas(modifier) {
        val fraction = morph.value
        fun appendContour(from: FloatArray, to: FloatArray) {
            for (index in from.indices step 2) {
                val x = (from[index] + (to[index] - from[index]) * fraction) * size.width
                val y = (from[index + 1] + (to[index + 1] - from[index + 1]) * fraction) * size.height
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
        path.rewind()
        appendContour(playLeft, pauseLeft)
        appendContour(playRight, pauseRight)
        drawPath(path, ink)
    }
}

@Composable
internal fun SessionProgressLine(fraction: Float, modifier: Modifier = Modifier, thickness: Dp = 4.dp) {
    val colors = StudioTheme.colorScheme
    Canvas(modifier.fillMaxWidth().height(thickness).progressSemantics(fraction)) {
        val radius = size.height / 2f
        val end = (size.width - radius).coerceAtLeast(radius)
        val start = Offset(radius, radius)
        drawLine(colors.onSurface.copy(alpha = .12f), start, Offset(end, radius), size.height, StrokeCap.Round)
        val progress = fraction
        if (progress > 0f) drawLine(colors.primary, start, Offset(radius + (end - radius) * progress, radius), size.height, StrokeCap.Round)
    }
}

@Composable
internal fun MiniPlayer(workspace: MidiWorkspace, onOpen: (start: Boolean) -> Unit, modifier: Modifier = Modifier) {
    val id = workspace.songId ?: return
    if (workspace.report == null) return
    val colors = StudioTheme.colorScheme
    val progress by rememberControlsProgress()
    val controls = playbackControls(progress, PlaybackPreparation.activeRunner != null, PlaybackPreparation.cancelPendingStart != null)
    val active = progress.phase == PlaybackStatus.PLAYING || progress.phase == PlaybackStatus.PAUSING
    val paused = progress.phase == PlaybackStatus.PAUSED
    val canCancel = progress.phase == PlaybackStatus.WAITING_FOR_GAME && controls.canStop
    val glyph = when {
        canCancel -> ProductIcon.Stop
        active -> ProductIcon.Pause
        else -> ProductIcon.Play
    }
    val actionLabel = when {
        canCancel -> R.string.overlay_stop
        paused -> R.string.session_resume
        active -> R.string.session_pause
        else -> R.string.studio_play
    }
    Box(modifier.testTag("mini/player")) {
        Box(Modifier.coverTransition(id, "mini", "container").matchParentSize()
            .background(colors.surface, RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)))
        Column(Modifier.fillMaxWidth()) {
            MiniTimeline()
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).heightIn(min = Spacing.touchTarget).testTag("mini/open")
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.session_expand)) { onOpen(false) }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MusicArtwork(id, Modifier.size(36.dp), 5.dp, "mini")
                    Column(Modifier.weight(1f)) {
                        Text(workspace.name, Modifier.coverTransition(id, "mini", "title"), style = StudioTypography.labelLarge,
                            overflow = TextOverflow.Ellipsis, maxLines = 1)
                        SupportingText(stringResource(sessionStatus(progress)), error = progress.phase == PlaybackStatus.FAILED, maxLines = 1)
                    }
                }
                MusicIconButton(glyph, stringResource(actionLabel), {
                    when {
                        canCancel -> PlaybackPreparation.stopPlayback()
                        active || paused -> PlaybackPreparation.togglePause()
                        else -> onOpen(true)
                    }
                }, Modifier.testTag("mini/control"), enabled = paused || canCancel || progress.phase == PlaybackStatus.PLAYING || controls.canStart,
                    foreground = colors.primary, animateGlyph = true)
                if (controls.canStop && !canCancel) {
                    MusicIconButton(ProductIcon.Stop, stringResource(R.string.overlay_stop), { PlaybackPreparation.stopPlayback() },
                        Modifier.testTag("mini/stop"), foreground = colors.onErrorContainer, background = colors.errorContainer)
                }
            }
        }
    }
}

@Composable
private fun MiniTimeline() {
    val progress by PlaybackPreparation.progress.collectAsStateWithLifecycle()
    SessionProgressLine(sessionFraction(progress), thickness = 2.dp)
}
