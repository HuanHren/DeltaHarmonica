package com.huanhren.deltaharmonica.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

@Composable
internal fun PlayerHeading(
    title: String,
    format: String,
    noteBadge: String,
    @StringRes status: Int,
    failed: Boolean,
) {
    val colors = StudioTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (format.isNotBlank()) StudioBadge(format, accent = true)
            StudioBadge(noteBadge)
        }
        Text(
            title,
            style = StudioTypography.headlineLarge.copy(lineBreak = LineBreak.Paragraph),
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(status),
            style = StudioTypography.bodyMedium,
            color = if (failed) colors.error else colors.onSurfaceSecondary,
        )
    }
}

@Composable
internal fun PlayerTransport(
    phase: PlaybackStatus,
    onMain: () -> Unit,
    canStop: Boolean,
    canStart: Boolean,
    onStop: () -> Unit,
) {
    val showPause = phase == PlaybackStatus.PLAYING || phase == PlaybackStatus.PAUSING
    val action = when (phase) {
        PlaybackStatus.PLAYING, PlaybackStatus.PAUSING -> R.string.session_pause
        PlaybackStatus.PAUSED -> R.string.session_resume
        PlaybackStatus.COMPLETED -> R.string.player_restart
        else -> R.string.studio_play
    }
    val target = maxOf(52.dp, Spacing.touchTarget)
    val margin = PaddingValues(horizontal = Spacing.card, vertical = Spacing.small)
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Button(
            onClick = onMain,
            modifier = Modifier.weight(1.3f, fill = true).testTag("player/start"),
            enabled = phase == PlaybackStatus.PLAYING || phase == PlaybackStatus.PAUSED || canStart,
            minWidth = maxOf(120.dp, Spacing.touchTarget),
            minHeight = target,
            insideMargin = margin,
            colors = ButtonDefaults.buttonColorsPrimary(),
            indication = studioPressIndication(StudioTheme.colorScheme.onPrimary),
        ) {
            PlayerButtonLabel(if (showPause) ProductIcon.Pause else ProductIcon.Play, action)
        }
        Button(
            onClick = onStop,
            modifier = Modifier.weight(1f, fill = true).testTag("player/stop"),
            enabled = canStop,
            indication = studioPressIndication(StudioTheme.colorScheme.error),
            minWidth = maxOf(104.dp, Spacing.touchTarget),
            minHeight = target,
            insideMargin = margin,
            colors = ButtonDefaults.buttonColors(
                color = StudioTheme.colorScheme.error.copy(alpha = .10f),
                contentColor = StudioTheme.colorScheme.error,
            ),
        ) {
            PlayerButtonLabel(ProductIcon.Stop, R.string.overlay_stop)
        }
    }
}

@Composable
internal fun PlayerButtonLabel(icon: ProductIcon, @StringRes label: Int) {
    ProductGlyph(icon, LocalContentColor.current, Modifier.size(18.dp))
    Spacer(Modifier.width(Spacing.small))
    Text(stringResource(label), style = MiuixTheme.textStyles.button)
}

@Composable
internal fun PlaybackSpeedSlider(
    title: String,
    speed: Double,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onChange: (Double) -> Unit,
) {
    val valueLabel = PlaybackSpeed.label(speed)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionTitle(title) }
            Text(valueLabel, color = MiuixTheme.colorScheme.primary, style = StudioTypography.titleMedium)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = speed.toFloat(),
                onValueChange = { value ->
                    val next = PlaybackSpeed.value((value * PlaybackSpeed.NORMAL).roundToInt())
                    if (next != speed) onChange(next)
                },
                enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = Spacing.touchTarget).semantics {
                    contentDescription = title
                    stateDescription = valueLabel
                },
                valueRange = PlaybackSpeed.value(PlaybackSpeed.MIN).toFloat()..PlaybackSpeed.value(PlaybackSpeed.MAX).toFloat(),
                steps = PlaybackSpeed.MAX - PlaybackSpeed.MIN - 1,
            )
            TextAction(onClick = { onChange(1.0) }, enabled = enabled && speed != 1.0) {
                Text(stringResource(R.string.reset_speed))
            }
        }
    }
}

@Composable
internal fun PlayerProgress(
    progress: PlaybackProgress,
    planned: Int,
    noteLabel: String? = progress.current,
    plannedMs: Long = 0L,
    @StringRes readyHint: Int? = null,
    showStatus: Boolean = true,
    activeInput: PlaybackInput? = null,
) {
    val colors = StudioTheme.colorScheme
    val failed = progress.phase == PlaybackStatus.FAILED
    val duration = progress.timelineDuration(plannedMs)
    val elapsed = progress.timelineElapsed(duration)
    val fraction = sessionFraction(progress)
    val spokenTime = spokenTimeline(elapsed, duration)
    val key = noteLabel?.takeIf { it.startsWith("NOTE_") }?.substringAfter('_')?.toIntOrNull()
    val currentNote = if (key != null) stringResource(R.string.music_numbered_key, key) else noteLabel.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
        if (showStatus) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(sessionStatus(progress, readyHint)),
                    Modifier.weight(1f),
                    style = StudioTypography.labelLarge,
                    color = if (failed) colors.error else colors.onSurfaceSecondary,
                )
                SupportingText(currentNote, Modifier.testTag("player/current-note"), maxLines = 1)
            }
        }
        Column(
            Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget).testTag("player/progress")
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    stateDescription = spokenTime
                }
                .focusable(),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            SessionProgressLine(fraction, Modifier.clearAndSetSemantics {}, thickness = 5.dp)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val timeStyle = StudioTypography.value.copy(fontWeight = FontWeight.Medium)
                Text(musicDuration(elapsed), Modifier.semantics { hideFromAccessibility() }, style = timeStyle, color = colors.onSurface)
                if (showStatus) Spacer(Modifier.weight(1f)) else Text(
                    currentNote,
                    Modifier.weight(1f).testTag("player/current-note"),
                    color = if (currentNote.isNotEmpty()) colors.primary else colors.onSurfaceSecondary,
                    style = StudioTypography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Text(
                    musicDuration(duration),
                    Modifier.semantics { hideFromAccessibility() },
                    style = timeStyle,
                    color = colors.onSurface,
                    textAlign = TextAlign.End,
                )
            }
        }
        if (progress.phase == PlaybackStatus.WAITING_FOR_GAME) SupportingText(stringResource(R.string.player_phase_waiting_detail))
        if (activeInput == PlaybackInput.ACCESSIBILITY &&
            (progress.phase == PlaybackStatus.PAUSING || progress.phase == PlaybackStatus.STOPPING)
        ) {
            SupportingText(stringResource(R.string.player_wait_for_touch_release))
        }
        if (failed) progress.error?.let { SupportingText(messageText(it), error = true, maxLines = 3) }
    }
}
