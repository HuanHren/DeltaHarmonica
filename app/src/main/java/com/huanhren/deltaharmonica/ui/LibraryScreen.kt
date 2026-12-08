package com.huanhren.deltaharmonica.ui

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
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
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun LibraryScreen(
    model: AppViewModel, onImport: () -> Unit, onPlayer: (String) -> Unit, onMenu: () -> Unit,
    onOnline: () -> Unit, isCurrentEntry: Boolean,
) {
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
    val colors = StudioTheme.colorScheme
    val windowHeight = with(LocalDeviceDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val expandable = !LocalAppearance.current.reducedEffects &&
        ValueAnimator.areAnimatorsEnabled() && windowHeight >= 480.dp
    val header = if (!expandable) null else MiuixScrollBehavior(
        snapAnimationSpec = tween(MusicMotion.navigation),
        flingAnimationSpec = null,
    )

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
    BackHandler(isCurrentEntry && searching) { dismissSearch() }
    LaunchedEffect(query) { if (searching) listState.scrollToItem(0) }
    val headerScroll = if (searching || header == null) Modifier else Modifier.nestedScroll(header.nestedScrollConnection)
    Column(
        Modifier.fillMaxSize().background(colors.background).then(headerScroll),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (searching) {
            Row(
                Modifier.widthIn(max = Spacing.contentWidth).fillMaxWidth()
                    .padding(horizontal = Spacing.page).padding(top = 4.dp, bottom = 6.dp).heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
            }
        } else {
            CompositionLocalProvider(LocalDensity provides minimumToolbarDensity(TopAppBarDefaults.CollapsedHeight)) {
                TopAppBar(
                    title = stringResource(R.string.nav_library),
                    modifier = Modifier.widthIn(max = Spacing.contentWidth).fillMaxWidth(),
                    color = colors.background,
                    expandable = expandable,
                    actionIconPadding = 8.dp,
                    scrollBehavior = header,
                    defaultWindowInsetsPadding = false,
                    actions = {
                        MusicIconButton(ProductIcon.Search, stringResource(R.string.library_search), {
                            focusSearch = true
                            searching = true
                        }, Modifier.testTag("library/open-search"))
                        MusicIconButton(ProductIcon.Add, stringResource(R.string.library_import_track), onImport,
                            Modifier.testTag("library/import"))
                        MusicIconButton(ProductIcon.More, stringResource(R.string.studio_routes), onMenu, Modifier.testTag("studio/menu"))
                    },
                )
            }
        }
        LazyColumn(
            Modifier.widthIn(max = Spacing.contentWidth).fillMaxSize().testTag("library/list"),
            state = listState,
            contentPadding = PaddingValues(start = Spacing.page, end = Spacing.page, top = 5.dp, bottom = 16.dp),
        ) {
            item(key = "start") { Spacer(Modifier.height(1.dp)) }
            if (!searching) item(key = "online") {
                ArrowPreference(
                    title = stringResource(R.string.online_library_title),
                    onClick = onOnline,
                    modifier = Modifier.heightIn(min = Spacing.touchTarget).testTag("library/online"),
                    insideMargin = PaddingValues(vertical = Spacing.small),
                )
                LibraryDivider()
            }
            if (loading || busy) item(key = "loading") {
                Column(Modifier.padding(vertical = Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                    if (loading) SupportingText(stringResource(R.string.library_loading_tracks))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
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
                Column(
                    modifier = Modifier.padding(top = Spacing.item, bottom = Spacing.fine),
                    verticalArrangement = Arrangement.spacedBy(Spacing.fine),
                ) {
                    SectionTitle(stringResource(R.string.library_sort_recent))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        items(history, key = SongLibraryItem::id) { item ->
                            val current = workspace.songId == item.id
                            Row(
                                Modifier.width(144.dp).heightIn(min = Spacing.touchTarget)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(
                                        enabled = (canEdit || current) && item.id !in problems,
                                        role = Role.Button,
                                    ) { select(item, "recent") }
                                    .semantics { selected = current }
                                    .padding(vertical = Spacing.fine),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                            ) {
                                MusicArtwork(item.id, Modifier.size(36.dp), 12.dp, "recent")
                                Text(
                                    item.displayTitle(),
                                    Modifier.weight(1f).coverTransition(item.id, "recent", "title"),
                                    style = StudioTypography.labelLarge.copy(lineBreak = LineBreak.Paragraph),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            if (songs.isNotEmpty()) item(key = "all") {
                Row(
                    Modifier.fillMaxWidth().padding(top = Spacing.fine),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                        SectionTitle(stringResource(if (searching) R.string.library_search_results else R.string.library_all_tracks))
                        if (searching || source != null || favoritesOnly) {
                            SupportingText(pluralStringResource(R.plurals.library_track_count, visible.size, visible.size))
                        }
                    }
                    val filtering = source != null || favoritesOnly || sort != SongSort.IMPORTED
                    TextAction(onClick = { filters = true }, modifier = Modifier.testTag("library/filters")) {
                        Text(
                            stringResource(R.string.library_filters),
                            color = if (filtering) colors.primary else colors.onSurface,
                            style = StudioTypography.labelLarge,
                        )
                    }
                }
                LibraryDivider()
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
                    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.section),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        MusicArtwork("DeltaHarmonica", Modifier.size(84.dp), 12.dp)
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
        OverlayDropdownPreference(
            sourceNames,
            sources.indexOf(source),
            stringResource(R.string.library_filter_source),
            onSelectedIndexChange = { source = sources[it] },
        )
        val sortNames = SongSort.entries.map {
            stringResource(when (it) {
                SongSort.IMPORTED -> R.string.library_sort_imported
                SongSort.NAME -> R.string.library_sort_name
                SongSort.RECENT -> R.string.library_sort_recent
            })
        }
        OverlayDropdownPreference(
            sortNames,
            sort.ordinal,
            stringResource(R.string.library_filter_order),
            onSelectedIndexChange = { sort = SongSort.entries[it] },
        )
    }
    byId[actionsId]?.let { item ->
        ProductSheet(item.displayTitle(), { actionsId = null }) {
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
private fun trackMetadata(item: SongLibraryItem): String {
    val count = pluralStringResource(R.plurals.music_note_count, item.eventCount, item.eventCount)
    return stringResource(R.string.library_track_meta, musicDuration(item.durationMs), count)
}

@Composable
private fun LibraryRow(
    item: SongLibraryItem,
    current: Boolean,
    unavailable: Boolean,
    editable: Boolean,
    onSelect: () -> Unit,
    onActions: () -> Unit,
) {
    val colors = StudioTheme.colorScheme
    val title = item.displayTitle()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = maxOf(64.dp, Spacing.touchTarget))
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = (editable || current) && !unavailable, role = Role.Button, onClick = onSelect)
                .semantics { selected = current }
                .padding(vertical = Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.item),
        ) {
            MusicArtwork(item.id, Modifier.size(40.dp), 12.dp, "list")
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                Text(
                    title,
                    Modifier.coverTransition(item.id, "list", "title"),
                    style = StudioTypography.titleMedium.copy(
                        lineBreak = LineBreak.Paragraph,
                        fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (current) colors.primary else colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (unavailable) {
                    SupportingText(stringResource(R.string.library_record_error), maxLines = 2, error = true)
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        Text(
                            stringResource(sourceLabel(item.sourceType)),
                            Modifier.weight(.42f, fill = false),
                            style = StudioTypography.bodySmall,
                            color = colors.onSurfaceSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            trackMetadata(item),
                            Modifier.weight(1f),
                            style = StudioTypography.value,
                            color = colors.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
        MusicIconButton(
            ProductIcon.More, stringResource(R.string.library_track_actions, title), onActions,
            Modifier.testTag("library/actions/${item.id}"), foreground = colors.onSurfaceSecondary,
        )
    }
    LibraryDivider()
}

@Composable
private fun LibraryDivider() {
    val pixel = with(LocalDensity.current) { 1.toDp() }
    HorizontalDivider(thickness = pixel)
}
