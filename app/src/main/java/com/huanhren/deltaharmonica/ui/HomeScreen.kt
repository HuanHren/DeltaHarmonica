package com.huanhren.deltaharmonica.ui

import android.animation.ValueAnimator
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    onMenu: () -> Unit = {},
) {
    val songs by model.songs.items.collectAsStateWithLifecycle()
    val loading by model.libraryLoading.collectAsStateWithLifecycle()
    val error by model.libraryError.collectAsStateWithLifecycle()
    val recent = model.preferences?.recent?.collectAsStateWithLifecycle()?.value.orEmpty()
    val history = remember(songs, recent) {
        songs.filter { it.id in recent }.sortedByDescending { recent[it.id] }.take(4)
    }
    val progress by rememberControlsProgress()
    val workspace = model.midiWorkspace
    val appearance = LocalAppearance.current
    val arrangement = appearance.layout
    val current = workspace.report != null
    val featured = if (current) songs.firstOrNull { it.id == workspace.songId } else history.firstOrNull()
    val featuredTitle = if (current) currentSongTitle(model) else featured?.displayTitle()
    val openSong: (SongLibraryItem) -> Unit = { item ->
        model.activateSong(item.id) { problem ->
            if (problem == null) onPlayer() else workspace.message = problem
        }
    }

    Page(stringResource(R.string.nav_home), actions = {
        MusicIconButton(ProductIcon.More, stringResource(R.string.studio_routes), onMenu, Modifier.testTag("studio/menu"))
    }) {
        HomeFeature(
            title = featuredTitle.orEmpty(),
            coverId = workspace.songId.takeIf { current } ?: featured?.id,
            selected = current || featured != null,
            current = current,
            status = if (current && progress.phase != PlaybackStatus.READY) stringResource(sessionStatus(progress)) else null,
            onOpen = when {
                current -> onPlayer
                featured != null -> { { openSong(featured) } }
                else -> onLibrary
            },
        )
        if (loading) {
            SupportingText(stringResource(R.string.studio_library_wait))
            if (!appearance.reducedEffects && ValueAnimator.areAnimatorsEnabled()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        error?.let {
            SupportingText(it, error = true)
            SecondaryAction(model::refreshLibrary) { Text(stringResource(R.string.retry)) }
        }
        if (workspace.message.isNotBlank()) SupportingText(musicDiagnostic(workspace.message))

        Column(Modifier.fillMaxWidth().testTag("home/layout/${arrangement.name}"),
            verticalArrangement = Arrangement.spacedBy(Spacing.item)) {
            if (arrangement == HomeLayout.GRID) {
                val actions = buildList {
                    add(R.string.nav_library to onLibrary)
                    add(R.string.import_music to onImport)
                    add(R.string.play_mode to onPlayer)
                    add(R.string.performance_settings to onSettings)
                    if (model.rootUiAllowed) add(R.string.overlay_settings to onOverlay)
                }
                actions.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        row.forEach { (label, action) ->
                            SecondaryAction(action, Modifier.weight(1f)
                                .then(if (label == R.string.import_music) Modifier.testTag("home/import") else Modifier)) {
                                Text(stringResource(label))
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    SecondaryAction(onImport, Modifier.testTag("home/import")) { Text(stringResource(R.string.import_music)) }
                    if (current || featured != null) {
                        SecondaryAction(onLibrary) { Text(stringResource(R.string.open_library)) }
                    }
                    if (model.rootUiAllowed) SecondaryAction(onOverlay) { Text(stringResource(R.string.open_overlay)) }
                }
            }
            val trackList = if (arrangement == HomeLayout.LIST) (history + songs).distinctBy(SongLibraryItem::id) else history
            val visibleTracks = trackList.filterNot { it.id == featured?.id }.take(if (arrangement == HomeLayout.LIST) 6 else 4)
            if (visibleTracks.isNotEmpty()) {
                Spacer(Modifier.height(Spacing.small))
                SectionTitle(stringResource(if (arrangement == HomeLayout.LIST) R.string.nav_library else R.string.studio_recent))
                Column {
                    visibleTracks.forEach { song ->
                        HomeTrack(song) { openSong(song) }
                        HorizontalDivider(thickness = with(LocalDensity.current) { 1.toDp() })
                    }
                }
            }
        }

        Spacer(Modifier.height(Spacing.small))
        SectionTitle(stringResource(R.string.studio_setup))
        val layout = state.saved
        SupportingText(state.loadError ?: when {
            state.loading -> stringResource(R.string.layout_loading)
            layout == null -> stringResource(R.string.layout_missing)
            else -> stringResource(R.string.layout_ready, layout.targets.size)
        }, error = state.loadError != null)
        SupportingText(accessibilityStatus(state))
        if (model.rootUiAllowed) state.backends.firstOrNull { it.first == "Root" }?.second?.let {
            SupportingText(backendSummary("Root", it))
        }
        TextAction(if (state.loadError == null) onCalibrate else model::load, enabled = !state.loading && !state.saving) {
            Text(stringResource(if (state.loadError == null) R.string.calibrate else R.string.retry_read))
        }
    }
}

@Composable
private fun HomeFeature(title: String, coverId: String?, selected: Boolean, current: Boolean, status: String?, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.item)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                if (selected) SupportingText(stringResource(if (current) R.string.studio_current_song else R.string.studio_last_played))
                Text(title.ifBlank { stringResource(R.string.studio_empty_song) },
                    style = StudioTypography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                status?.let { SupportingText(it) }
            }
            if (selected) MusicArtwork(coverId ?: title, Modifier.size(76.dp), 12.dp)
        }
        if (current) {
            PrimaryButton(stringResource(R.string.home_open_player), onOpen, Modifier.testTag("home/play"))
        } else {
            SecondaryAction(onOpen, Modifier.testTag("home/play")) {
                Text(stringResource(if (selected) R.string.home_open_player else R.string.open_library))
            }
        }
    }
}

@Composable
private fun HomeTrack(item: SongLibraryItem, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget)
        .clickable(role = Role.Button, onClick = onOpen).padding(vertical = Spacing.small),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        MusicArtwork(item.id, Modifier.size(40.dp), 12.dp)
        Text(item.displayTitle(), Modifier.weight(1f), style = StudioTypography.titleMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Column(horizontalAlignment = Alignment.End) {
            Text(musicDuration(item.durationMs), style = StudioTypography.value, textAlign = TextAlign.End)
            Text(pluralStringResource(R.plurals.music_note_count, item.eventCount, item.eventCount),
                style = StudioTypography.value, textAlign = TextAlign.End)
        }
    }
}
