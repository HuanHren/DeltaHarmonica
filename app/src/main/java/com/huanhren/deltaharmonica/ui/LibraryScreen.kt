package com.huanhren.deltaharmonica.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.data.OnlineSongOrigin
import com.huanhren.deltaharmonica.data.SongLibraryItem
import com.huanhren.deltaharmonica.data.SongSourceType
import com.huanhren.deltaharmonica.online.OnlineEntry
import com.huanhren.deltaharmonica.overlay.MusicCenterPreferences
import com.huanhren.deltaharmonica.playback.PlaybackPreparation
import com.huanhren.deltaharmonica.ui.theme.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun LibraryScreen(model: AppViewModel, onImport: () -> Unit, onPlayer: (String) -> Unit, onMenu: () -> Unit,
                           onOnline: () -> Unit) {
    val songs by model.songs.items.collectAsStateWithLifecycle()
    val problems by model.songs.problems.collectAsStateWithLifecycle()
    val loading by model.libraryLoading.collectAsStateWithLifecycle()
    val readError by model.libraryError.collectAsStateWithLifecycle()
    val busy by model.libraryBusy.collectAsStateWithLifecycle()
    val importState by model.imports.state.collectAsStateWithLifecycle()
    val playbackIdle = rememberLibraryPlaybackIdle()
    val recent = model.preferences?.recent?.collectAsStateWithLifecycle()?.value.orEmpty()
    val context = LocalContext.current
    val musicPreferences = remember(context) { MusicCenterPreferences(context) }
    val onlineFavorites by musicPreferences.favoriteEntries.collectAsStateWithLifecycle()
    val workspace = model.midiWorkspace
    val canEdit = !busy && !importState.active && playbackIdle
    var searching by rememberSaveable { mutableStateOf(false) }
    var focusSearch by remember { mutableStateOf(false) }
    val searchText = rememberTextFieldState()
    val query = searchText.text.toString()
    var sort by rememberSaveable { mutableStateOf(SongSort.IMPORTED) }
    var source by rememberSaveable { mutableStateOf<SongSourceType?>(null) }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var filters by rememberSaveable { mutableStateOf(false) }
    var actionsId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val renameText = rememberTextFieldState()
    val name = renameText.text.toString()
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var notice by rememberSaveable { mutableIntStateOf(0) }
    val sortHistory = if (sort == SongSort.RECENT) recent else emptyMap()
    fun isFavorite(item: SongLibraryItem) = item.online?.remoteIds?.any(onlineFavorites::containsKey) ?: item.favorite
    val favoriteFilter = onlineFavorites.takeIf { favoritesOnly }
    val ordered = remember(songs, sort, sortHistory, source, favoritesOnly, favoriteFilter) {
        val scoped = songs.filter { item ->
            (source == null || item.sourceType == source) && (!favoritesOnly || isFavorite(item))
        }
        visibleSongs(scoped, "", sort, sortHistory)
    }
    val needle = query.trim()
    val visible = remember(ordered, needle) {
        if (needle.isEmpty()) ordered else ordered.filter { it.displayName.contains(needle, ignoreCase = true) }
    }
    val byId = remember(songs) { songs.associateBy(SongLibraryItem::id) }
    val history = remember(byId, recent) { recent.entries.sortedByDescending { it.value }.mapNotNull { byId[it.key] }.take(8) }
    val orphanProblems = remember(problems, byId) { problems.filterKeys { it !in byId }.values.toList() }
    val listState = rememberLazyListState()

    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    fun dismissSearch() {
        searchText.setTextAndPlaceCursorAtEnd("")
        searching = false
        keyboard?.hide()
    }
    fun select(item: SongLibraryItem, origin: String) {
        keyboard?.hide()
        error = null
        if (workspace.songId == item.id && workspace.report != null) onPlayer(origin)
        else model.activateSong(item.id) { failure ->
            error = failure
            if (failure == null) onPlayer(origin)
        }
    }
    BackHandler(searching) { dismissSearch() }
    LaunchedEffect(query) { if (searching) listState.scrollToItem(0) }
    Column(Modifier.fillMaxSize().background(StudioTheme.colorScheme.background), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = Spacing.contentWidth).fillMaxWidth().padding(horizontal = Spacing.page)
            .padding(top = 4.dp, bottom = 6.dp).heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (searching) {
                TextField(state = searchText, modifier = Modifier.weight(1f).focusRequester(focus).testTag("library/search"),
                    lineLimits = TextFieldLineLimits.SingleLine, label = stringResource(R.string.library_search))
                MusicIconButton(ProductIcon.Close, stringResource(if (query.isEmpty()) R.string.action_close else R.string.library_clear_query),
                    { if (query.isEmpty()) dismissSearch() else searchText.setTextAndPlaceCursorAtEnd("") }, Modifier.testTag("library/clear-search"))
                LaunchedEffect(focusSearch) {
                    if (focusSearch) {
                        focus.requestFocus()
                        keyboard?.show()
                        focusSearch = false
                    }
                }
            } else {
                Text(stringResource(R.string.nav_library), Modifier.weight(1f), style = StudioTypography.headlineMedium)
                MusicIconButton(ProductIcon.Search, stringResource(R.string.library_search), { focusSearch = true; searching = true }, Modifier.testTag("library/open-search"))
                MusicIconButton(ProductIcon.Add, stringResource(R.string.library_import_track), onImport,
                    Modifier.testTag("library/import"), background = StudioTheme.colorScheme.primaryContainer,
                    foreground = StudioTheme.colorScheme.onPrimaryContainer)
                MusicIconButton(ProductIcon.More, stringResource(R.string.studio_routes), onMenu, Modifier.testTag("studio/menu"))
            }
        }
        if (!searching) {
            ArrowPreference(title = stringResource(R.string.online_library_title), onClick = onOnline,
                modifier = Modifier.widthIn(max = Spacing.contentWidth).fillMaxWidth().padding(horizontal = Spacing.page)
                    .testTag("library/online"))
        }
        LazyColumn(
            Modifier.widthIn(max = Spacing.contentWidth).fillMaxSize().testTag("library/list"),
            state = listState,
            contentPadding = PaddingValues(start = Spacing.page, end = Spacing.page, top = 5.dp, bottom = 16.dp),
        ) {
            item(key = "start") { Spacer(Modifier.height(1.dp)) }
            if (loading || busy) item(key = "loading") { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            readError?.let {
                item(key = "read-error") {
                    StatusCard(stringResource(R.string.studio_error_library), stringResource(R.string.library_read_retry), error = true) {
                        TextAction(onClick = model::refreshLibrary) { Text(stringResource(R.string.retry)) }
                    }
                }
            }
            error?.let {
                item(key = "action-error") {
                    StatusCard(stringResource(R.string.library_operation_failed), musicDiagnostic(it), error = true)
                }
            }
            if (notice != 0) item(key = "notice") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SupportingText(stringResource(notice), Modifier.weight(1f))
                    MusicIconButton(ProductIcon.Close, stringResource(R.string.action_close), { notice = 0 })
                }
            }
            items(orphanProblems) {
                StatusCard(stringResource(R.string.library_record_error), stringResource(R.string.library_read_retry), error = true)
            }
            if (!searching && !favoritesOnly && history.isNotEmpty()) item(key = "history") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 10.dp, top = 6.dp)) {
                    SectionTitle(stringResource(R.string.library_sort_recent))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(history, key = SongLibraryItem::id) { item ->
                            Row(Modifier.fillParentMaxWidth(.47f).heightIn(min = Spacing.touchTarget)
                                .clickable(enabled = (canEdit || workspace.songId == item.id) && item.id !in problems,
                                    role = Role.Button) { select(item, "recent") },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MusicArtwork(item.id, Modifier.size(48.dp), 6.dp, "recent")
                                Column(Modifier.weight(1f)) {
                                    Text(item.displayName, Modifier.coverTransition(item.id, "recent", "title"),
                                        style = StudioTypography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    SupportingText(stringResource(sourceLabel(item.sourceType)), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            if (songs.isNotEmpty()) item(key = "all") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(stringResource(if (searching) R.string.library_search_results else R.string.library_all_tracks))
                    Spacer(Modifier.weight(1f))
                    SupportingText(pluralStringResource(R.plurals.library_track_count, visible.size, visible.size))
                    MusicIconButton(ProductIcon.Filter, stringResource(R.string.library_filters), { filters = true },
                        Modifier.testTag("library/filters"))
                }
            }
            if (visible.isEmpty() && !loading && readError == null) item(key = "empty") {
                if (songs.isNotEmpty() && (query.isNotBlank() || source != null || favoritesOnly)) {
                    Column(Modifier.padding(vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle(stringResource(R.string.library_no_matches))
                        SupportingText(stringResource(R.string.library_no_matches_hint))
                        TextAction(onClick = {
                            searchText.setTextAndPlaceCursorAtEnd("")
                            source = null
                            favoritesOnly = false
                        }) { Text(stringResource(R.string.library_clear_filters)) }
                    }
                } else {
                    Column(Modifier.fillMaxWidth().padding(vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        MusicArtwork("DeltaHarmonica", Modifier.size(108.dp), 20.dp)
                        SectionTitle(stringResource(R.string.library_empty))
                        SupportingText(stringResource(R.string.library_empty_hint))
                        PrimaryButton(stringResource(R.string.library_import_track), onImport)
                    }
                }
            }
            items(visible, key = SongLibraryItem::id) { item ->
                LibraryRow(item, workspace.songId == item.id, item.id in problems, canEdit,
                    onSelect = { select(item, "list") }, onActions = {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        actionsId = item.id
                    })
            }
        }
    }
    if (filters) ProductSheet(stringResource(R.string.library_filters), { filters = false }) {
        SwitchPreference(favoritesOnly, { favoritesOnly = it }, stringResource(R.string.library_favorites_only),
            modifier = Modifier.testTag("library/favorites-only"))
        val sources = listOf(null) + SongSourceType.entries
        val sourceNames = sources.map { stringResource(it?.let(::sourceLabel) ?: R.string.library_source_all) }
        Choices(sources, source, { sourceNames[sources.indexOf(it)] }, { source = it })
        val sortNames = SongSort.entries.map {
            stringResource(when (it) {
                SongSort.IMPORTED -> R.string.library_sort_imported
                SongSort.NAME -> R.string.library_sort_name
                SongSort.RECENT -> R.string.library_sort_recent
            })
        }
        Choices(SongSort.entries, sort, { sortNames[it.ordinal] }, { sort = it })
    }
    byId[actionsId]?.let { item ->
        ProductSheet(item.displayName, { actionsId = null }) {
            ArrowPreference(title = stringResource(R.string.nav_player), modifier = Modifier.testTag("library/action-open"), enabled = item.id !in problems && (canEdit || workspace.songId == item.id),
                onClick = { actionsId = null; select(item, "list") })
            ArrowPreference(
                title = stringResource(if (isFavorite(item)) R.string.game_music_unfavorite else R.string.game_music_favorite),
                enabled = canEdit,
                onClick = {
                    actionsId = null
                    error = null
                    val origin = item.online
                    if (origin == null) model.toggleLocalFavorite(item.id) { error = it }
                    else musicPreferences.toggleFavorite(item.onlineFavoriteEntry(origin), origin.remoteIds)
                },
            )
            ArrowPreference(title = stringResource(R.string.library_rename), enabled = canEdit,
                onClick = { actionsId = null; renameId = item.id; renameText.setTextAndPlaceCursorAtEnd(item.displayName) })
            ArrowPreference(title = stringResource(R.string.library_delete_track), enabled = canEdit,
                onClick = { actionsId = null; deleteId = item.id })
        }
    }
    byId[renameId]?.let { item ->
        ProductDialog(stringResource(R.string.library_rename_track), { renameId = null }, stringResource(R.string.action_save), {
            renameId = null
            model.renameSong(item.id, name) { failure ->
                error = failure
                notice = if (failure == null) R.string.library_renamed else 0
            }
        }, enabled = canEdit && name.isNotBlank()) {
            TextField(state = renameText, modifier = Modifier.fillMaxWidth().testTag("library/rename-input"),
                lineLimits = TextFieldLineLimits.SingleLine, label = stringResource(R.string.library_sort_name))
        }
    }
    byId[deleteId]?.let { item ->
        ProductDialog(stringResource(R.string.library_delete_question), { deleteId = null }, stringResource(R.string.library_delete), {
            deleteId = null
            model.deleteSong(item.id) { failure ->
                error = failure
                notice = if (failure == null) R.string.library_deleted else 0
            }
        }, enabled = canEdit) { SupportingText(stringResource(R.string.library_delete_detail, item.displayName)) }
    }
}

private fun SongLibraryItem.onlineFavoriteEntry(origin: OnlineSongOrigin) =
    OnlineEntry(
        id = origin.remoteId,
        title = originalFileName.removeSuffix(".dfhs"),
        composer = origin.composer,
        uploader = origin.uploader,
        tags = origin.tags,
        difficulty = origin.difficulty ?: 0,
        bpm = origin.bpm ?: 0.0,
        durationMs = origin.remoteDurationMs ?: durationMs ?: 0,
        noteCount = origin.noteCount ?: eventCount,
        updatedAt = origin.updatedAt,
    )

@Composable
internal fun rememberLibraryPlaybackIdle(): Boolean {
    val idle = remember {
        PlaybackPreparation.progress.map { progress ->
            playbackControls(progress, PlaybackPreparation.activeRunner != null,
                PlaybackPreparation.cancelPendingStart != null).canStart
        }.distinctUntilChanged()
    }
    return idle.collectAsStateWithLifecycle(initialValue = currentPlaybackControls().canStart).value
}

private fun sourceLabel(type: SongSourceType) = when (type) {
    SongSourceType.MIDI -> R.string.library_source_midi
    SongSourceType.JSON -> R.string.library_source_json
    SongSourceType.ONLINE_DFHS -> R.string.online_source_downloaded
    SongSourceType.LOCAL_DFHS -> R.string.library_source_dfhs
}

@Composable
private fun LibraryRow(item: SongLibraryItem, current: Boolean, unavailable: Boolean, editable: Boolean,
                       onSelect: () -> Unit, onActions: () -> Unit) {
    val colors = StudioTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = (editable || current) && !unavailable, role = Role.Button, onClick = onSelect)
            .padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MusicArtwork(item.id, Modifier.size(46.dp), 5.dp, "list")
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.displayName, Modifier.coverTransition(item.id, "list", "title"),
                    style = StudioTypography.titleMedium, color = if (current) colors.primary else colors.onSurface,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                val type = stringResource(sourceLabel(item.sourceType))
                SupportingText(if (unavailable) stringResource(R.string.library_record_error)
                    else stringResource(R.string.library_track_meta, type, musicDuration(item.durationMs)), maxLines = 1, error = unavailable)
            }
        }
        MusicIconButton(ProductIcon.More, stringResource(R.string.library_track_actions, item.displayName), onActions,
            Modifier.testTag("library/actions/${item.id}"), foreground = colors.onSurfaceVariant)
    }
    Spacer(Modifier.fillMaxWidth().padding(start = 61.dp).height(1.dp).background(colors.onSurface.copy(alpha = .072f)))
}
