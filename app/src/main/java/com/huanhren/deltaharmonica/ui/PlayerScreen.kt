package com.huanhren.deltaharmonica.ui

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.data.DocumentTransfer
import com.huanhren.deltaharmonica.input.displaySnapshot
import com.huanhren.deltaharmonica.midi.ScriptConverter
import com.huanhren.deltaharmonica.model.DefaultProfiles
import com.huanhren.deltaharmonica.model.Region
import com.huanhren.deltaharmonica.model.SyncStatus
import com.huanhren.deltaharmonica.overlay.CalibrationOverlayService
import com.huanhren.deltaharmonica.overlay.OverlayGeometry
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun PlayerScreen(
    activity: Activity,
    state: AppUiState,
    model: AppViewModel,
    onLibrary: () -> Unit,
    onCalibrate: () -> Unit,
    onOverlay: () -> Unit,
    onCollapse: () -> Unit = onLibrary,
    startRequested: Boolean = false,
    consumeStartRequest: () -> Boolean = { false },
    overlayGranted: Boolean = Settings.canDrawOverlays(activity),
    onInputSettings: () -> Unit = {},
    isCurrentEntry: () -> Boolean = { true },
) {
    val workspace = model.midiWorkspace
    val progress by rememberControlsProgress()
    val runtime by PlaybackPreparation.runtimeState.collectAsStateWithLifecycle()
    val importState by model.imports.state.collectAsStateWithLifecycle()
    val libraryBusy by model.libraryBusy.collectAsStateWithLifecycle()
    val controls = playbackControls(
        progress,
        PlaybackPreparation.activeRunner != null,
        PlaybackPreparation.cancelPendingStart != null,
    )
    val editable = controls.canStart && !importState.active && !libraryBusy
    val backendUnavailable = model.rootUiAllowed && state.playbackInputUnavailable()
    val canPrepare = editable && model.rootUiAllowed && !state.loading && !backendUnavailable
    val report = workspace.report
    val script = report?.script
    var advanced by rememberSaveable { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf(false) }
    var syncOpen by rememberSaveable { mutableStateOf(false) }
    var startAfterSync by rememberSaveable { mutableStateOf(false) }
    var confirmOpen by rememberSaveable { mutableStateOf(false) }
    var region by rememberSaveable { mutableStateOf<Region?>(null) }
    var semitone by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var calibrated by rememberSaveable { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exportNotice by rememberSaveable(workspace.songId) { mutableIntStateOf(0) }
    var exportFailure by rememberSaveable(workspace.songId) { mutableStateOf<String?>(null) }
    val layout = state.saved
    val scope = rememberCoroutineScope()

    // Keep MidiWorkspace dialog guards synchronized so background track switches cannot race active dialogs.
    DisposableEffect(workspace, syncOpen, confirmOpen) {
        workspace.stateDialog = syncOpen
        workspace.confirmPlayback = confirmOpen
        onDispose {
            workspace.stateDialog = false
            workspace.confirmPlayback = false
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null && script != null) scope.launch {
            exporting = true
            try {
                DocumentTransfer.writeScript(activity.contentResolver, uri, script)
                exportNotice = R.string.player_export_done
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                exportFailure = e.localizedMessage
                exportNotice = R.string.player_export_error
            } finally {
                exporting = false
            }
        }
    }
    fun preflight() {
        if (!Settings.canDrawOverlays(activity)) {
            activity.openOverlayPermission()
            return
        }
        scope.launch {
            if (!currentPlaybackControls().canStart) return@launch
            if (model.startPreflight(layout, true)) {
                calibrated = PlaybackPreparation.controlsConfirmed
                confirmOpen = true
            } else advanced = true
        }
    }
    fun openSync(start: Boolean) {
        region = runtime.pitchRegion
        semitone = runtime.semitoneEnabled
        startAfterSync = start
        syncOpen = true
    }
    fun performMainAction() {
        if (!isCurrentEntry()) return
        when (progress.phase) {
            PlaybackStatus.PLAYING, PlaybackStatus.PAUSED -> PlaybackPreparation.togglePause()
            else -> {
                if (!canPrepare) return
                if (layout == null) onCalibrate()
                else if (!Settings.canDrawOverlays(activity)) activity.openOverlayPermission()
                else if (runtime.syncStatus == SyncStatus.USER_CONFIRMED) preflight()
                else openSync(true)
            }
        }
    }
    LaunchedEffect(startRequested) {
        if (startRequested && consumeStartRequest()) performMainAction()
    }
    val colors = StudioTheme.colorScheme
    val title = currentSongTitle(model)
    val id = workspace.songId ?: workspace.name
    val synced = runtime.syncStatus == SyncStatus.USER_CONFIRMED
    val readyHint = playerReadyHint(state, model.rootUiAllowed, overlayGranted, synced)
    val playerTint = if (script == null) colors.background else lerp(
        colors.background, coverAmbient(id), if (colors.background.luminance() < .2f) .14f else .07f,
    )
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(playerTint, colors.background, colors.background))),
    ) {
        if (script != null && LocalCoverTransition.current?.destinationOrigin == "mini") {
            Box(
                Modifier.coverTransition(id, "player", "container").matchParentSize()
                    .background(colors.surface.copy(alpha = .18f), RoundedCornerShape(12.dp)),
            )
        }
        val modalOverlayOpen = details && script != null ||
            syncOpen ||
            (confirmOpen && progress.phase == PlaybackStatus.CONFIRMING && workspace.dryRun != null)
        Scaffold(
            modifier = Modifier.fillMaxSize().padding(LocalStudioGutters.current)
                .then(if (modalOverlayOpen) Modifier.clearAndSetSemantics {} else Modifier),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    CompositionLocalProvider(LocalDensity provides minimumToolbarDensity(TopAppBarDefaults.SmallTopAppBarCenterHeight)) {
                        SmallTopAppBar(
                            title = stringResource(R.string.nav_player),
                            modifier = Modifier.widthIn(max = 940.dp).fillMaxWidth(),
                            color = Color.Transparent,
                            navigationIcon = {
                                MusicIconButton(
                                    ProductIcon.Back, stringResource(R.string.session_collapse), onCollapse,
                                    Modifier.testTag("player/collapse"), glyphRotation = -90f,
                                )
                            },
                            actions = {
                                if (script != null) MusicIconButton(
                                    ProductIcon.More, stringResource(R.string.player_more_details), { details = true },
                                    Modifier.testTag("player/details"),
                                )
                            },
                            defaultWindowInsetsPadding = false,
                        )
                    }
                }
            },
        ) { padding ->
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(padding).clipToBounds(),
                contentAlignment = Alignment.TopCenter,
            ) {
                val viewportWidth = maxWidth
                val viewportHeight = maxHeight
                Column(
                    Modifier.widthIn(max = 940.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = Spacing.page)
                        .padding(top = Spacing.fine, bottom = Spacing.section),
                    verticalArrangement = Arrangement.spacedBy(Spacing.item),
                ) {
                    if (script == null) {
                        ProductCard {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.item),
                            ) {
                                MusicArtwork("DeltaHarmonica", Modifier.size(80.dp), 14.dp)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                                    Text(stringResource(R.string.player_pick), style = StudioTypography.headlineMedium)
                                    SupportingText(stringResource(R.string.player_pick_detail))
                                }
                            }
                            PrimaryButton(stringResource(R.string.player_open_library), onLibrary)
                        }
                    } else {
                        val wide = viewportWidth >= 580.dp
                        val largeText = LocalDensity.current.fontScale > 1.18f
                        val columnWidth = (viewportWidth * .33f).coerceIn(184.dp, 276.dp)
                        val coverSize = if (wide) {
                            (viewportHeight * if (largeText) .42f else .52f).coerceAtLeast(80.dp).coerceAtMost(columnWidth)
                        } else {
                            ((viewportWidth - Spacing.page * 2) * .72f)
                                .coerceAtMost((viewportHeight * if (largeText) .28f else .38f).coerceAtLeast(88.dp))
                                .coerceIn(80.dp, 288.dp)
                        }
                        val plannedCount = workspace.range.count(script.events.size)
                        val plannedMs = workspace.plannedPlaybackDuration()
                        val noteBadge = pluralStringResource(R.plurals.music_note_count, script.events.size, script.events.size)

                        val heading: @Composable () -> Unit = {
                            PlayerHeading(
                                title = title,
                                id = id,
                                format = workspace.sourceFormat,
                                noteBadge = noteBadge,
                                status = sessionStatus(progress, readyHint),
                                failed = progress.phase == PlaybackStatus.FAILED,
                            )
                        }
                        val syncSummaryStrip: @Composable () -> Unit = {
                            val syncText = if (synced) {
                                stringResource(
                                    R.string.player_sync_ready,
                                    musicRegion(runtime.pitchRegion),
                                    musicSemitone(runtime.semitoneEnabled),
                                )
                            } else {
                                stringResource(R.string.player_sync_needed)
                            }
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surface)
                                    .border(1.dp, colors.outline.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = Spacing.item, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                            ) {
                                StudioBadge(
                                    backendLabel(state.selectedBackend),
                                    accent = !backendUnavailable,
                                    error = backendUnavailable,
                                )
                                Text(
                                    syncText,
                                    Modifier.weight(1f),
                                    style = StudioTypography.bodySmall,
                                    color = if (synced) colors.onSurface else colors.onSurfaceSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                TextAction(onClick = { openSync(false) }, enabled = editable) {
                                    Text(stringResource(R.string.overlay_sync_action))
                                }
                            }
                        }
                        val transport: @Composable ColumnScope.() -> Unit = {
                            ProductCard {
                                NowPlayingTimeline(plannedCount, plannedMs)
                                PlayerTransport(progress.phase, ::performMainAction, controls.canStop, canPrepare)
                                PlayerPlanControls(model, editable)
                                if (backendUnavailable && controls.canStart) {
                                    TextAction(onClick = onInputSettings) { Text(stringResource(R.string.settings_system)) }
                                }
                            }
                        }
                        val quickOptions: @Composable () -> Unit = {
                            ProductCard {
                                SwitchPreference(
                                    workspace.skipSemitone,
                                    model::setSkipSemitone,
                                    stringResource(R.string.player_skip_semitone),
                                    summary = if (largeText && wide) null else stringResource(R.string.player_skip_semitone_summary),
                                    enabled = editable,
                                    modifier = Modifier.heightIn(min = Spacing.touchTarget).testTag("player/skip-semitone"),
                                    insideMargin = PaddingValues(vertical = Spacing.fine),
                                )
                                HorizontalDivider(thickness = 0.5.dp)
                                PlayerMediaVolume(insideMargin = PaddingValues(vertical = Spacing.small))
                                if (model.rootUiAllowed) {
                                    HorizontalDivider(thickness = 0.5.dp)
                                    ArrowPreference(
                                        title = stringResource(R.string.player_open_game_controls),
                                        insideMargin = PaddingValues(vertical = Spacing.small),
                                        onClick = onOverlay,
                                    )
                                }
                            }
                        }

                        if (wide) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.section),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(
                                    Modifier.width(columnWidth),
                                    verticalArrangement = Arrangement.spacedBy(Spacing.item),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    MusicArtwork(id, Modifier.size(coverSize), 16.dp, "player")
                                    syncSummaryStrip()
                                }
                                Column(
                                    Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(Spacing.item),
                                ) {
                                    heading()
                                    transport()
                                    quickOptions()
                                }
                            }
                        } else {
                            Column(
                                Modifier.widthIn(max = 520.dp).fillMaxWidth().align(Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(Spacing.item),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    MusicArtwork(id, Modifier.size(coverSize), 16.dp, "player")
                                }
                                heading()
                                syncSummaryStrip()
                                transport()
                                quickOptions()
                            }
                        }

                        if (exportNotice == R.string.player_export_error) {
                            val reason = exportFailure?.let { musicDiagnostic(it) } ?: stringResource(R.string.music_unknown)
                            SupportingText(stringResource(R.string.player_export_error, reason), error = true)
                        } else if (exportNotice != 0) {
                            SupportingText(stringResource(exportNotice), error = exportNotice == R.string.player_profile_changed)
                        }
                        if (advanced) {
                            TextAction({ advanced = false }) { Text(stringResource(R.string.player_hide_advanced)) }
                            PlaybackDiagnostics(model, progress, editable)
                            SecondaryAction(enabled = editable && !exporting, onClick = {
                                if (ScriptConverter.matchesProfile(script, layout?.profile ?: DefaultProfiles.delta(), layout))
                                    export.launch("harmonica-script.json")
                                else exportNotice = R.string.player_profile_changed
                            }) { Text(stringResource(R.string.player_export)) }
                        }
                    }
                }
            }
        }
    }
    if (details && script != null) ProductSheet(stringResource(R.string.player_more_details), { details = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            val display = displaySnapshot(activity)
            val layoutMessage = when {
                layout?.referenceDisplay == null -> R.string.player_layout_missing
                activity.isInMultiWindowMode -> R.string.player_layout_check_game
                display.supported && OverlayGeometry.compatible(layout, display.size) -> R.string.player_layout_match
                else -> R.string.player_layout_mismatch
            }
            SectionTitle(stringResource(R.string.player_details_status))
            SupportingText(stringResource(layoutMessage))
            SupportingText(
                stringResource(
                    R.string.music_backend_status,
                    backendLabel(state.selectedBackend),
                    musicBackendStatus(state.selectedBackendStatus?.message),
                ),
            )
            SupportingText(stringResource(R.string.player_runtime, musicRegion(runtime.pitchRegion), musicSemitone(runtime.semitoneEnabled)))
            SupportingText(stringResource(R.string.player_skip_semitone_summary))
            Spacer(Modifier.height(Spacing.fine))
            SectionTitle(stringResource(R.string.player_details_actions))
            if (backendUnavailable) {
                ArrowPreference(
                    stringResource(R.string.settings_system),
                    insideMargin = PaddingValues(vertical = Spacing.small),
                    onClick = { details = false; onInputSettings() },
                )
            }
            ArrowPreference(
                stringResource(R.string.overlay_sync),
                enabled = editable,
                insideMargin = PaddingValues(vertical = Spacing.small),
                onClick = { details = false; openSync(false) },
            )
            ArrowPreference(
                stringResource(R.string.calibrate),
                enabled = editable,
                insideMargin = PaddingValues(vertical = Spacing.small),
                onClick = { details = false; onCalibrate() },
            )
            ArrowPreference(
                stringResource(R.string.player_show_advanced),
                insideMargin = PaddingValues(vertical = Spacing.small),
                onClick = { details = false; advanced = true },
            )
        }
    }
    if (syncOpen) ProductDialog(stringResource(R.string.overlay_sync), { syncOpen = false }, stringResource(R.string.action_confirm), {
        if (currentPlaybackControls().canStart && region != null && semitone != null) {
            PlaybackPreparation.runtimeState.value = PlaybackPreparation.runtimeState.value
                .confirmRegion(requireNotNull(region)).confirmSemitone(requireNotNull(semitone))
            syncOpen = false
            if (startAfterSync) preflight()
        }
    }, enabled = editable && region != null && semitone != null) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            SupportingText(stringResource(R.string.player_sync_detail))
            val regions = Region.entries.associateWith { musicRegion(it) }
            val on = musicSemitone(true)
            val off = musicSemitone(false)
            Choices<Region?>(Region.entries, region, { regions[it].orEmpty() }, { region = it })
            Choices<Boolean?>(listOf(false, true), semitone, { if (it == true) on else off }, { semitone = it })
        }
    }
    val plan = workspace.dryRun
    if (confirmOpen && progress.phase == PlaybackStatus.CONFIRMING && plan != null) {
        val close = { confirmOpen = false; model.cancelPreflight() }
        ProductDialog(stringResource(R.string.overlay_confirm), close, stringResource(R.string.player_confirm_prepare), {
            confirmOpen = false
            model.confirmPreflight {
                activity.startService(
                    Intent(activity, CalibrationOverlayService::class.java)
                        .setAction(CalibrationOverlayService.ACTION_START_PLAYBACK),
                )
            }
        }, enabled = calibrated) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                val eventCount = pluralStringResource(R.plurals.music_event_count, plan.events.size, plan.events.size)
                SupportingText(stringResource(R.string.player_confirm_meta, eventCount, musicDuration(plan.estimatedTotalMs)))
                if (plan.skippedSemitoneNotes > 0) {
                    SupportingText(stringResource(R.string.player_skip_semitone_count, plan.skippedSemitoneNotes))
                }
                if (plan.warnings.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 120.dp)) {
                    items(plan.warnings) { SupportingText(musicDiagnostic(it), error = true) }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    Checkbox(ToggleableState(calibrated), { calibrated = !calibrated })
                    SupportingText(stringResource(R.string.player_confirm_calibrated), Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PlayerHeading(
    title: String,
    id: String,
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
            Modifier.coverTransition(id, "player", "title"),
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
private fun PlayerTransport(
    phase: PlaybackStatus,
    onMain: () -> Unit,
    canStop: Boolean,
    canStart: Boolean,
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
        ) {
            PlayerButtonLabel(if (showPause) ProductIcon.Pause else ProductIcon.Play, action)
        }
        Button(
            onClick = { PlaybackPreparation.stopPlayback() },
            modifier = Modifier.weight(1f, fill = true).testTag("player/stop"),
            enabled = canStop,
            minWidth = maxOf(104.dp, Spacing.touchTarget),
            minHeight = target,
            insideMargin = margin,
        ) {
            PlayerButtonLabel(ProductIcon.Stop, R.string.overlay_stop)
        }
    }
}

@Composable
private fun PlayerButtonLabel(icon: ProductIcon, @StringRes label: Int) {
    ProductGlyph(icon, LocalContentColor.current, Modifier.size(18.dp))
    Spacer(Modifier.width(Spacing.small))
    Text(stringResource(label), style = MiuixTheme.textStyles.button)
}

@Composable
internal fun speedOptionLabel(speed: Double): String = when (speed) {
    0.5 -> stringResource(R.string.player_speed_050)
    0.75 -> stringResource(R.string.player_speed_075)
    else -> stringResource(R.string.player_speed, speed.toInt())
}

@Composable
private fun PlayerPlanControls(model: AppViewModel, editable: Boolean) {
    val workspace = model.midiWorkspace
    val rangeLabels = PlaybackRange.entries.map { stringResource(it.rangeLabel()) }
    val speeds = ALL_PLAYBACK_SPEEDS
    val speedLabels = speeds.map { speedOptionLabel(it) }
    val rangeTabWidth = transportTabWidth(rangeLabels)
    val speedTabWidth = transportTabWidth(speedLabels)
    val rangeWidth = rangeTabWidth * rangeLabels.size + Spacing.fine * (rangeLabels.size - 1)
    val speedWidth = speedTabWidth * speedLabels.size + Spacing.fine * (speedLabels.size - 1)
    val rangeControl: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
            SectionTitle(stringResource(R.string.player_range_title))
            TransportChoices(
                PlaybackRange.entries,
                rangeLabels,
                workspace.range,
                { value -> model.changePlan { range = value } },
                editable,
                rangeTabWidth,
            )
        }
    }
    val speedControl: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
            SectionTitle(stringResource(R.string.player_speed_title))
            TransportChoices(
                speeds,
                speedLabels,
                workspace.speed,
                { value -> model.changePlan { speed = value } },
                editable,
                speedTabWidth,
            )
        }
    }
    val largeText = LocalDensity.current.fontScale > 1.18f
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (largeText || maxWidth < rangeWidth + speedWidth + Spacing.item) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                rangeControl(Modifier.fillMaxWidth())
                speedControl(Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.item)) {
                rangeControl(Modifier.weight(rangeWidth.value))
                speedControl(Modifier.weight(speedWidth.value))
            }
        }
    }
}

