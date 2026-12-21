package com.huanhren.deltaharmonica.ui

import android.animation.ValueAnimator
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.data.SongLibraryItem
import com.huanhren.deltaharmonica.data.SongSourceType
import com.huanhren.deltaharmonica.playback.PlaybackStatus
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
fun HomeScreen(
    state: AppUiState,
    model: AppViewModel,
    onCalibrate: () -> Unit,
    onLibrary: () -> Unit,
    onPlayer: () -> Unit,
    onSettings: () -> Unit,
    onImport: () -> Unit,
    onOverlay: () -> Unit,
    onOnline: () -> Unit = onLibrary,
) {
    val songs by model.songs.items.collectAsStateWithLifecycle()
    val loading by model.libraryLoading.collectAsStateWithLifecycle()
    val error by model.libraryError.collectAsStateWithLifecycle()
    val recent = model.preferences?.recent?.collectAsStateWithLifecycle()?.value.orEmpty()
    val problems by model.songs.problems.collectAsStateWithLifecycle()
    val available = remember(songs, problems) { songs.filterNot { it.id in problems } }
    val history = remember(available, recent) {
        available.filter { it.id in recent }.sortedByDescending { recent[it.id] }.take(6)
    }
    val progress by rememberControlsProgress()
    val workspace = model.midiWorkspace
    val appearance = LocalAppearance.current
    val arrangement = appearance.layout
    val current = workspace.report != null
    val featured = if (current) songs.firstOrNull { it.id == workspace.songId } else history.firstOrNull() ?: available.firstOrNull()
    val firstUse = !current && songs.isEmpty() && problems.isEmpty() && error == null && !loading
    val entryLabel = if (firstUse) R.string.studio_local_tab else R.string.online_library_title
    val entryAction = if (firstUse) onLibrary else onOnline
    val entryIcon = if (firstUse) ProductIcon.Library else ProductIcon.Wave
    val featuredTitle = if (current) currentSongTitle(model) else featured?.displayTitle()
    val wide = rememberViewportWidthDp() >= 620.dp
    val openSong: (SongLibraryItem) -> Unit = { item ->
        model.activateSong(item.id) { problem ->
            if (problem == null) onPlayer() else workspace.message = problem
        }
    }

    Page(
        title = stringResource(R.string.nav_home),
        maxContentWidth = 880.dp,
    ) {
        if (current || featured != null || (!loading && error == null)) HomeStageCard(
            title = featuredTitle ?: stringResource(if (firstUse) R.string.studio_empty_song else R.string.nav_library),
            firstUse = firstUse,
            played = history.isNotEmpty(),
            coverId = workspace.songId.takeIf { current } ?: featured?.id,
            item = featured,
            selected = current || featured != null,
            current = current,
            playing = current && progress.phase == PlaybackStatus.PLAYING,
            sourceFormat = workspace.sourceFormat.takeIf { current && it.isNotBlank() },
            status = if (current && progress.phase != PlaybackStatus.READY) stringResource(sessionStatus(progress)) else null,
            showOverlayAction = model.rootUiAllowed,
            onOverlay = onOverlay,
            onOpen = when {
                current -> onPlayer
                featured != null -> { { openSong(featured) } }
                firstUse -> onOnline
                else -> onLibrary
            },
        )

        if (loading) {
            ProductCard {
                SupportingText(stringResource(R.string.studio_library_wait))
                if (!appearance.reducedEffects && ValueAnimator.areAnimatorsEnabled()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        error?.let {
            StatusCard(stringResource(R.string.studio_error_library), messageText(it), error = true) {
                PrimaryButton(stringResource(R.string.retry), model::refreshLibrary)
            }
        }
        workspace.message?.let { problem ->
            StatusCard(stringResource(R.string.nav_player), messageText(problem))
        }

        Column(
            Modifier.fillMaxWidth().testTag("home/layout/${arrangement.name}"),
            verticalArrangement = Arrangement.spacedBy(Spacing.item),
        ) {
            if (arrangement == HomeLayout.GRID) {
                val calibrateTileLabel = if (state.loadError == null) R.string.calibrate else R.string.retry_read
                val calibrateTileAction = if (state.loadError == null) onCalibrate else model::load
                val calibrateTileEnabled = !state.loading && !state.saving
                data class GridTile(val icon: ProductIcon, val label: Int, val enabled: Boolean = true, val action: () -> Unit)
                val actions = listOf(
                    GridTile(entryIcon, entryLabel, action = entryAction),
                    GridTile(ProductIcon.Add, R.string.library_import_track, action = onImport),
                    GridTile(ProductIcon.Calibration, calibrateTileLabel, enabled = calibrateTileEnabled, action = calibrateTileAction),
                    GridTile(ProductIcon.Settings, R.string.performance_settings, action = onSettings),
                )
                val columns = if (wide) 4 else 2
                actions.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        row.forEach { tile ->
                            StudioActionTile(
                                icon = tile.icon,
                                title = stringResource(tile.label),
                                subtitle = when (tile.icon) {
                                    ProductIcon.Calibration -> settingsCalibrationStatus(state)
                                    ProductIcon.Settings -> if (model.rootUiAllowed) selectedBackendLabel(state, true)
                                        else stringResource(R.string.setup_preview)
                                    else -> null
                                },
                                accent = tile.label == R.string.online_library_title,
                                compact = true,
                                enabled = tile.enabled,
                                modifier = Modifier.weight(1f)
                                    .then(if (tile.label == R.string.library_import_track) Modifier.testTag("home/import") else Modifier),
                                onClick = tile.action,
                            )
                        }
                        repeat(columns - row.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            } else if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    StudioActionTile(
                        icon = entryIcon,
                        title = stringResource(entryLabel),
                        subtitle = if (firstUse) null else stringResource(R.string.home_download_hint),
                        modifier = Modifier.weight(1f).testTag(if (firstUse) "home/local" else "home/online"),
                        onClick = entryAction,
                    )
                    StudioActionTile(
                        icon = ProductIcon.Add,
                        title = stringResource(R.string.library_import_track),
                        subtitle = stringResource(R.string.home_import_hint),
                        modifier = Modifier.weight(1f).testTag("home/import"),
                        onClick = onImport,
                    )
                }
            } else {
                PreferenceGroup {
                    HomeAction(
                        entryIcon, stringResource(entryLabel),
                        if (firstUse) null else stringResource(R.string.home_download_hint),
                        Modifier.testTag(if (firstUse) "home/local" else "home/online"), onClick = entryAction,
                    )
                    PreferenceRule(Modifier.padding(horizontal = Spacing.card))
                    HomeAction(
                        ProductIcon.Add, stringResource(R.string.library_import_track),
                        stringResource(R.string.home_import_hint), Modifier.testTag("home/import"), onClick = onImport,
                    )
                }
            }

            val visibleTracks = remember(available, history, arrangement, featured) {
                val tracks = if (arrangement == HomeLayout.LIST) history.asSequence() + available.asSequence()
                    else history.asSequence()
                tracks.filterNot { it.id == featured?.id }.distinctBy { it.id }
                    .take(if (arrangement == HomeLayout.LIST) 6 else 4).toList()
            }
            if (visibleTracks.isNotEmpty()) {
                SectionTitle(stringResource(if (arrangement == HomeLayout.LIST) R.string.nav_library else R.string.studio_recent))
                ProductCard {
                    visibleTracks.forEachIndexed { index, song ->
                        if (index > 0) {
                            HorizontalDivider(thickness = with(LocalDensity.current) { 1.toDp() })
                        }
                        HomeTrack(song) { openSong(song) }
                    }
                }
            }
        }

        if (arrangement != HomeLayout.GRID) HomeReadinessSection(
            state = state,
            rootUiAllowed = model.rootUiAllowed,
            onCalibrate = onCalibrate,
            onRetryLoad = model::load,
            onSettings = onSettings,
        )
    }
}

@Composable
private fun HomeStageCard(
    title: String,
    firstUse: Boolean,
    played: Boolean,
    coverId: String?,
    item: SongLibraryItem?,
    selected: Boolean,
    current: Boolean,
    playing: Boolean,
    sourceFormat: String?,
    status: String?,
    showOverlayAction: Boolean,
    onOverlay: () -> Unit,
    onOpen: () -> Unit,
) {
    val colors = StudioTheme.colorScheme
    val seedKey = coverId ?: title.ifBlank { "DeltaHarmonica" }
    val tinted = lerp(
        colors.surface,
        coverAmbient(seedKey),
        if (colors.surface.luminance() < 0.2f) 0.16f else 0.08f,
    )
    val shape = ShapeTokens.card
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(tinted, shape)
            .ambientLight(coverId, playing)
            .padding(Spacing.card),
        verticalArrangement = Arrangement.spacedBy(Spacing.item),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.item),
        ) {
            MusicArtwork(seedKey, Modifier.size(72.dp), 14.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                if (selected) {
                    val label = stringResource(when {
                        current -> R.string.studio_current_song
                        played -> R.string.studio_last_played
                        else -> R.string.home_latest_added
                    })
                    val format = sourceFormat ?: item?.let { homeSourceBadge(it.sourceType) }
                    Text(
                        listOfNotNull(label, format).joinToString(" · "),
                        style = StudioTypography.labelLarge,
                        color = colors.onSurfaceSecondary,
                    )
                }
                Text(
                    title.ifBlank { stringResource(R.string.studio_empty_song) },
                    style = StudioTypography.headlineMedium,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                when {
                    status != null -> SupportingText(status, maxLines = 2)
                    item != null -> {
                        val notes = pluralStringResource(R.plurals.music_note_count, item.eventCount, item.eventCount)
                        SupportingText(stringResource(R.string.library_track_meta, musicDuration(item.durationMs), notes))
                    }
                    firstUse -> SupportingText(stringResource(R.string.home_preview_hint))
                    !selected -> SupportingText(stringResource(R.string.library_record_error), error = true)
                    else -> Unit
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            val primaryLabel = when {
                selected -> R.string.home_open_player
                firstUse -> R.string.online_library_title
                else -> R.string.open_library
            }
            PrimaryButton(stringResource(primaryLabel), onOpen, Modifier.testTag("home/play"))
            if (showOverlayAction) {
                SecondaryAction(onOverlay) { Text(stringResource(R.string.open_overlay)) }
            }
        }
    }
}

@Composable
private fun homeSourceBadge(type: SongSourceType): String = stringResource(
    when (type) {
        SongSourceType.MIDI -> R.string.library_source_midi
        SongSourceType.JSON -> R.string.library_source_json
        SongSourceType.ONLINE_DFHS -> R.string.online_source_downloaded
        SongSourceType.LOCAL_DFHS -> R.string.library_source_dfhs
    },
)

@Composable
private fun HomeTrack(item: SongLibraryItem, onOpen: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = maxOf(54.dp, Spacing.touchTarget))
            .hyperPress(interaction, pressedScale = 0.98f)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onOpen,
            )
            .padding(horizontal = Spacing.fine, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.item),
    ) {
        MusicArtwork(item.id, Modifier.size(42.dp), 11.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                item.displayTitle(),
                style = StudioTypography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                homeSourceBadge(item.sourceType),
                style = StudioTypography.bodySmall,
                color = StudioTheme.colorScheme.onSurfaceSecondary,
                maxLines = 1,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(musicDuration(item.durationMs), style = StudioTypography.value, textAlign = TextAlign.End)
            Text(
                pluralStringResource(R.plurals.music_note_count, item.eventCount, item.eventCount),
                style = StudioTypography.value,
                color = StudioTheme.colorScheme.onSurfaceSecondary,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
private fun HomeReadinessSection(
    state: AppUiState,
    rootUiAllowed: Boolean,
    onCalibrate: () -> Unit,
    onRetryLoad: () -> Unit,
    onSettings: () -> Unit,
) {
    val backend = if (!rootUiAllowed) stringResource(R.string.setup_preview) else if (state.selectedBackend == "Root") {
        state.selectedBackendStatus?.let { backendSummary("Root", it) }
    } else accessibilityStatus(state)
    PreferenceGroup(R.string.studio_setup) {
        HomeAction(
            ProductIcon.Calibration,
            stringResource(if (state.loadError == null) R.string.calibration_manage else R.string.retry_read),
            state.loadError?.let { messageText(it) } ?: settingsCalibrationStatus(state),
            enabled = !state.loading && !state.saving,
            onClick = if (state.loadError == null) onCalibrate else onRetryLoad,
        )
        PreferenceRule(Modifier.padding(horizontal = Spacing.card))
        HomeAction(ProductIcon.Settings, stringResource(R.string.nav_settings), backend, onClick = onSettings)
    }
}

@Composable
private fun HomeAction(
    icon: ProductIcon,
    title: String,
    summary: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    ArrowPreference(
        title = title,
        summary = summary,
        startAction = { ProductGlyph(icon, StudioTheme.colorScheme.primary) },
        modifier = modifier.heightIn(min = Spacing.touchTarget),
        enabled = enabled,
        insideMargin = PaddingValues(horizontal = Spacing.card, vertical = Spacing.item),
        onClick = onClick,
    )
}
