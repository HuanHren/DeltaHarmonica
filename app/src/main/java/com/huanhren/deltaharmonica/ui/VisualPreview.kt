package com.huanhren.deltaharmonica.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import com.huanhren.deltaharmonica.ui.theme.StudioSwitchPreference
import kotlin.math.*

private val names = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
internal fun pitch(n: Int) = names[Math.floorMod(n, 12)] + (Math.floorDiv(n, 12) - 1)
private fun stamp(ms: Long) = (ms / 60000).toString() + ":" + (ms / 1000 % 60).toString().padStart(2, '0') +
    "." + (ms / 10 % 100).toString().padStart(2, '0')
internal val orange = Color(0xFFFF902E)

internal fun SemanticsPropertyReceiver.previewSeek(player: PreviewPlayer, score: PreviewScore, position: Long) {
    progressBarRangeInfo = ProgressBarRangeInfo(position.toFloat(), 0f..score.duration.toFloat())
    setProgress { target ->
        if (!target.isFinite() || player.state.value.score !== score) false
        else {
            player.seek(target.roundToLong())
            true
        }
    }
}

@Composable
internal fun OctaveSwitch(model: AppViewModel, editable: Boolean) {
    val busy by model.libraryBusy.collectAsStateWithLifecycle()
    val importing by model.imports.state.collectAsStateWithLifecycle()
    StudioSwitchPreference(model.midiWorkspace.equivalentOctave, model::setEquivalentOctave,
        stringResource(R.string.preview_octave), summary = stringResource(R.string.preview_octave_summary),
        enabled = editable && !busy && !importing.active, modifier = Modifier.testTag("preview/octave"))
    model.octaveFailure?.let { SupportingText(messageText(it), error = true) }
}

@Composable
internal fun PreviewStrip(player: PreviewPlayer, editable: Boolean, expand: () -> Unit) {
    val s by player.state.collectAsStateWithLifecycle()
    val playing = s.mode == PreviewMode.PLAYING
    val label = stringResource(if (playing) R.string.session_pause else if (s.mode == PreviewMode.PAUSED)
        R.string.session_resume else R.string.preview_play)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Column(Modifier.weight(1f).heightIn(min = Spacing.touchTarget).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = expand)
            .testTag("preview/open").padding(horizontal = 6.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                Text(stringResource(if (s.score?.simulation != null) R.string.preview_simulated else R.string.preview_title),
                    style = StudioTypography.labelLarge)
                ProductGlyph(ProductIcon.Chevron, StudioTheme.colorScheme.onSurfaceSecondary, Modifier.size(14.dp))
            }
            Overview(s, null, Modifier.fillMaxWidth().height(36.dp))
        }
        MusicIconButton(if (playing) ProductIcon.Pause else ProductIcon.Play, label, player::toggle,
            Modifier.testTag("preview/quick"), enabled = editable && s.score != null,
            background = orange.copy(.16f), foreground = StudioTheme.colorScheme.onSurface, animateGlyph = true)
        if (s.mode != PreviewMode.IDLE) MusicIconButton(ProductIcon.Stop, stringResource(R.string.preview_stop_audio), player::stop)
    }
    if (s.failed) SupportingText(stringResource(R.string.preview_failure), error = true)
    val missing = s.score?.script?.provenance?.unmappedCount ?: 0
    if (missing > 0) SupportingText(stringResource(R.string.preview_unmapped, missing), error = true)
}

