package com.huanhren.deltaharmonica.ui

import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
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
    onMenu: () -> Unit = {},
) {
    val songs by model.songs.items.collectAsStateWithLifecycle()
    val loading by model.libraryLoading.collectAsStateWithLifecycle()
    val error by model.libraryError.collectAsStateWithLifecycle()
    val recent = model.preferences?.recent?.collectAsStateWithLifecycle()?.value.orEmpty()
    val history = remember(songs, recent) {
        songs.filter { it.id in recent }.sortedByDescending { recent[it.id] }.take(6)
    }
    val progress by rememberControlsProgress()
    val workspace = model.midiWorkspace
    val appearance = LocalAppearance.current
    val arrangement = appearance.layout
    val current = workspace.report != null
    val featured = if (current) songs.firstOrNull { it.id == workspace.songId } else history.firstOrNull() ?: songs.firstOrNull()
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
        actions = {
            MusicIconButton(ProductIcon.More, stringResource(R.string.studio_routes), onMenu, Modifier.testTag("studio/menu"))
        },
    ) {
        HomeStageCard(
            title = featuredTitle.orEmpty(),
            coverId = workspace.songId.takeIf { current } ?: featured?.id,
            item = featured,
            selected = current || featured != null,
            current = current,
            sourceFormat = workspace.sourceFormat.takeIf { current && it.isNotBlank() },
            status = if (current && progress.phase != PlaybackStatus.READY) stringResource(sessionStatus(progress)) else null,
            showOverlayAction = model.rootUiAllowed,
            onOverlay = onOverlay,
            onOpen = when {
                current -> onPlayer
                featured != null -> { { openSong(featured) } }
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
            StatusCard(stringResource(R.string.studio_error_library), it, error = true) {
                SecondaryAction(model::refreshLibrary) { Text(stringResource(R.string.retry)) }
            }
        }
        if (workspace.message.isNotBlank()) {
            StatusCard(stringResource(R.string.nav_player), musicDiagnostic(workspace.message))
        }

        Column(
            Modifier.fillMaxWidth().testTag("home/layout/${arrangement.name}"),
            verticalArrangement = Arrangement.spacedBy(Spacing.item),
        ) {
            if (arrangement == HomeLayout.GRID) {
                val actions = buildList {
                    add(Triple(ProductIcon.Wave, R.string.online_library_title, onOnline))
                    add(Triple(ProductIcon.Add, R.string.import_music, onImport))
                    add(Triple(ProductIcon.Library, R.string.nav_library, onLibrary))
                    add(Triple(ProductIcon.Play, R.string.play_mode, onPlayer))
                    add(Triple(ProductIcon.Settings, R.string.performance_settings, onSettings))
                    if (model.rootUiAllowed) add(Triple(ProductIcon.Overlay, R.string.overlay_settings, onOverlay))
                }
                actions.chunked(if (wide) 3 else 2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        row.forEach { (icon, label, action) ->
                            StudioActionTile(
                                icon = icon,
                                title = stringResource(label),
                                accent = label == R.string.import_music || label == R.string.online_library_title,
                                modifier = Modifier.weight(1f)
                                    .then(if (label == R.string.import_music) Modifier.testTag("home/import") else Modifier),
                                onClick = action,
                            )
                        }
                        repeat((if (wide) 3 else 2) - row.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            } else if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    StudioActionTile(
                        icon = ProductIcon.Wave,
                        title = stringResource(R.string.online_library_title),
                        subtitle = stringResource(R.string.studio_discover_online_desc),
                        accent = true,
                        modifier = Modifier.weight(1f),
                        onClick = onOnline,
                    )
                    StudioActionTile(
                        icon = ProductIcon.Add,
                        title = stringResource(R.string.import_music),
                        subtitle = stringResource(R.string.studio_import_file_desc),
                        modifier = Modifier.weight(1f).testTag("home/import"),
                        onClick = onImport,
                    )
                }
            } else {
                StudioActionTile(
                    icon = ProductIcon.Wave,
                    title = stringResource(R.string.online_library_title),
                    subtitle = stringResource(R.string.studio_discover_online_desc),
                    accent = true,
                    onClick = onOnline,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    SecondaryAction(onImport, Modifier.testTag("home/import")) {
                        Text(stringResource(R.string.import_music))
                    }
                    SecondaryAction(onLibrary) {
                        Text(stringResource(R.string.open_library))
                    }
                    if (model.rootUiAllowed) {
                        SecondaryAction(onOverlay) { Text(stringResource(R.string.open_overlay)) }
                    }
                }
            }

            val trackList = if (arrangement == HomeLayout.LIST) (history + songs).distinctBy(SongLibraryItem::id) else history
            val visibleTracks = trackList.filterNot { it.id == featured?.id }.take(if (arrangement == HomeLayout.LIST) 6 else 4)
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

        HomeReadinessSection(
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
    coverId: String?,
    item: SongLibraryItem?,
    selected: Boolean,
    current: Boolean,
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
            .border(1.dp, colors.primary.copy(alpha = if (current) 0.34f else 0.16f), shape)
            .padding(Spacing.card),
        verticalArrangement = Arrangement.spacedBy(Spacing.item),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.item),
        ) {
            MusicArtwork(seedKey, Modifier.size(76.dp), 14.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selected) {
                        StudioBadge(
                            stringResource(if (current) R.string.studio_current_song else R.string.studio_last_played),
                            accent = current,
                        )
                    }
                    val formatBadge = sourceFormat ?: item?.let { homeSourceBadge(it.sourceType) }
                    if (formatBadge != null) {
                        StudioBadge(formatBadge)
                    }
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
                    else -> SupportingText(stringResource(R.string.studio_hub_subtitle), maxLines = 2)
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            if (current) {
                PrimaryButton(stringResource(R.string.home_open_player), onOpen, Modifier.testTag("home/play"))
            } else {
                SecondaryAction(onOpen, Modifier.testTag("home/play")) {
                    Text(stringResource(if (selected) R.string.home_open_player else R.string.open_library))
                }
            }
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
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = Spacing.touchTarget)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = 6.dp),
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
    val layout = state.saved
    val layoutReady = state.loadError == null && !state.loading && layout != null
    SectionTitle(stringResource(R.string.studio_setup))
    ProductCard {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            ProductGlyph(ProductIcon.Calibration, StudioTheme.colorScheme.primary, Modifier.size(20.dp))
            Text(
                stringResource(R.string.calibration_manage),
                Modifier.weight(1f),
                style = StudioTypography.titleMedium,
            )
            StudioBadge(
                stringResource(if (layoutReady) R.string.studio_readiness_ready else R.string.studio_readiness_attention),
                accent = layoutReady,
                error = state.loadError != null,
            )
        }
        SupportingText(
            state.loadError ?: when {
                state.loading -> stringResource(R.string.layout_loading)
                layout == null -> stringResource(R.string.layout_missing)
                else -> stringResource(R.string.layout_ready, layout.targets.size)
            },
            error = state.loadError != null,
        )
        SupportingText(accessibilityStatus(state))
        if (rootUiAllowed) {
            state.backends.firstOrNull { it.first == "Root" }?.second?.let {
                SupportingText(backendSummary("Root", it))
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            TextAction(
                onClick = if (state.loadError == null) onCalibrate else onRetryLoad,
                enabled = !state.loading && !state.saving,
            ) {
                Text(stringResource(if (state.loadError == null) R.string.calibrate else R.string.retry_read))
            }
            TextAction(onClick = onSettings) {
                Text(stringResource(R.string.nav_settings))
            }
        }
    }
}
