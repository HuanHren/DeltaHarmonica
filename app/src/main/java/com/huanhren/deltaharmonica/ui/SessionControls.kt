package com.huanhren.deltaharmonica.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.playback.PreviewMode
import com.huanhren.deltaharmonica.playback.PlaybackPreparation
import com.huanhren.deltaharmonica.playback.PlaybackProgress
import com.huanhren.deltaharmonica.playback.PlaybackSpeed
import com.huanhren.deltaharmonica.playback.PlaybackStatus
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun transportTabWidth(labels: List<String>): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = MiuixTheme.textStyles.body1.copy(fontWeight = FontWeight.Bold)
    val textWidth = remember(labels, measurer, density, style) {
        labels.maxOf { measurer.measure(it, style = style, maxLines = 1, softWrap = false).size.width }
    }
    // RC04 TabRow adds 12dp on both sides of each label.
    return maxOf(Spacing.touchTarget, with(density) { textWidth.toDp() } + Spacing.section)
}

@Composable
internal fun <T> TransportChoices(
    options: List<T>, labels: List<String>, selected: T, onSelect: (T) -> Unit, enabled: Boolean, tabWidth: Dp,
) {
    val colors = StudioTheme.colorScheme
    if (enabled) {
        TabRow(
            tabs = labels,
            selectedTabIndex = options.indexOf(selected).coerceAtLeast(0),
            onTabSelected = { onSelect(options[it]) },
            modifier = Modifier.fillMaxWidth(),
            colors = TabRowDefaults.tabRowColors(
                backgroundColor = colors.background,
                contentColor = colors.onSurfaceSecondary,
                selectedBackgroundColor = colors.primaryContainer,
                selectedContentColor = colors.onPrimaryContainer,
            ),
            minWidth = tabWidth,
            maxWidth = maxOf(tabWidth, TabRowDefaults.TabRowMaxWidth),
            height = Spacing.touchTarget,
            itemSpacing = Spacing.fine,
            indication = LocalIndication.current,
        )
        return
    }
    FlowRow(
        Modifier.selectableGroup().background(colors.secondaryContainer.copy(alpha = .58f), RoundedCornerShape(14.dp)),
    ) {
        options.forEachIndexed { index, option ->
            val active = selected == option
            val tint = if (active) colors.onSurfaceSecondary else colors.disabledOnSurface
            Box(
                Modifier.sizeIn(minWidth = tabWidth, minHeight = Spacing.touchTarget)
                    .clip(RoundedCornerShape(12.dp))
                    .selectable(active, enabled = false, role = Role.RadioButton) { onSelect(option) }
                    .padding(horizontal = 3.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(labels[index], modifier = Modifier.defaultMinSize(minWidth = 34.dp)
                    .background(if (active) colors.primaryContainer else Color.Transparent, RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                    color = tint, style = StudioTypography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    textAlign = TextAlign.Center,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
internal fun rememberControlsProgress(playback: com.huanhren.deltaharmonica.playback.PlaybackSessionManager = PlaybackPreparation): State<PlaybackProgress> {
    val progress = playback.progress.collectAsStateWithLifecycle()
    return remember(progress) { derivedStateOf(structuralEqualityPolicy()) { progress.value.forControls() } }
}

private fun PlaybackProgress.forControls() = copy(
    elapsedMs = 0L,
    completed = if (phase == PlaybackStatus.FAILED) completed else 0,
    current = null,
)

@StringRes
internal fun sessionStatus(progress: PlaybackProgress, @StringRes readyHint: Int? = null): Int = when (progress.phase) {
    PlaybackStatus.READY -> readyHint ?: R.string.player_phase_ready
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

@StringRes
internal fun playerReadyHint(
    state: AppUiState,
    allowed: Boolean,
    overlayGranted: Boolean,
    synced: Boolean,
): Int? = when {
    !allowed -> R.string.player_preview_session
    state.loading -> R.string.layout_loading
    state.playbackInputUnavailable() -> R.string.player_input_unavailable
    state.saved == null -> R.string.player_not_calibrated
    !overlayGranted -> R.string.player_error_overlay_permission
    !synced -> R.string.player_error_sync
    else -> null
}

// Preferred Root can verify a previous authorization on demand during the existing preflight.
internal fun AppUiState.playbackInputUnavailable(): Boolean =
    selectedBackend != "Root" && selectedBackendStatus?.available == false

internal fun MidiWorkspace.plannedPlaybackDuration(): Long {
    val script = report?.script ?: return 0L
    val event = script.events.getOrNull(range.count(script.events.size) - 1) ?: return 0L
    return dryRun?.estimatedTotalMs ?:
        PlaybackSpeed.scale(event.startTimeMs + event.durationMs - script.events.first().startTimeMs, PlaybackSpeed.step(speed))
}

internal fun PlaybackProgress.timelineDuration(plannedMs: Long): Long =
    durationMs.takeIf { it > 0 } ?: plannedMs

internal fun PlaybackProgress.timelineElapsed(duration: Long): Long =
    if (phase == PlaybackStatus.COMPLETED && !stopped && total > 0) duration else elapsedMs.coerceIn(0L, duration)

@Composable
internal fun spokenTimeline(elapsed: Long, duration: Long): String =
    stringResource(R.string.player_spoken_progress, musicDuration(elapsed), musicDuration(duration))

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
    shape: Shape = RoundedCornerShape(if (extent > 56.dp) 24.dp else 14.dp),
    glyphRotation: Float = 0f,
) {
    val reduced = !studioMotionEnabled()
    val interaction = remember { MutableInteractionSource() }
    val ink = if (enabled) foreground else StudioTheme.colorScheme.disabledOnSurface
    val fill = if (enabled) background else background.copy(alpha = background.alpha * .12f)
    Box(
        modifier.size(maxOf(extent, Spacing.touchTarget))
            .semantics { contentDescription = description }
            .hyperPress(interaction, enabled = enabled, pressedScale = 0.92f)
            .clip(shape)
            .background(fill)
            .clickable(
                interactionSource = interaction,
                indication = studioPressIndication(ink),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (animateGlyph && (icon == ProductIcon.Play || icon == ProductIcon.Pause)) {
            PlayPauseGlyph(icon == ProductIcon.Pause, reduced, ink, Modifier.size(glyphSize))
        } else {
            ProductGlyph(icon, ink, Modifier.size(glyphSize).graphicsLayer { rotationZ = glyphRotation })
        }
    }
}

private val playLeft = floatArrayOf(.28f, .19f, .49f, .323f, .49f, .677f, .28f, .81f)
private val playRight = floatArrayOf(.49f, .323f, .77f, .50f, .77f, .50f, .49f, .677f)
private val pauseLeft = floatArrayOf(.26f, .19f, .42f, .19f, .42f, .81f, .26f, .81f)
private val pauseRight = floatArrayOf(.58f, .19f, .74f, .19f, .74f, .81f, .58f, .81f)

@Composable
private fun PlayPauseGlyph(pausedGlyph: Boolean, reducedMotion: Boolean, ink: Color, modifier: Modifier) {
    val morph = animateFloatAsState(
        targetValue = if (pausedGlyph) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else MusicMotion.transportMorphSpring(),
        label = "play pause shape",
    )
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
    LinearProgressIndicator(progress = { fraction }, modifier = modifier, height = thickness)
}

@Composable
internal fun MiniPlayer(
    workspace: MidiWorkspace,
    onOpen: (start: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    allowStart: Boolean = true,
    title: String = workspace.name,
    @StringRes readyHint: Int? = null,
    isActiveRoute: Boolean = true,
    backdrop: Backdrop? = null,
) {
    val id = workspace.songId ?: return
    if (workspace.report == null) return
    val colors = StudioTheme.colorScheme
    val progress by rememberControlsProgress()
    val controls = playbackControls(progress, PlaybackPreparation.activeRunner != null, PlaybackPreparation.cancelPendingStart != null)
    val previewState = workspace.preview.state.collectAsStateWithLifecycle()
    val mode by remember(previewState) { derivedStateOf { previewState.value.mode } }
    val previewing = mode != PreviewMode.IDLE && controls.canStart
    val active = progress.phase == PlaybackStatus.PLAYING || progress.phase == PlaybackStatus.PAUSING || previewing && mode == PreviewMode.PLAYING
    val paused = progress.phase == PlaybackStatus.PAUSED || previewing && mode == PreviewMode.PAUSED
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
    val expand = stringResource(R.string.session_expand)
    val compactViewport = rememberViewportHeightDp() < 440.dp
    val handoff = LocalPlayerSheetHandoff.current
    val openInteraction = remember { MutableInteractionSource() }
    val lift = rememberPlayerSheetDrag(SheetGesture.Expand) { offset ->
        if (isActiveRoute) {
            handoff?.expandLiftPx = offset
            onOpen(false)
        }
    }
    LaunchedEffect(isActiveRoute) {
        if (isActiveRoute) lift.reset()
    }
    val glass = backdrop != null && effectiveSurfaceEffects().glass
    val fraction = if (glass) lift.previewFraction else 0f
    val shape = RoundedCornerShape((18f + 10f * fraction).dp)
    val panel = lerp(colors.surface, coverAmbient(id), if (colors.surface.luminance() < .2f) .14f else .08f)
    val rim = if (active || paused) colors.primary.copy(alpha = .45f) else colors.outline.copy(alpha = .32f)
    Box(
        modifier.padding(
            horizontal = Spacing.page,
            vertical = if (compactViewport) 2.dp else Spacing.fine,
        ).hyperPress(openInteraction, pressedScale = 0.982f)
            .graphicsLayer {
                translationY = lift.offsetPx
                scaleX = 1f + .018f * fraction
                scaleY = 1f + .045f * fraction
            }
            .testTag("mini/player"),
    ) {
        Box(
            Modifier.coverTransition(id, "mini", "container").matchParentSize()
                .then(if (glass) Modifier.studioSurface(shape, backdrop, panel) else Modifier.background(panel, shape))
                .clip(shape)
                .drawBehind {
                    if (!glass || size.minDimension <= 0f) return@drawBehind
                    val spot = Offset(size.width * (.18f + fraction * .64f), size.height * (1f - fraction))
                    drawRect(Brush.radialGradient(
                        listOf(Color.White.copy(alpha = .06f + .13f * fraction), Color.Transparent),
                        center = spot, radius = size.width * .52f,
                    ))
                }
                .border(1.dp, rim, shape),
        )
        Row(
            Modifier.fillMaxWidth().padding(end = Spacing.fine),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).heightIn(min = Spacing.touchTarget).testTag("mini/open")
                    .clip(shape)
                    .verticalSheetDrag(lift)
                    .clickable(
                        interactionSource = openInteraction,
                        indication = studioPressIndication(),
                        role = Role.Button,
                        onClickLabel = expand,
                    ) {
                        handoff?.clearExpand()
                        onOpen(false)
                    }
                    .padding(horizontal = Spacing.item, vertical = if (compactViewport) 4.dp else 7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.item),
                ) {
                    MusicArtwork(id, Modifier.size(if (compactViewport) 34.dp else 40.dp), 10.dp, "mini")
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            title,
                            style = StudioTypography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.onSurface,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stringResource(if (previewing) {
                                if (paused) R.string.preview_paused else R.string.preview_active
                            } else sessionStatus(progress, readyHint)), style = StudioTypography.bodySmall,
                            color = when {
                                progress.phase == PlaybackStatus.FAILED -> colors.error
                                active -> colors.primary
                                else -> colors.onSurfaceSecondary
                            },
                            maxLines = if (compactViewport) 1 else 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                MiniTimeline(workspace, Modifier.fillMaxWidth().testTag("mini/progress"))
            }
            MusicIconButton(
                glyph, stringResource(actionLabel), {
                    when {
                        previewing -> workspace.preview.toggle()
                        canCancel -> PlaybackPreparation.stopPlayback()
                        active || paused -> PlaybackPreparation.togglePause()
                        else -> onOpen(true)
                    }
                },
                Modifier.testTag("mini/control"),
                enabled = previewing || paused || canCancel || progress.phase == PlaybackStatus.PLAYING || controls.canStart && allowStart,
                background = if (active || paused) colors.primaryContainer else Color.Transparent,
                foreground = colors.primary, animateGlyph = true, shape = CircleShape,
            )
            if (previewing || controls.canStop && !canCancel) {
                MusicIconButton(
                    ProductIcon.Stop, stringResource(R.string.overlay_stop), { if (previewing) workspace.preview.stop() else PlaybackPreparation.stopPlayback() },
                    Modifier.testTag("mini/stop"), foreground = colors.onSurfaceSecondary, shape = CircleShape,
                )
            }
        }
    }
}

@Composable
private fun MiniTimeline(workspace: MidiWorkspace, modifier: Modifier = Modifier) {
    val progress by PlaybackPreparation.progress.collectAsStateWithLifecycle()
    val sample by workspace.preview.state.collectAsStateWithLifecycle()
    if (sample.mode != PreviewMode.IDLE && sample.end > sample.start) {
        val summary = spokenTimeline(sample.position, sample.end)
        SessionProgressLine(((sample.position - sample.start).toFloat() / (sample.end - sample.start)).coerceIn(0f, 1f),
            modifier.semantics { stateDescription = summary }, thickness = 2.dp)
        return
    }
    val duration = progress.timelineDuration(workspace.plannedPlaybackDuration())
    val summary = spokenTimeline(progress.timelineElapsed(duration), duration)
    SessionProgressLine(
        sessionFraction(progress),
        modifier.semantics(mergeDescendants = true) { stateDescription = summary },
        thickness = 2.dp,
    )
}