@Composable
internal fun VisualPreview(model: AppViewModel, title: String, editable: Boolean) {
    val w = model.midiWorkspace
    val preview = w.preview.state.collectAsStateWithLifecycle()
    val currentScore by remember(preview) { derivedStateOf(referentialEqualityPolicy()) { preview.value.score } }
    val score = currentScore
    Text(title, style = StudioTypography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (score != null) {
        PreviewTimeline(model, preview, editable)
        PlaybackSpeedSlider(stringResource(R.string.player_speed_title), w.speed, editable) { model.changePlan { speed = it } }
        SupportingText(stringResource(R.string.preview_roll))
        if (score.folded > 0) SupportingText(stringResource(R.string.preview_folded, score.folded))
        if (score.plan.adjustedSemitoneNotes > 0)
            SupportingText(stringResource(R.string.preview_adjusted, score.plan.adjustedSemitoneNotes))
    } else SupportingText(stringResource(if (w.simulatePerformance) R.string.preview_no_plan else R.string.preview_empty))
    score?.simulation?.let { settings ->
        val backend = if (settings.root) "Root" else stringResource(R.string.preview_accessibility)
        SupportingText(stringResource(R.string.preview_setup, backend, musicRegion(settings.region),
            musicSemitone(settings.semitone), pluralStringResource(R.plurals.music_note_count, score.notes.size,
                score.notes.size), score.plan.rootPreRollMs))
        if (score.assumedSetup) SupportingText(stringResource(R.string.preview_assumed))
    }
    StudioSwitchPreference(w.simulatePerformance, { enabled ->
        model.changePlan { simulatePerformance = enabled; invalidatePreview() }
    }, stringResource(R.string.preview_simulated), summary = stringResource(R.string.preview_simulated_hint),
        enabled = editable, modifier = Modifier.testTag("preview/performance"))
    StudioSwitchPreference(w.optimizeRoot, { value -> model.changePlan { optimizeRoot = value } },
        stringResource(R.string.preview_optimize_root), summary = stringResource(R.string.preview_optimize_root_hint),
        enabled = editable, modifier = Modifier.testTag("preview/root-timing"))
    val unmapped = w.report?.compatibility?.unmappedCount ?: 0
    if (unmapped > 0) SupportingText(stringResource(R.string.preview_unmapped, unmapped), error = true)
    StudioSwitchPreference(w.skipSemitone, model::setSkipSemitone,
        stringResource(R.string.player_skip_semitone), summary = stringResource(R.string.preview_skip_semitone_summary),
        enabled = editable, modifier = Modifier.testTag("preview/skip-semitone"))
    OctaveSwitch(model, editable)
}

@Composable
private fun PreviewTimeline(model: AppViewModel, preview: State<PreviewState>, editable: Boolean) {
    val w = model.midiWorkspace
    val player = w.preview
    val s = preview.value
    val score = s.score ?: return
    var zoom by rememberSaveable(w.songId) { mutableFloatStateOf(1f) }
    val shortWindow = rememberViewportHeightDp() < 480.dp
    if (shortWindow) PreviewTransport(player, s, score.duration, editable)
    val window = RollWindow(score.duration, s.position, zoom)
    val progress = spokenTimeline(s.position, score.duration)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(StudioTheme.colorScheme.surface)) {
        Overview(s, window, Modifier.fillMaxWidth().height(maxOf(Spacing.touchTarget, 54.dp)).testTag("preview/overview")
            .semantics {
                previewSeek(player, score, s.position)
                stateDescription = progress
            }
            .pointerInput(score) {
                detectTapGestures {
                    if (size.width > 0 && player.state.value.score === score) {
                        player.seek((it.x / size.width * score.duration).roundToLong())
                    }
                }
            })
        PianoRoll(s, score, player, zoom) { zoom = it }
        SpectrumView(s)
    }
    val planned = if (s.tailFrame < 0) score.plannedAt(s.position) else null
    val stroke = if (s.tailFrame < 0) score.controlAt(s.position) else null
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            if (planned == null) SupportingText(when {
                s.tailFrame >= 0 -> stringResource(R.string.preview_decay)
                stroke?.region != null -> musicRegion(stroke.region)
                stroke?.semitone != null -> musicSemitone(stroke.semitone)
                else -> stringResource(R.string.preview_rest)
            })
            else {
                val n = planned.event
                val original = planned.sourcePitch(score.script)
                Text(stringResource(R.string.preview_note, pitch(original), pitch(n.midiNote),
                    frequency(n.midiNote).roundToInt()), style = StudioTypography.labelLarge)
                SupportingText(stamp(n.startTimeMs) + "  ·  " + n.durationMs + " ms  ·  MIDI " + n.midiNote)
                if (score.simulation != null) SupportingText(stringResource(R.string.preview_key,
                    (planned.noteKeyIndex ?: 0) + 1, musicRegion(n.pitchRegion), musicSemitone(n.semitoneEnabled)))
            }
        }
        TextAction({ zoom = (zoom / 2).coerceAtLeast(.25f) }, enabled = zoom > .25f) {
            val label = stringResource(R.string.preview_less)
            Text("−", Modifier.semantics { contentDescription = label }, style = StudioTypography.titleLarge)
        }
        TextAction({ zoom = (zoom * 2).coerceAtMost(8f) }, enabled = zoom < 8f) {
            val label = stringResource(R.string.preview_more)
            Text("+", Modifier.semantics { contentDescription = label }, style = StudioTypography.titleLarge)
        }
    }
    if (!shortWindow) PreviewTransport(player, s, score.duration, editable)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        TextAction({ player.select(s.position, s.end) }, Modifier.testTag("preview/start"), s.position < s.end) {
            Text(stringResource(R.string.preview_start))
        }
        TextAction({ player.select(s.start, s.position) }, Modifier.testTag("preview/end"), s.position > s.start) {
            Text(stringResource(R.string.preview_end))
        }
        TextAction({ player.select(0, score.duration) }, Modifier.testTag("preview/reset")) {
            Text(stringResource(if (w.simulatePerformance) R.string.preview_reset_plan else R.string.preview_reset))
        }
    }
    if (s.start > 0 || s.end < score.duration)
        SupportingText(stringResource(R.string.preview_range, stamp(s.start), stamp(s.end)))
}

