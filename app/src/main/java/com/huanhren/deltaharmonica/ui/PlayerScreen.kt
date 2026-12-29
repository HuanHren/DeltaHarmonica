package com.huanhren.deltaharmonica.ui

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.data.DocumentTransfer
import com.huanhren.deltaharmonica.data.SongLibraryItem
import com.huanhren.deltaharmonica.data.SongSourceType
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
import com.huanhren.deltaharmonica.ui.theme.StudioSwitchPreference

@Composable
fun PlayerScreen(
    activity: Activity,
    state: AppUiState,
    model: AppViewModel,
    onLibrary: () -> Unit,
    onCalibrate: () -> Unit,
    onOverlay: () -> Unit,
    onCollapse: () -> Unit = onLibrary,
    onImport: () -> Unit = onLibrary,
    onOnline: () -> Unit = onLibrary,
    startRequested: Boolean = false,
    consumeStartRequest: () -> Boolean = { false },
    overlayGranted: Boolean = Settings.canDrawOverlays(activity),
    onInputSettings: () -> Unit = {},
    isCurrentEntry: () -> Boolean = { true },
) {
    val workspace = model.midiWorkspace
    val progress by rememberControlsProgress(model.playback)
    val runtime by model.playback.runtimeState.collectAsStateWithLifecycle()
    val importState by model.imports.state.collectAsStateWithLifecycle()
    val libraryBusy by model.libraryBusy.collectAsStateWithLifecycle()
    val controls = playbackControls(
        progress,
        model.playback.activeRunner != null,
        model.playback.cancelPendingStart != null,
    )
    val editable = controls.canStart && !importState.active && !libraryBusy
    val backendUnavailable = model.rootUiAllowed && state.playbackInputUnavailable()
    val canPrepare = editable && model.rootUiAllowed && !state.loading && !backendUnavailable
    val report = workspace.report
    val script = report?.script
    var visual by rememberSaveable(workspace.songId) { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = visual && isCurrentEntry()) { visual = false }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf(false) }
    var volumeOpen by remember { mutableStateOf(false) }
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
    var pendingSyncPreflightTarget by remember { mutableStateOf<Pair<String?, Any?>?>(null) }

    // Keep MidiWorkspace dialog guards synchronized so background track switches cannot race active dialogs.
    DisposableEffect(workspace, syncOpen, pendingSyncPreflightTarget, confirmOpen) {
        workspace.stateDialog = syncOpen || pendingSyncPreflightTarget != null
        workspace.confirmPlayback = confirmOpen
        onDispose {
            workspace.stateDialog = false
            workspace.confirmPlayback = false
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null && script != null && !workspace.protectedSong) scope.launch {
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
            if (!currentPlaybackControls(model.playback).canStart) return@launch
            if (model.startPreflight(layout, true)) {
                calibrated = model.playback.controlsConfirmed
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
            PlaybackStatus.PLAYING, PlaybackStatus.PAUSED -> model.playback.togglePause()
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
    val handoff = LocalPlayerSheetHandoff.current
    val pull = rememberPlayerSheetDrag(SheetGesture.Collapse) { offset ->
        if (isCurrentEntry()) {
            if (visual) visual = false
            else {
                handoff?.collapseOffsetPx = offset
                onCollapse()
            }
        }
    }
    // Closing the roll stays on this route, so no navigation transition takes over the drag.
    LaunchedEffect(visual) { if (!visual) pull.settle() }
    val previewState = workspace.preview.state.collectAsStateWithLifecycle()
    val previewActive by remember(previewState) {
        derivedStateOf(structuralEqualityPolicy()) { previewState.value.mode != PreviewMode.IDLE }
    }
    val previewPlaying by remember(previewState) {
        derivedStateOf { previewState.value.mode == PreviewMode.PLAYING }
    }
    var pendingDetailsAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    DisposableEffect(handoff) {
        onDispose { handoff?.clearCollapse() }
    }
    val glassSheet = effectiveSurfaceEffects().glass && LocalCoverTransition.current?.destinationOrigin == "mini"
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer {
                translationY = pull.offsetPx
                if (glassSheet) {
                    val progress = pull.previewFraction
                    shape = RoundedCornerShape((28f * progress).dp)
                    clip = progress > 0f
                    scaleX = 1f - .04f * progress
                }
            }
            .background(Brush.verticalGradient(listOf(playerTint, colors.background, colors.background)))
            .ambientLight(id.takeIf { script != null }, progress.phase == PlaybackStatus.PLAYING || previewPlaying),
    ) {
        if (script != null && LocalCoverTransition.current?.destinationOrigin == "mini") {
            Box(
                Modifier.coverTransition(id, "player", "container").matchParentSize()
                    .background(colors.surface.copy(alpha = .18f), RoundedCornerShape(if (glassSheet) 28.dp else 12.dp)),
            )
        }
        val standaloneModalOpen = !LocalModalViewportIsolated.current &&
            (LocalModalPresence.current?.hasActiveModal == true || volumeOpen)
        val backgroundIsolation = if (standaloneModalOpen) {
            Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false }
        } else Modifier
        Scaffold(
            modifier = Modifier.fillMaxSize().padding(LocalStudioGutters.current),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Box(
                    Modifier.fillMaxWidth()
                        .then(backgroundIsolation)
                        .testTag("player/drag-handle")
                        .verticalSheetDrag(pull),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    CompositionLocalProvider(LocalDensity provides minimumToolbarDensity(TopAppBarDefaults.SmallTopAppBarCenterHeight)) {
                        SmallTopAppBar(
                            title = stringResource(if (visual) R.string.preview_title else R.string.nav_player),
                            modifier = Modifier.widthIn(max = 940.dp).fillMaxWidth().playerToolbarReveal(),
                            color = Color.Transparent,
                            navigationIcon = {
                                MusicIconButton(
                                    ProductIcon.Back, stringResource(if (visual) R.string.preview_return_player else R.string.session_collapse),
                                    { if (visual) visual = false else onCollapse() },
                                    Modifier.testTag("player/collapse"), glyphRotation = if (visual) 0f else -90f,
                                )
                            },
                            actions = {
                                if (controls.canStop) MusicIconButton(
                                    ProductIcon.Stop, stringResource(R.string.player_stop_performance),
                                    { model.playback.stopPlayback() }, Modifier.testTag("player/emergency-stop"),
                                    foreground = colors.error, background = colors.error.copy(alpha = .10f),
                                ) else if (previewActive) MusicIconButton(
                                    ProductIcon.Stop, stringResource(R.string.preview_stop_audio), workspace.preview::stop,
                                    Modifier.testTag("preview/toolbar-stop"),
                                )
                                if (script != null && !visual) MusicIconButton(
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
                Modifier.fillMaxSize().padding(padding).clipToBounds().then(backgroundIsolation),
                contentAlignment = Alignment.TopCenter,
            ) {
                val viewportWidth = maxWidth
                val navigation = LocalNavigationBarSpace.current
                // Keep the cover size fixed while the scroll viewport gains or loses space.
                val viewportHeight = (maxHeight - navigation.height).coerceAtLeast(0.dp)
                Column(
                    Modifier.widthIn(max = 940.dp).fillMaxWidth().padding(navigation.viewport)
                        .testTag("player/scroll")
                        .verticalScroll(key(visual) { rememberScrollState() }, overscrollEffect = null)
                        .padding(navigation.hidden)
                        .padding(horizontal = Spacing.page)
                        .padding(top = Spacing.fine, bottom = Spacing.section),
                    verticalArrangement = Arrangement.spacedBy(Spacing.item),
                ) {
                    if (script == null) {
                        EmptyPlayerDeck(
                            state = state,
                            model = model,
                            wide = viewportWidth >= 580.dp,
                            editable = editable,
                            backendUnavailable = backendUnavailable,
                            onLibrary = onLibrary,
                            onImport = onImport,
                            onOnline = onOnline,
                            onCalibrate = onCalibrate,
                            onOverlay = onOverlay,
                            onInputSettings = onInputSettings,
                        )
                    } else {
                        if (visual) {
                            VisualPreview(model, title, editable)
                            return@Column
                        }
                        val wide = viewportWidth >= 580.dp
                        val largeText = LocalDensity.current.fontScale > 1.18f
                        val columnWidth = (viewportWidth * .33f).coerceIn(184.dp, 276.dp)
                        val coverSize = if (wide) {
                            (viewportHeight * if (largeText) .42f else .52f).coerceAtLeast(80.dp).coerceAtMost(columnWidth)
                        } else {
                            ((viewportWidth - Spacing.page * 2) * .66f)
                                .coerceAtMost((viewportHeight * if (largeText) .24f else .32f).coerceAtLeast(88.dp))
                                .coerceIn(80.dp, 288.dp)
                        }
                        val plannedCount = workspace.range.count(script.events.size)
                        val plannedMs = workspace.plannedPlaybackDuration()
                        val noteBadge = pluralStringResource(R.plurals.music_note_count, script.events.size, script.events.size)

                        val heading: @Composable () -> Unit = {
                            PlayerHeading(
                                title = title,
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
                            val wrapStatus = wide || largeText || viewportWidth < 360.dp
                            Row(
                                Modifier.fillMaxWidth()
                                    .heightIn(min = Spacing.touchTarget),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                            ) {
                                StudioBadge(
                                    backendLabel(state.selectedBackend),
                                    accent = !backendUnavailable,
                                    error = backendUnavailable,
                                )
                                if (wrapStatus) Spacer(Modifier.weight(1f)) else Text(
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
                            if (wrapStatus) Text(
                                syncText, style = StudioTypography.bodySmall,
                                color = if (synced) colors.onSurface else colors.onSurfaceSecondary,
                            )
                        }
                        val transport: @Composable ColumnScope.() -> Unit = {
                            ProductCard {
                                NowPlayingTimeline(model.playback, plannedCount, plannedMs)
                                PlayerTransport(progress.phase, ::performMainAction, controls.canStop, canPrepare) {
                                    model.playback.stopPlayback()
                                }
                                PlayerPlanControls(model, editable)
                                if (backendUnavailable && controls.canStart) {
                                    TextAction(onClick = onInputSettings) { Text(stringResource(R.string.settings_system)) }
                                }
                            }
                        }
                        val quickOptions: @Composable () -> Unit = {
                            ProductCard {
                                StudioSwitchPreference(
                                    workspace.skipSemitone,
                                    model::setSkipSemitone,
                                    stringResource(R.string.player_skip_semitone),
                                    summary = if (largeText && wide) null else stringResource(R.string.player_skip_semitone_summary),
                                    enabled = editable,
                                    modifier = Modifier.heightIn(min = Spacing.touchTarget).testTag("player/skip-semitone"),
                                    insideMargin = PaddingValues(vertical = Spacing.fine),
                                )
                                HorizontalDivider(thickness = 0.5.dp)
                                PlayerMediaVolume(
                                    insideMargin = PaddingValues(vertical = Spacing.small),
                                    onOpenChange = { volumeOpen = it },
                                )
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
                                    verticalArrangement = Arrangement.spacedBy(if (largeText) Spacing.fine else Spacing.small),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    MusicArtwork(id, Modifier.size(coverSize), 16.dp, "player")
                                    PreviewStrip(workspace.preview, editable) { visual = true }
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
                                PreviewStrip(workspace.preview, editable) { visual = true }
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
                            OctaveSwitch(model, editable)
                            PlaybackDiagnostics(model, progress, editable)
                            if (!workspace.protectedSong) SecondaryAction(enabled = editable && !exporting, onClick = {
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
    val detailsVisible = details && script != null
    ProductSheet(
        stringResource(R.string.player_more_details),
        { details = false },
        show = detailsVisible,
        onDismissFinished = {
            val action = pendingDetailsAction
            pendingDetailsAction = null
            action?.invoke()
        },
    ) {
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
                    musicBackendStatus(state.selectedBackendStatus),
                ),
            )
            SupportingText(stringResource(R.string.player_runtime, musicRegion(runtime.pitchRegion), musicSemitone(runtime.semitoneEnabled)))
            SupportingText(stringResource(R.string.player_skip_semitone_summary))
            Spacer(Modifier.height(Spacing.fine))
            SectionTitle(stringResource(R.string.player_details_actions))
            if (backendUnavailable) {
                ArrowPreference(
                    stringResource(R.string.settings_system),
                    enabled = detailsVisible,
                    insideMargin = PaddingValues(vertical = Spacing.small),
                    onClick = { if (detailsVisible) { details = false; onInputSettings() } },
                )
            }
            ArrowPreference(
                stringResource(R.string.overlay_sync),
                enabled = detailsVisible && editable,
                insideMargin = PaddingValues(vertical = Spacing.small),
                onClick = {
                    if (detailsVisible && editable) {
                        pendingDetailsAction = { openSync(false) }
                        details = false
                    }
                },
            )
            ArrowPreference(
                stringResource(R.string.calibrate),
                enabled = detailsVisible && editable,
                insideMargin = PaddingValues(vertical = Spacing.small),
                onClick = { if (detailsVisible && editable) { details = false; onCalibrate() } },
            )
            ArrowPreference(
                stringResource(R.string.player_show_advanced),
                enabled = detailsVisible,
                insideMargin = PaddingValues(vertical = Spacing.small),
                onClick = { if (detailsVisible) { details = false; advanced = true } },
            )
        }
    }
    ProductDialog(
        stringResource(R.string.overlay_sync),
        {
            pendingSyncPreflightTarget = null
            syncOpen = false
        },
        stringResource(R.string.action_confirm),
        {
            if (currentPlaybackControls(model.playback).canStart && region != null && semitone != null) {
                model.playback.runtimeState.value = model.playback.runtimeState.value
                    .confirmRegion(requireNotNull(region)).confirmSemitone(requireNotNull(semitone))
                pendingSyncPreflightTarget = if (startAfterSync) (workspace.songId to script) else null
                syncOpen = false
            }
        },
        enabled = editable && region != null && semitone != null,
        show = syncOpen,
        onDismissFinished = {
            val expected = pendingSyncPreflightTarget
            pendingSyncPreflightTarget = null
            if (expected != null && expected.first == workspace.songId && expected.second === workspace.report?.script) {
                preflight()
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            SupportingText(stringResource(R.string.player_sync_detail))
            val regions = Region.entries.associateWith { musicRegion(it) }
            val on = musicSemitone(true)
            val off = musicSemitone(false)
            Choices<Region?>(Region.entries, region, { regions[it].orEmpty() }, { if (syncOpen) region = it })
            Choices<Boolean?>(listOf(false, true), semitone, { if (it == true) on else off }, { if (syncOpen) semitone = it })
        }
    }
    val activePlan = workspace.dryRun?.takeIf { confirmOpen && progress.phase == PlaybackStatus.CONFIRMING }
    ModalSlot(activePlan) { plan, show, onDismissFinished ->
        val close = { confirmOpen = false; model.cancelPreflight() }
        ProductDialog(
            stringResource(R.string.overlay_confirm),
            close,
            stringResource(R.string.player_confirm_prepare),
            {
                confirmOpen = false
                model.confirmPreflight {
                    activity.startService(
                        Intent(activity, CalibrationOverlayService::class.java)
                            .setAction(CalibrationOverlayService.ACTION_START_PLAYBACK),
                    )
                }
            },
            enabled = calibrated,
            show = show,
            onDismissFinished = onDismissFinished,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                val eventCount = pluralStringResource(R.plurals.music_event_count, plan.events.size, plan.events.size)
                SupportingText(stringResource(R.string.player_confirm_meta, eventCount, musicDuration(plan.estimatedTotalMs)))
                if (plan.adjustedSemitoneNotes > 0) {
                    SupportingText(stringResource(R.string.player_skip_semitone_count, plan.adjustedSemitoneNotes))
                }
                if (plan.warnings.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 120.dp)) {
                    if (plan.notices.isNotEmpty()) items(plan.notices) { SupportingText(messageText(it), error = true) }
                    else items(plan.warnings) { SupportingText(it, error = true) }
                }
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = Spacing.touchTarget)
                        .clip(RoundedCornerShape(10.dp))
                        .toggleable(
                            value = calibrated,
                            enabled = show,
                            role = Role.Checkbox,
                            onValueChange = { if (show) calibrated = it },
                        )
                        .padding(vertical = Spacing.fine),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    Checkbox(ToggleableState(calibrated), null)
                    SupportingText(stringResource(R.string.player_confirm_calibrated), Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun EmptyPlayerDeck(
    state: AppUiState,
    model: AppViewModel,
    wide: Boolean,
    editable: Boolean,
    backendUnavailable: Boolean,
    onLibrary: () -> Unit,
    onImport: () -> Unit,
    onOnline: () -> Unit,
    onCalibrate: () -> Unit,
    onOverlay: () -> Unit,
    onInputSettings: () -> Unit,
) {
    val songs by model.songs.items.collectAsStateWithLifecycle()
    val problems by model.songs.problems.collectAsStateWithLifecycle()
    val recent = model.preferences?.recent?.collectAsStateWithLifecycle()?.value.orEmpty()
    val quickTracks = remember(songs, problems, recent) {
        val valid = songs.filterNot { it.id in problems }
        val recentFirst = valid.filter { it.id in recent }.sortedByDescending { recent[it.id] }
        (recentFirst + valid).distinctBy(SongLibraryItem::id).take(3)
    }
    val layout = state.saved
    val layoutReady = state.loadError == null && !state.loading && layout != null
    val backendReady = state.selectedBackendStatus?.available == true
    val workspace = model.midiWorkspace

    val pickCard: @Composable () -> Unit = {
        ProductCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.item),
            ) {
                MusicArtwork("DeltaHarmonica", Modifier.size(54.dp), 13.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.player_pick), style = StudioTypography.titleLarge)
                    SupportingText(stringResource(R.string.player_pick_detail), maxLines = 2)
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                PrimaryButton(
                    stringResource(R.string.player_open_library),
                    onLibrary,
                    Modifier.testTag("player/open-library"),
                )
                SecondaryAction(onImport, Modifier.testTag("player/import")) {
                    Text(stringResource(R.string.library_import_track))
                }
                SecondaryAction(onOnline, Modifier.testTag("player/online")) {
                    Text(stringResource(R.string.online_library_title))
                }
            }
            workspace.message?.let { problem ->
                SupportingText(messageText(problem), error = true)
            }
        }
    }

    val quickTracksCard: (@Composable () -> Unit)? = if (quickTracks.isEmpty()) null else {
        {
            ProductCard {
                SectionTitle(stringResource(if (recent.isNotEmpty()) R.string.studio_recent else R.string.nav_library))
                quickTracks.forEachIndexed { index, item ->
                    if (index > 0) {
                        HorizontalDivider(thickness = with(LocalDensity.current) { 1.toDp() })
                    }
                    val rowInteraction = remember { MutableInteractionSource() }
                    val rowShape = RoundedCornerShape(10.dp)
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = Spacing.touchTarget)
                            .hyperPress(rowInteraction, enabled = editable, pressedScale = 0.98f)
                            .clip(rowShape)
                            .clickable(
                                interactionSource = rowInteraction,
                                indication = LocalIndication.current,
                                enabled = editable,
                                role = Role.Button,
                                onClick = {
                                    model.activateSong(item.id) { failure ->
                                        if (failure != null) workspace.message = failure
                                    }
                                },
                            )
                            .padding(horizontal = Spacing.fine, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.item),
                    ) {
                        MusicArtwork(item.id, Modifier.size(38.dp), 10.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                item.displayTitle(),
                                style = StudioTypography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val format = stringResource(
                                when (item.sourceType) {
                                    SongSourceType.MIDI -> R.string.library_source_midi
                                    SongSourceType.JSON -> R.string.library_source_json
                                    SongSourceType.ONLINE_DFHS -> R.string.online_source_downloaded
                                    SongSourceType.LOCAL_DFHS -> R.string.library_source_dfhs
                                },
                            )
                            val notes = pluralStringResource(R.plurals.music_note_count, item.eventCount, item.eventCount)
                            Text(
                                "$format · ${stringResource(R.string.library_track_meta, musicDuration(item.durationMs), notes)}",
                                style = StudioTypography.bodySmall,
                                color = StudioTheme.colorScheme.onSurfaceSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ProductGlyph(ProductIcon.Play, StudioTheme.colorScheme.primary, Modifier.size(18.dp))
                    }
                }
            }
        }
    }

    val readinessCard: @Composable () -> Unit = {
        val calibrateLabel = stringResource(if (state.loadError == null) R.string.calibrate else R.string.retry_read)
        val calibrateAction = if (state.loadError == null) onCalibrate else model::load
        val calibrateEnabled = editable && !state.loading && !state.saving
        ProductCard {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SectionTitle(stringResource(R.string.studio_setup))
                StudioBadge(
                    stringResource(if (layoutReady) R.string.studio_readiness_ready else R.string.studio_readiness_attention),
                    accent = layoutReady,
                    error = state.loadError != null,
                )
                StudioBadge(
                    selectedBackendLabel(state, model.rootUiAllowed),
                    accent = backendReady,
                    error = backendUnavailable,
                )
            }
            SupportingText(
                state.loadError?.let { messageText(it) } ?: when {
                    state.loading -> stringResource(R.string.layout_loading)
                    layout == null -> stringResource(R.string.layout_missing)
                    else -> stringResource(R.string.layout_ready, layout.targets.size)
                },
                error = state.loadError != null,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                if (!layoutReady) {
                    PrimaryButton(
                        calibrateLabel,
                        calibrateAction,
                        enabled = calibrateEnabled,
                    )
                } else {
                    SecondaryAction(onClick = calibrateAction, enabled = calibrateEnabled) {
                        Text(calibrateLabel)
                    }
                }
                if (backendUnavailable) {
                    SecondaryAction(onClick = onInputSettings) {
                        Text(stringResource(R.string.settings_system))
                    }
                }
                if (model.rootUiAllowed) {
                    SecondaryAction(onClick = onOverlay) {
                        Text(stringResource(R.string.player_open_game_controls))
                    }
                }
            }
        }
    }

    if (wide) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.item),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.item)) {
                pickCard()
                if (quickTracksCard != null) readinessCard()
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.item)) {
                if (quickTracksCard != null) quickTracksCard() else readinessCard()
            }
        }
    } else {
        Column(
            Modifier.widthIn(max = 540.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.item),
        ) {
            pickCard()
            quickTracksCard?.invoke()
            readinessCard()
        }
    }
}

@Composable
private fun PlayerPlanControls(model: AppViewModel, editable: Boolean) {
    val workspace = model.midiWorkspace
    val rangeLabels = PlaybackRange.entries.map { stringResource(it.rangeLabel()) }
    val rangeTabWidth = transportTabWidth(rangeLabels)
    val rangeWidth = rangeTabWidth * rangeLabels.size + Spacing.fine * (rangeLabels.size - 1)
    val speedWidth = 232.dp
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
        PlaybackSpeedSlider(stringResource(R.string.player_speed_title), workspace.speed, editable,
            modifier.testTag("player/speed")) { value -> model.changePlan { speed = value } }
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
private fun NowPlayingTimeline(playback: PlaybackSessionManager, planned: Int, plannedMs: Long) {
    val progress by playback.progress.collectAsStateWithLifecycle()
    PlayerProgress(progress, planned, plannedMs = plannedMs, showStatus = false, activeInput = playback.activeInput)
}

internal fun PlaybackRange.rangeLabel() = when (this) {
    PlaybackRange.FIRST_8 -> R.string.player_range_8
    PlaybackRange.FIRST_16 -> R.string.player_range_16
    PlaybackRange.ALL -> R.string.player_range_all
}