@Composable
private fun NowPlayingTimeline(planned: Int, plannedMs: Long) {
    val progress by PlaybackPreparation.progress.collectAsStateWithLifecycle()
    PlayerProgress(progress, planned, plannedMs = plannedMs, showStatus = false)
}

@Composable
internal fun PlayerProgress(
    progress: PlaybackProgress,
    planned: Int,
    noteLabel: String? = progress.current,
    plannedMs: Long = 0L,
    @StringRes readyHint: Int? = null,
    showStatus: Boolean = true,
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
        if (PlaybackPreparation.activeInput == PlaybackInput.ACCESSIBILITY &&
            (progress.phase == PlaybackStatus.PAUSING || progress.phase == PlaybackStatus.STOPPING)
        ) {
            SupportingText(stringResource(R.string.player_wait_for_touch_release))
        }
        if (failed && progress.state != "演奏异常") SupportingText(musicDiagnostic(progress.state), error = true, maxLines = 3)
    }
}

internal fun PlaybackRange.rangeLabel() = when (this) {
    PlaybackRange.FIRST_8 -> R.string.player_range_8
    PlaybackRange.FIRST_16 -> R.string.player_range_16
    PlaybackRange.ALL -> R.string.player_range_all
}

@Composable
private fun PlaybackDiagnostics(model: AppViewModel, progress: PlaybackProgress, editable: Boolean) {
    val workspace = model.midiWorkspace
    val report = workspace.report ?: return
    val timings by PlaybackPreparation.timingsFlow.collectAsStateWithLifecycle()
    var page by rememberSaveable(workspace.songId, workspace.dryRun?.events?.size) { mutableIntStateOf(0) }
    ProductCard {
        SectionTitle(stringResource(R.string.player_settings))
        TextAction(onClick = { model.changePlan { speed = .5 } }, enabled = editable) {
            val slow = stringResource(R.string.player_slow)
            Text(if (workspace.speed == .5) stringResource(R.string.music_checked, slow) else slow)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                ToggleableState(!workspace.combinedMode),
                { model.changePlan { combinedMode = !combinedMode } },
                enabled = editable,
            )
            SupportingText(stringResource(R.string.player_separate))
        }
        if (workspace.combinedMode) {
            MillisecondControl(stringResource(R.string.player_control_lead), workspace.combinedLeadMs, 0L..70L, editable) {
                model.changePlan { combinedLeadMs = it }
            }
        }
        MillisecondControl(stringResource(R.string.player_min_touch), workspace.minimumTouchMs, 1L..500L, editable) {
            model.changePlan { minimumTouchMs = it }
        }
    }
    ProductCard {
        SectionTitle(stringResource(R.string.player_script_timing))
        SupportingText(musicDiagnostic(progress.state), error = progress.phase == PlaybackStatus.FAILED)
        val provenance = report.script.provenance
        val unknown = stringResource(R.string.music_unknown)
        val count = provenance?.sourceNoteCount?.let { musicNumber(it) } ?: unknown
        val unmapped = provenance?.unmappedCount?.let { musicNumber(it) } ?: unknown
        SupportingText(stringResource(R.string.player_script_metadata, report.script.schemaVersion, count, unmapped))
        val compatibility = report.compatibility
        SupportingText(stringResource(compatibility.status.label()), error = compatibility.errors.isNotEmpty())
        compatibility.errors.forEach { SupportingText(musicDiagnostic(it), error = true) }
        if (compatibility.unmappedCount > 0) {
            SupportingText(stringResource(R.string.score_unmapped, compatibility.unmappedCount), error = true)
        }
        (report.warnings + workspace.dryRun?.warnings.orEmpty()).distinct().take(100).forEach {
            SupportingText(musicDiagnostic(it), error = true)
        }
        workspace.dryRun?.let { plan ->
            plan.fatalErrors.forEach { SupportingText(musicDiagnostic(it), error = true) }
            SupportingText(stringResource(R.string.player_switch_counts, plan.regionSwitches, plan.semitoneSwitches, plan.extendedNotes))
            val lastPage = ((plan.events.size - 1) / 50).coerceAtLeast(0)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextAction(onClick = { page-- }, enabled = page > 0) { Text(stringResource(R.string.player_prev_page)) }
                Text(stringResource(R.string.player_page_count, page + 1, lastPage + 1))
                TextAction(onClick = { page++ }, enabled = page < lastPage) { Text(stringResource(R.string.player_next_page)) }
            }
            plan.events.drop(page * 50).take(50).forEach { event ->
                SupportingText(
                    stringResource(
                        R.string.player_event_line,
                        event.sourceIndex + 1,
                        event.event.noteKeyId,
                        event.event.startTimeMs,
                        event.predictedStartMs,
                        event.predictedEndMs,
                    ),
                )
                timings[event.sourceIndex]?.let { actual ->
                    SupportingText(
                        stringResource(
                            R.string.player_event_actual,
                            actual.dispatchMs,
                            actual.callbackMs?.let { musicNumber(it) } ?: "—",
                            actual.result,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun MillisecondControl(title: String, value: Long, limits: LongRange, enabled: Boolean, onChange: (Long) -> Unit) {
    QuantityControl(
        title,
        stringResource(R.string.player_ms_control, title, value),
        enabled && value > limits.first,
        enabled && value < limits.last,
        { onChange((value - 10).coerceIn(limits)) },
        { onChange((value + 10).coerceIn(limits)) },
    )
}
