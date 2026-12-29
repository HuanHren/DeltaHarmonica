package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.message.*

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassPopup
import top.yukonga.miuix.kmp.glass.GlassPopupItem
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.data.SongLibraryItem
import com.huanhren.deltaharmonica.data.SongSourceType
import com.huanhren.deltaharmonica.overlay.MusicCenterPreferences
import com.huanhren.deltaharmonica.playback.PlaybackPreparation
import com.huanhren.deltaharmonica.ui.theme.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import com.huanhren.deltaharmonica.ui.theme.StudioSwitchPreference

@Composable
internal fun LibraryScreen(
    model: AppViewModel,
    onImport: () -> Unit,
    onPlayer: (String) -> Unit,
    onOnline: () -> Unit,
    isCurrentEntry: Boolean,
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
    val feedback = LocalStudioFeedback.current
    val musicPreferences = model.musicPreferences ?: remember(context) { MusicCenterPreferences(context) }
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
    var actionsId by remember { mutableStateOf<String?>(null) }
    var menuPoint by remember { mutableStateOf(Offset.Zero) }
    var menuOpen by remember { mutableStateOf(false) }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val renameText = rememberTextFieldState()
    val name = renameText.text.toString()
    var error by remember { mutableStateOf<AppError?>(null) }
    var notice by rememberSaveable { mutableIntStateOf(0) }
    val sortHistory = if (sort == SongSort.RECENT) recent else emptyMap()
    fun isFavorite(item: SongLibraryItem) = model.isSongFavorite(item, onlineFavorites)
    val favoriteFilter = onlineFavorites.takeIf { favoritesOnly }
    val ordered = remember(songs, sort, sortHistory, source, favoritesOnly, favoriteFilter) {
        val scoped = songs.filter { item ->
            (source == null || item.sourceType == source) && (!favoritesOnly || isFavorite(item))
        }
        visibleSongs(scoped, "", sort, sortHistory)
    }
    val needle = query.trim()
    val visible = remember(ordered, needle) {
        if (needle.isEmpty()) ordered else ordered.filter {
            it.displayName.contains(needle, ignoreCase = true) ||
                it.online?.composer.orEmpty().contains(needle, ignoreCase = true)
        }
    }
    val byId = remember(songs) { songs.associateBy(SongLibraryItem::id) }
    val history = remember(byId, recent) { recent.entries.sortedByDescending { it.value }.mapNotNull { byId[it.key] }.take(8) }
    val orphanProblems = remember(problems, byId) { problems.filterKeys { it !in byId }.values.toList() }
    // Search and browsing keep independent anchors through back navigation and recreation.
    val browseList = rememberLazyListState()
    val searchList = rememberLazyListState()
    val listState = if (searching) searchList else browseList
    val colors = StudioTheme.colorScheme
    val windowHeight = with(LocalDeviceDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val compactLandscape = windowHeight < 480.dp
    val expandable = studioMotionEnabled() && !compactLandscape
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
    fun showActions(item: SongLibraryItem, point: Offset) {
        focusManager.clearFocus()
        keyboard?.hide()
        // A notice sits above the page and would intercept presses on the new menu.
        feedback?.let { host -> host.current?.let(host::dismiss) }
        actionsId = item.id
        menuPoint = point
        menuOpen = true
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
    LaunchedEffect(searchText) {
        snapshotFlow { searchText.text.toString() }.drop(1).collect { searchList.requestScrollToItem(0) }
    }
    val headerScroll = if (searching || header == null) Modifier else Modifier.nestedScroll(header.nestedScrollConnection)
    val effects = effectiveSurfaceEffects()
    val menuBackdrop = if (effects.glass && effects.blur && actionsId != null) {
        rememberLayerBackdrop(backgroundColor = colors.background)
    } else null
    LaunchedEffect(isCurrentEntry, actionsId in byId) {
        if (!isCurrentEntry || actionsId !in byId) menuOpen = false
    }
    Column(
        Modifier.fillMaxSize().then(if (menuBackdrop == null) Modifier else Modifier.layerBackdrop(menuBackdrop))
            .background(colors.background).then(headerScroll),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (searching) {
            Row(
                Modifier.widthIn(max = Spacing.contentWidth).fillMaxWidth()
                    .padding(horizontal = Spacing.page).padding(top = 4.dp, bottom = 6.dp).heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.fine),
            ) {
                TextField(
                    state = searchText,
                    modifier = Modifier.weight(1f).focusRequester(focus).testTag("library/search"),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    label = stringResource(R.string.library_search),
                )
                MusicIconButton(
                    ProductIcon.Close,
                    stringResource(if (query.isEmpty()) R.string.action_close else R.string.library_clear_query),
                    { if (query.isEmpty()) dismissSearch() else searchText.setTextAndPlaceCursorAtEnd("") },
                    Modifier.testTag("library/clear-search"),
                )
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
                        MusicIconButton(
                            ProductIcon.Search,
                            stringResource(R.string.library_search),
                            {
                                focusSearch = true
                                searching = true
                            },
                            Modifier.testTag("library/open-search"),
                        )
                        MusicIconButton(
                            ProductIcon.Add,
                            stringResource(R.string.library_import_track),
                            onImport,
                            Modifier.testTag("library/import"),
                        )
                    },
                )
            }
        }
        LazyColumn(
            Modifier.widthIn(max = Spacing.contentWidth).fillMaxSize().testTag("library/list"),
            state = listState,
            contentPadding = PaddingValues(
                start = Spacing.page,
                end = Spacing.page,
                top = 4.dp,
                bottom = LocalStudioGutters.current.calculateBottomPadding() + if (compactLandscape) 8.dp else 16.dp,
            ),
        ) {
            item(key = "start") { Spacer(Modifier.height(1.dp)) }
            if (!searching && (songs.isNotEmpty() || readError != null || loading)) item(key = "online") {
                ArrowPreference(
                    title = stringResource(R.string.online_library_title),
                    startAction = { ProductGlyph(ProductIcon.Wave, colors.primary) },
                    onClick = onOnline,
                    modifier = Modifier.heightIn(min = Spacing.touchTarget).testTag("library/online"),
                    insideMargin = PaddingValues(vertical = Spacing.small),
                )
                LibraryDivider()
            }
            if (loading || busy) item(key = "loading") {
                Column(
                    Modifier.padding(vertical = Spacing.small),
                    verticalArrangement = Arrangement.spacedBy(Spacing.fine),
                ) {
                    if (loading) SupportingText(stringResource(R.string.library_loading_tracks))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            readError?.let {
                item(key = "read-error") {
                    StatusCard(stringResource(R.string.studio_error_library), stringResource(R.string.library_read_retry), error = true) {
                        PrimaryButton(stringResource(R.string.retry), model::refreshLibrary)
                    }
                }
            }
            error?.let {
                item(key = "action-error") {
                    StatusCard(stringResource(R.string.library_operation_failed), messageText(it), error = true)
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
            if (!searching && !favoritesOnly && source == null && history.isNotEmpty()) item(key = "history") {
                Column(
                    modifier = Modifier.padding(top = Spacing.fine, bottom = Spacing.small),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    SectionTitle(stringResource(R.string.library_sort_recent))
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val available = maxWidth
                        val columns = ((available + Spacing.small) / (148.dp * LocalDensity.current.fontScale + Spacing.small))
                            .toInt().coerceIn(1, 4)
                        val recentWidth = (available - Spacing.small * (columns - 1)) / columns
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                            items(history, key = SongLibraryItem::id) { item ->
                                val current = workspace.songId == item.id
                                val interaction = remember { MutableInteractionSource() }
                                val anchor = remember { TrackMenuAnchor() }
                                val recentEnabled = (canEdit || current) && item.id !in problems
                                val cardShape = RoundedCornerShape(14.dp)
                                val cardFill = if (current) lerp(colors.surface, colors.primaryContainer, 0.45f) else colors.surface
                                val cardBorder = if (current) colors.primary.copy(alpha = 0.42f) else colors.outline.copy(alpha = 0.22f)
                                Row(
                                    Modifier.width(recentWidth).heightIn(min = Spacing.touchTarget).then(anchor.modifier)
                                        .hyperPress(interaction, enabled = recentEnabled, pressedScale = 0.96f)
                                        .clip(cardShape)
                                        .background(cardFill, cardShape)
                                        .border(1.dp, cardBorder, cardShape)
                                        .combinedClickable(
                                            interactionSource = interaction,
                                            indication = studioPressIndication(),
                                            enabled = recentEnabled,
                                            role = Role.Button,
                                            onLongClickLabel = stringResource(R.string.library_track_actions, item.displayTitle()),
                                            onLongClick = { showActions(item, anchor.point()) },
                                        ) { select(item, "recent") }
                                        .semantics { selected = current }
                                        .padding(horizontal = Spacing.small, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                ) {
                                    MusicArtwork(item.id, Modifier.size(38.dp), 10.dp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            item.displayTitle(),
                                            style = StudioTypography.labelLarge.copy(
                                                lineBreak = LineBreak.Paragraph,
                                                fontWeight = if (current) FontWeight.Bold else FontWeight.SemiBold,
                                            ),
                                            color = if (current) colors.primary else colors.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (!compactLandscape) {
                                            Text(
                                                musicDuration(item.durationMs),
                                                style = StudioTypography.value,
                                                color = colors.onSurfaceSecondary,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (songs.isNotEmpty()) item(key = "all") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = Spacing.fine),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                            ) {
                                SectionTitle(stringResource(if (searching) R.string.library_search_results else R.string.library_all_tracks))
                                if (!searching && source == null && !favoritesOnly) {
                                    StudioBadge(visible.size.toString())
                                }
                            }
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
                    if (!compactLandscape && !searching) {
                        LazyRow(
                            Modifier.padding(bottom = Spacing.fine),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                        ) {
                            item(key = "chip-all") {
                                StudioFilterChip(
                                    label = stringResource(R.string.studio_filter_all),
                                    selected = !favoritesOnly && source == null,
                                    onClick = {
                                        favoritesOnly = false
                                        source = null
                                    },
                                )
                            }
                            item(key = "chip-fav") {
                                StudioFilterChip(
                                    label = stringResource(R.string.studio_filter_favorites),
                                    selected = favoritesOnly,
                                    onClick = { favoritesOnly = !favoritesOnly },
                                )
                            }
                            items(SongSourceType.entries, key = { "chip-${it.name}" }) { kind ->
                                StudioFilterChip(
                                    label = stringResource(sourceLabel(kind)),
                                    selected = source == kind,
                                    onClick = { source = if (source == kind) null else kind },
                                )
                            }
                        }
                    }
                    LibraryDivider()
                }
            }
            if (visible.isEmpty() && !loading && readError == null) item(key = "empty") {
                if (songs.isNotEmpty() && (query.isNotBlank() || source != null || favoritesOnly)) {
                    ProductCard(Modifier.padding(vertical = Spacing.item)) {
                        SectionTitle(stringResource(R.string.library_no_matches))
                        SupportingText(stringResource(R.string.library_no_matches_hint))
                        PrimaryButton(stringResource(R.string.library_clear_filters), {
                            searchText.setTextAndPlaceCursorAtEnd("")
                            source = null
                            favoritesOnly = false
                        })
                    }
                } else {
                    ProductCard(Modifier.padding(vertical = Spacing.item)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.item),
                        ) {
                            MusicArtwork("DeltaHarmonica", Modifier.size(72.dp), 14.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                                SectionTitle(stringResource(R.string.library_empty))
                                SupportingText(stringResource(R.string.library_first_song))
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                            verticalArrangement = Arrangement.spacedBy(Spacing.small),
                        ) {
                            PrimaryButton(stringResource(R.string.library_import_track), onImport)
                            SecondaryAction(onOnline, Modifier.testTag("library/online")) { Text(stringResource(R.string.online_library_title)) }
                        }
                    }
                }
            }
            items(visible, key = SongLibraryItem::id) { item ->
                LibraryRow(
                    item = item,
                    current = workspace.songId == item.id,
                    favorited = isFavorite(item),
                    unavailable = item.id in problems,
                    editable = canEdit,
                    onSelect = { select(item, "list") },
                    onActions = { showActions(item, it) },
                )
            }
            item(key = "navigation-tail") {
                Spacer(Modifier.padding(LocalNavigationBarSpace.current.hidden))
            }
        }
    }
    val target = byId[actionsId]
    val show = menuOpen && isCurrentEntry && target != null
    val left = menuPoint.x < LocalWindowInfo.current.containerSize.width / 2f
    val start = left == (LocalLayoutDirection.current == LayoutDirection.Ltr)
    // Keep the host composed across both edges so the spring can return to the touch.
    Box(Modifier.fillMaxSize().padding(LocalNavigationBarSpace.current.dock).padding(LocalStudioGutters.current)) {
        GlassPopup(
            show = show,
            onDismissRequest = { menuOpen = false },
            anchorBounds = Rect(menuPoint, menuPoint),
            backdrop = menuBackdrop,
            horizontalAlignment = if (start) Alignment.Start else Alignment.End,
            modifier = Modifier.testTag("library/track-popup"),
        ) {
            val item = target ?: return@GlassPopup
            val open by rememberUpdatedState(menuOpen)
            DisposableEffect(item.id) {
                onDispose { if (!open && actionsId == item.id) actionsId = null }
            }
            GlassPopupItem(
                text = stringResource(R.string.nav_player),
                modifier = Modifier.testTag("library/action-open"),
                enabled = show && item.id !in problems && (canEdit || workspace.songId == item.id),
                onClick = {
                    if (!show) return@GlassPopupItem
                    menuOpen = false
                    select(item, "list")
                },
            )
            val favorite = isFavorite(item)
            val favoriteResult = stringResource(if (favorite) R.string.library_unfavorited else R.string.library_favorited)
            GlassPopupItem(
                text = stringResource(if (favorite) R.string.game_music_unfavorite else R.string.game_music_favorite),
                enabled = show && canEdit,
                onClick = {
                    if (!show || !canEdit) return@GlassPopupItem
                    menuOpen = false
                    error = null
                    model.toggleSongFavorite(item, musicPreferences) {
                        error = it
                        if (it == null && !menuOpen) feedback?.show(favoriteResult)
                    }
                },
            )
            GlassPopupItem(
                text = stringResource(R.string.library_rename),
                enabled = show && canEdit,
                onClick = {
                    if (!show || !canEdit) return@GlassPopupItem
                    menuOpen = false
                    renameText.setTextAndPlaceCursorAtEnd(item.displayName)
                    renameId = item.id
                },
            )
            GlassPopupItem(
                text = stringResource(R.string.library_delete_track),
                enabled = show && canEdit,
                onClick = {
                    if (!show || !canEdit) return@GlassPopupItem
                    menuOpen = false
                    deleteId = item.id
                },
            )
        }
    }
    ProductSheet(stringResource(R.string.library_filters), { filters = false }, show = filters) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            StudioSwitchPreference(
                favoritesOnly,
                { if (filters) favoritesOnly = it },
                stringResource(R.string.library_favorites_only),
                enabled = filters,
                modifier = Modifier.testTag("library/favorites-only"),
            )
            val sources = listOf(null) + SongSourceType.entries
            val sourceNames = sources.map { stringResource(it?.let(::sourceLabel) ?: R.string.library_source_all) }
            OverlayDropdownPreference(
                sourceNames,
                sources.indexOf(source),
                stringResource(R.string.library_filter_source),
                enabled = filters,
                onSelectedIndexChange = { if (filters) source = sources[it] },
            )
            val sortNames = SongSort.entries.map {
                stringResource(
                    when (it) {
                        SongSort.IMPORTED -> R.string.library_sort_imported
                        SongSort.NAME -> R.string.library_sort_name
                        SongSort.RECENT -> R.string.library_sort_recent
                    },
                )
            }
            OverlayDropdownPreference(
                sortNames,
                sort.ordinal,
                stringResource(R.string.library_filter_order),
                enabled = filters,
                onSelectedIndexChange = { if (filters) sort = SongSort.entries[it] },
            )
        }
    }
    ModalSlot(byId[renameId]) { item, show, onDismissFinished ->
        ProductDialog(
            stringResource(R.string.library_rename_track),
            { renameId = null },
            stringResource(R.string.action_save),
            {
                if (renameId != item.id) return@ProductDialog
                renameId = null
                model.renameSong(item.id, name) { failure ->
                    error = failure
                    notice = if (failure == null) R.string.library_renamed else 0
                }
            },
            enabled = show && canEdit && name.isNotBlank(),
            show = show,
            onDismissFinished = onDismissFinished,
        ) {
            TextField(
                state = renameText,
                enabled = show,
                modifier = Modifier.fillMaxWidth().testTag("library/rename-input"),
                lineLimits = TextFieldLineLimits.SingleLine,
                label = stringResource(R.string.library_sort_name),
            )
        }
    }
    ModalSlot(byId[deleteId]) { item, show, onDismissFinished ->
        ProductDialog(
            stringResource(R.string.library_delete_question),
            { deleteId = null },
            stringResource(R.string.library_delete),
            {
                if (deleteId != item.id) return@ProductDialog
                deleteId = null
                model.deleteSong(item.id) { failure ->
                    error = failure
                    notice = if (failure == null) R.string.library_deleted else 0
                }
            },
            enabled = show && canEdit,
            show = show,
            onDismissFinished = onDismissFinished,
        ) { SupportingText(stringResource(R.string.library_delete_detail, item.displayName)) }
    }
}

@Composable
internal fun rememberLibraryPlaybackIdle(): Boolean {
    val idle = remember {
        PlaybackPreparation.progress.map { progress ->
            playbackControls(
                progress,
                PlaybackPreparation.activeRunner != null,
                PlaybackPreparation.cancelPendingStart != null,
            ).canStart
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
    favorited: Boolean,
    unavailable: Boolean,
    editable: Boolean,
    onSelect: () -> Unit,
    onActions: (Offset) -> Unit,
) {
    val colors = StudioTheme.colorScheme
    val title = item.displayTitle()
    val rowShape = RoundedCornerShape(12.dp)
    val rowInteraction = remember { MutableInteractionSource() }
    val anchor = remember { TrackMenuAnchor() }
    val more = remember { TrackMenuAnchor() }
    val rowEnabled = (editable || current) && !unavailable
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (current) Modifier.background(colors.primaryContainer.copy(alpha = 0.26f), rowShape)
                    .padding(start = 6.dp)
                else Modifier,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = maxOf(62.dp, Spacing.touchTarget))
                .then(anchor.modifier)
                .hyperPress(rowInteraction, enabled = rowEnabled, pressedScale = 0.985f)
                .clip(rowShape)
                .combinedClickable(
                    interactionSource = rowInteraction,
                    indication = studioPressIndication(),
                    enabled = rowEnabled,
                    role = Role.Button,
                    onLongClickLabel = stringResource(R.string.library_track_actions, title),
                    onLongClick = { onActions(anchor.point()) },
                    onClick = onSelect,
                )
                .semantics { selected = current }
                .padding(vertical = Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.item),
        ) {
            MusicArtwork(item.id, Modifier.size(44.dp), 12.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    title,
                    style = StudioTypography.titleMedium.copy(
                        lineBreak = LineBreak.Paragraph,
                        fontWeight = if (current) FontWeight.Bold else FontWeight.SemiBold,
                    ),
                    color = if (current) colors.primary else colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (unavailable) {
                    SupportingText(stringResource(R.string.library_record_error), maxLines = 2, error = true)
                } else {
                    val source = stringResource(sourceLabel(item.sourceType))
                    val metadata = trackMetadata(item)
                    val saved = if (favorited) stringResource(R.string.library_favorited) else null
                    Text(
                        listOfNotNull(saved, source, metadata).joinToString(" · "),
                        style = StudioTypography.value,
                        color = colors.onSurfaceSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        MusicIconButton(
            ProductIcon.More,
            stringResource(R.string.library_track_actions, title),
            { onActions(more.point()) },
            more.modifier.testTag("library/actions/${item.id}"),
            foreground = colors.onSurfaceSecondary,
        )
    }
    LibraryDivider()
}

@Composable
private fun LibraryDivider() {
    val pixel = with(LocalDensity.current) { 1.toDp() }
    HorizontalDivider(thickness = pixel)
}

// Observe the press without taking slop, cancellation or haptics from combinedClickable.
private class TrackMenuAnchor {
    private var layout: LayoutCoordinates? = null
    private var down: Offset? = null
    val modifier = Modifier.onGloballyPositioned { layout = it }.pointerInput(this) {
        awaitEachGesture {
            val press = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            down = layout?.takeIf { it.isAttached }?.localToWindow(press.position)
        }
    }

    fun point(): Offset {
        val touch = down
        down = null
        if (touch != null) return touch
        val node = layout?.takeIf { it.isAttached } ?: return Offset.Zero
        return node.localToWindow(Offset(node.size.width / 2f, node.size.height / 2f))
    }
}