@Composable
private fun PreviewTransport(player: PreviewPlayer, s: PreviewState, duration: Long, editable: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Button(onClick = player::toggle, enabled = editable, modifier = Modifier.weight(1f).testTag("preview/play"),
            minHeight = Spacing.touchTarget, insideMargin = PaddingValues(Spacing.small),
            colors = ButtonDefaults.buttonColors(color = orange, contentColor = Color(0xFF321900))) {
            val playing = s.mode == PreviewMode.PLAYING
            PlayerButtonLabel(if (playing) ProductIcon.Pause else ProductIcon.Play,
                when (s.mode) {
                    PreviewMode.PAUSED -> R.string.session_resume
                    PreviewMode.PLAYING -> R.string.session_pause
                    else -> R.string.preview_play
                })
        }
        if (editable || s.mode != PreviewMode.IDLE) {
            MusicIconButton(ProductIcon.Stop, stringResource(R.string.preview_stop_audio), player::stop,
                Modifier.testTag("preview/stop"), background = StudioTheme.colorScheme.surface)
        }
        Text(stamp(s.position) + "\n" + stamp(duration), style = StudioTypography.value)
    }
    if (s.failed) SupportingText(stringResource(R.string.preview_failure), error = true)
}

@Composable
private fun SpectrumView(s: PreviewState) {
    val colors = StudioTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val bars = s.spectrum.bars
        Canvas(Modifier.weight(1f).height(46.dp)) {
            val step = size.width / bars.size
            bars.forEachIndexed { index, level ->
                val height = max(2.dp.toPx(), level * size.height)
                drawRoundRect(if (level > 0f) orange else colors.onSurface.copy(.17f),
                    Offset(index * step, size.height - height), Size(step * .65f, height), CornerRadius(step / 3))
            }
        }
        Text(stringResource(R.string.preview_peak) + "\n" + (s.spectrum.peakHz.takeIf { it > 0 } ?: "—") + " Hz",
            style = StudioTypography.bodySmall, color = colors.onSurfaceSecondary)
    }
}

@Composable
private fun Overview(s: PreviewState, window: RollWindow?, modifier: Modifier) {
    val score = s.score ?: return
    val colors = StudioTheme.colorScheme
    val label = stringResource(R.string.preview_overview)
    val live by rememberUpdatedState(s)
    val viewport by rememberUpdatedState(window)
    val ink = colors.onSurface
    val shade = colors.background.copy(.78f)
    // Keep the size-dependent paths across playhead and viewport updates.
    val chart = remember(score, ink, shade) {
        Modifier.drawWithCache {
            val dx = size.width / 384
            val dy = size.height / score.rows
            val paths = List(3) { Path() }
            score.overview.forEachIndexed { i, count ->
                if (count > 0) {
                    val y = i / 384 * dy
                    val x = i % 384 * dx
                    paths[min(2, count - 1)].addRect(Rect(x, y, x + dx + .25f, y + max(2f, dy * .8f)))
                }
            }
            val scale = size.width / score.duration
            onDrawBehind {
                val state = live
                paths.forEachIndexed { i, path -> drawPath(path, orange.copy(.56f + .22f * i)) }
                drawRect(shade, size = Size(state.start * scale, size.height))
                drawRect(shade, Offset(state.end * scale, 0f), Size((score.duration - state.end) * scale, size.height))
                viewport?.let {
                    val rect = Size(max(2f, it.span * scale), size.height)
                    drawRect(orange.copy(.12f), Offset(it.left * scale, 0f), rect)
                    drawRect(orange, Offset(it.left * scale, 0f), rect, style = Stroke(1.dp.toPx()))
                }
                drawRect(ink, Offset(state.position * scale, 0f), Size(2.dp.toPx(), size.height))
            }
        }
    }
    Box(modifier.semantics { contentDescription = label }.then(chart))
}
