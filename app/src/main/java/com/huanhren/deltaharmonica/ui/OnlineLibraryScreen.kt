package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.message.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.midi.MonophonyPolicy
import com.huanhren.deltaharmonica.midi.SongCompatibility
import com.huanhren.deltaharmonica.midi.SongCompatibilityReport
import com.huanhren.deltaharmonica.model.InstrumentLayout
import com.huanhren.deltaharmonica.online.AzureApi
import com.huanhren.deltaharmonica.online.OnlineLibraryException
import com.huanhren.deltaharmonica.online.HydraFeed
import com.huanhren.deltaharmonica.online.HydraTiming
import com.huanhren.deltaharmonica.online.CatalogPager
import com.huanhren.deltaharmonica.online.CatalogRequest
import com.huanhren.deltaharmonica.online.OnlineCatalog
import com.huanhren.deltaharmonica.online.OnlineEntry
import com.huanhren.deltaharmonica.online.OnlineScore
import com.huanhren.deltaharmonica.online.OnlineSort
import com.huanhren.deltaharmonica.online.OnlineSource
import com.huanhren.deltaharmonica.online.searchOnlineEntries
import com.huanhren.deltaharmonica.overlay.MusicCenterPreferences
import com.huanhren.deltaharmonica.ui.theme.LocalDeviceDensity
import com.huanhren.deltaharmonica.ui.theme.LocalStudioGutters
import com.huanhren.deltaharmonica.ui.theme.ModalSlot
import com.huanhren.deltaharmonica.ui.theme.PrimaryButton
import com.huanhren.deltaharmonica.ui.theme.ProductCard
import com.huanhren.deltaharmonica.ui.theme.ProductSheet
import com.huanhren.deltaharmonica.ui.theme.SecondaryAction
import com.huanhren.deltaharmonica.ui.theme.SectionTitle
import com.huanhren.deltaharmonica.ui.theme.Spacing
import com.huanhren.deltaharmonica.ui.theme.StudioBadge
import com.huanhren.deltaharmonica.ui.theme.StudioTheme
import com.huanhren.deltaharmonica.ui.theme.SupportingText
import com.huanhren.deltaharmonica.ui.theme.TextAction
import com.huanhren.deltaharmonica.ui.theme.minimumToolbarDensity
import com.huanhren.deltaharmonica.ui.theme.studioMotionEnabled
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.items
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import java.text.NumberFormat

private const val PAGE_SIZE = 30
private typealias OnlineProgress = (Long, Long?) -> Unit
private typealias LoadOnlineDetail = suspend (OnlineEntry, Boolean, OnlineProgress) -> OnlineScore
private typealias InspectOnlineScore = suspend (OnlineScore, OnlineConversionOptions) -> SongCompatibilityReport
private typealias PrepareOnlineSong = suspend (
    OnlineEntry, OnlineScore?, Boolean, Boolean, (OnlineSongStage) -> Unit, OnlineProgress, OnlineConversionOptions?,
) -> Unit

internal data class OnlineDownloadStatus(val revision: Long, val options: OnlineConversionOptions)

@Composable
internal fun OnlineLibraryScreen(
    model: AppViewModel,
    layout: InstrumentLayout?,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    isCurrentEntry: Boolean,
) {
    val songs by model.songs.items.collectAsStateWithLifecycle()
    val problems by model.songs.problems.collectAsStateWithLifecycle()
    val localLoading by model.libraryLoading.collectAsStateWithLifecycle()
    val busy by model.libraryBusy.collectAsStateWithLifecycle()
    val imports by model.imports.state.collectAsStateWithLifecycle()
    val canStart = rememberLibraryPlaybackIdle()
    val context = LocalContext.current.applicationContext
    val musicPreferences = model.musicPreferences ?: remember(context) { MusicCenterPreferences(context) }
    val favorites by musicPreferences.favoriteEntries.collectAsStateWithLifecycle()
    val workspace = model.midiWorkspace
    val defaultOptions = OnlineConversionOptions(workspace.candidatePolicy, workspace.candidateTranspose)
    val downloaded = remember(songs, problems, defaultOptions) {
        buildMap<String, OnlineDownloadStatus> {
            for (item in songs) {
                val source = item.online ?: continue
                if (item.id in problems) continue
                val policy = MonophonyPolicy.entries.firstOrNull { it.name == item.monophonyPolicy } ?: defaultOptions.policy
                val options = OnlineConversionOptions(policy, source.userTranspose)
                for (id in source.remoteIds) {
                    val revision = source.revision(id) ?: continue
                    val current = get(id)
                    if (current == null || revision > current.revision) put(id, OnlineDownloadStatus(revision, options))
                }
            }
        }
    }
    val source by musicPreferences.source.collectAsStateWithLifecycle()
    val appOpening by model.onlineLibrary.appOpenings.collectAsStateWithLifecycle()
    val timings by model.onlineLibrary.timings.collectAsStateWithLifecycle()
    key(source) {
        OnlineLibraryContent(
            azure = model.onlineLibrary.azure,
            appOpening = appOpening,
            timings = timings,
            source = source,
            onSource = musicPreferences::selectSource,
            downloaded = downloaded,
            favorites = favorites,
            onToggleFavorite = musicPreferences::toggleFavorite,
            localLoading = localLoading,
            defaultOptions = defaultOptions,
            canPrepare = canStart && !busy && !imports.active && !workspace.confirmPlayback && !workspace.stateDialog,
            loadCatalog = { force -> model.onlineLibrary.catalog(source, force) },
            loadPage = remember<(suspend (CatalogRequest, Boolean) -> OnlineCatalog)?>(model, source) {
                if (source == OnlineSource.PRECISION) null
                else { request, force -> model.onlineLibrary.page(source, request, force) }
            },
            loadDetail = model.onlineLibrary::detail,
            clearCache = model.onlineLibrary::clearCache,
            prepare = { entry, score, play, update, stage, receive, options ->
                model.prepareOnlineSong(entry, score, layout, play, stage, receive, update, options)
            },
            inspect = { score, options -> model.inspectOnlineSong(score, layout, options) },
            onBack = onBack,
            onPlay = onPlay,
            isCurrentEntry = isCurrentEntry,
        )
    }
}

@Composable
internal fun OnlineLibraryContent(
    downloaded: Map<String, OnlineDownloadStatus>,
    canPrepare: Boolean,
    loadCatalog: suspend (Boolean) -> OnlineCatalog,
    loadDetail: LoadOnlineDetail,
    clearCache: suspend () -> Unit,
    prepare: PrepareOnlineSong,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    localLoading: Boolean = false,
    defaultOptions: OnlineConversionOptions = OnlineConversionOptions(MonophonyPolicy.HIGHEST_NOTE, 0),
    inspect: InspectOnlineScore? = null,
    favorites: Map<String, OnlineEntry> = emptyMap(),
    onToggleFavorite: ((OnlineEntry) -> Boolean)? = null,
    isCurrentEntry: Boolean = true,
    source: OnlineSource = OnlineSource.AZURE,
    onSource: ((OnlineSource) -> Unit)? = null,
    loadPage: (suspend (CatalogRequest, Boolean) -> OnlineCatalog)? = null,
    appOpening: Long = 0L,
    timings: List<HydraTiming> = emptyList(),
    azure: AzureApi? = null,
) {
    val scope = rememberCoroutineScope()
    val pager = remember(scope, loadPage) { loadPage?.let { CatalogPager(scope, it) } }
    val paging = pager?.state?.collectAsStateWithLifecycle()?.value
    var feed by rememberSaveable { mutableStateOf(HydraFeed.LATEST) }
    var localCatalog by remember { mutableStateOf<OnlineCatalog?>(null) }
    val catalog = paging?.catalog ?: localCatalog
    var loading by remember { mutableStateOf(pager == null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var cacheCleared by remember { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<OnlineEntry?>(null) }
    val searchText = rememberTextFieldState()
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(OnlineSort.NEWEST) }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var limit by rememberSaveable { mutableIntStateOf(PAGE_SIZE) }
    val listState = rememberLazyListState()
    val detail = selected ?: selectedId?.let { id ->
        catalog?.entries?.firstOrNull { it.id == id } ?: favorites[id]
    }
    val favoriteRows = remember(favorites) { favorites.values.toList().asReversed() }
    val entries = if (favoritesOnly) favoriteRows else catalog?.entries.orEmpty()
    val needle = searchText.text.toString().trim()
    val paged = pager != null && !favoritesOnly
    val activeFeed = feed.takeIf { paged && source.hasCharts }
    val chart = activeFeed?.window != null
    val remoteQuery = if (activeFeed == HydraFeed.LATEST) needle else ""
    val localQuery = if (activeFeed == HydraFeed.LATEST) "" else needle
    LaunchedEffect(pager, paged, activeFeed, remoteQuery) {
        if (paged) pager.select(activeFeed ?: HydraFeed.LATEST, remoteQuery, debounce = remoteQuery.isNotEmpty())
    }
    var lastOpening by remember { mutableStateOf(appOpening) }
    LaunchedEffect(appOpening) {
        if (lastOpening != appOpening && activeFeed != null && detail == null && isCurrentEntry) {
            pager?.retryAfterReopen()
        }
        lastOpening = appOpening
    }
    val visibleSort = when {
        chart -> OnlineSort.NEWEST
        !source.hasCharts && !favoritesOnly && sort == OnlineSort.DIFFICULTY -> OnlineSort.NEWEST
        else -> sort
    }
    // Keep the last completed rows while a new filter runs. Restart the producer,
    // not the state or list, and never reuse rows across catalogs or favorites.
    val catalogKey = remember(entries) { Any() }
    val filterTag = tag
    val groupKey = if (paged) activeFeed ?: source else catalogKey
    val results by key(groupKey, favoritesOnly) {
        val unfiltered = localQuery.isEmpty() && filterTag == null && visibleSort == OnlineSort.NEWEST
        produceState<List<OnlineEntry>?>(if (unfiltered) entries else null, catalogKey, localQuery, filterTag, visibleSort) {
            value = if (unfiltered) entries else withContext(Dispatchers.Default) {
                searchOnlineEntries(entries, localQuery, filterTag, visibleSort)
            }
        }
    }
    val tags by key(groupKey, favoritesOnly, catalog != null) {
        produceState<List<String>?>(null, catalogKey) {
            if (favoritesOnly || catalog != null) {
                value = withContext(Dispatchers.Default) {
                    entries.asSequence().flatMap { it.tags }.distinct().sorted().toList()
                }
            }
        }
    }
    // Delay invalidation until the restored catalog and its tags are both available.
    LaunchedEffect(tags, tag) {
        val known = tags ?: return@LaunchedEffect
        if (tag != null && tag !in known) tag = null
    }

    fun resetPage() {
        limit = PAGE_SIZE
        listState.requestScrollToItem(0)
    }

    LaunchedEffect(searchText) {
        snapshotFlow { searchText.text.toString() }.drop(1).collect { resetPage() }
    }

    suspend fun refresh(force: Boolean) {
        if (force && (loading || pager?.state?.value?.loading == true || favoritesOnly)) return
        if (pager != null) {
            cacheCleared = false
            error = null
            pager.select(activeFeed ?: HydraFeed.LATEST, remoteQuery, force)
            return
        }
        loading = true
        cacheCleared = false
        error = null
        try {
            val result = loadCatalog(force)
            localCatalog = result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { if (pager == null) refresh(false) }

    val closeDetail = {
        selected = null
        selectedId = null
    }
    BackHandler(enabled = isCurrentEntry && detail != null, onBack = closeDetail)

    Box(Modifier.fillMaxSize().background(StudioTheme.colorScheme.background).testTag("online/library"),
        contentAlignment = Alignment.TopCenter) {
        if (detail != null) {
            key(detail.id) {
                OnlineDetailScreen(detail, downloaded[detail.id], localLoading, canPrepare,
                    defaultOptions, loadDetail, prepare, closeDetail, onPlay, inspect,
                    detail.id in favorites, onToggleFavorite, azure?.takeIf { OnlineSource.fromId(detail.id) == OnlineSource.AZURE })
            }
        } else {
            val keyboard = LocalSoftwareKeyboardController.current
            val focus = LocalFocusManager.current
            var menuOpen by remember(source) { mutableStateOf(false) }
            OnlineCatalogScreen(
                timings = timings,
                menuOpen = menuOpen,
                onMenuChange = { menuOpen = it },
                source = source,
                onSource = onSource,
                catalog = catalog.takeUnless { favoritesOnly },
                feed = activeFeed,
                onFeed = { next ->
                    if (next != feed) {
                        keyboard?.hide()
                        focus.clearFocus()
                        searchText.setTextAndPlaceCursorAtEnd("")
                        tag = null
                        sort = OnlineSort.NEWEST
                        cacheCleared = false
                        error = null
                        feed = next
                        resetPage()
                    }
                },
                error = (error ?: paging?.error).takeUnless { favoritesOnly },
                loading = (loading || paging?.loading == true) && !favoritesOnly,
                appending = paging?.appending == true && !favoritesOnly,
                onNextPage = { retry -> pager?.more(retry) },
                cacheCleared = cacheCleared && !favoritesOnly,
                favoritesOnly = favoritesOnly,
                onFavorites = onToggleFavorite?.let {
                    { enabled ->
                        if (favoritesOnly != enabled) {
                            favoritesOnly = enabled
                            tag = null
                            resetPage()
                        }
                    }
                },
                results = results, tags = tags.orEmpty(),
                downloadedIds = downloaded.keys, searchText = searchText, tag = tag, sort = visibleSort,
                limit = if (paged) Int.MAX_VALUE else limit, listState = listState,
                onTag = { tag = it; resetPage() },
                onSort = { sort = it; resetPage() },
                onMore = { limit += PAGE_SIZE },
                onSelect = {
                    keyboard?.hide()
                    focus.clearFocus()
                    selected = it
                    selectedId = it.id
                },
                onRefresh = { scope.launch { refresh(true) } },
                onClear = {
                    if (!loading) scope.launch {
                        loading = true
                        error = null
                        try {
                            clearCache()
                            pager?.clear()
                            localCatalog = null
                            cacheCleared = true
                            limit = PAGE_SIZE
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure
                        } finally {
                            loading = false
                        }
                    }
                },
                onBack = onBack,
            )
        }
    }
}

@Composable
internal fun Modifier.onlineRow() = heightIn(min = Spacing.touchTarget)
    .clip(RoundedCornerShape(Spacing.item))

@Composable
internal fun OnlinePage(
    title: String,
    onBack: () -> Unit,
    expandTitle: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    pullRefresh: (() -> Unit)? = null,
    refreshing: Boolean = false,
    refreshFailed: Boolean = false,
    content: @Composable (Modifier, PaddingValues) -> Unit,
) {
    val windowHeight = with(LocalDeviceDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val expandable = expandTitle && windowHeight >= 480.dp && onlineMotionEnabled()
    val scroll = if (expandable) MiuixScrollBehavior() else null
    val gutters = LocalStudioGutters.current
    val background = StudioTheme.colorScheme.background
    Scaffold(
        modifier = Modifier.widthIn(max = 880.dp).fillMaxSize(),
        containerColor = background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            CompositionLocalProvider(LocalDensity provides minimumToolbarDensity(TopAppBarDefaults.CollapsedHeight)) {
                TopAppBar(title = title, color = background, expandable = expandable, scrollBehavior = scroll,
                    defaultWindowInsetsPadding = false, navigationIcon = {
                        OnlineIconButton(ProductIcon.Back, stringResource(R.string.action_back), onBack,
                            Modifier.testTag("online/back"))
                    }, actions = actions)
            }
        },
    ) { inset ->
        val nestedScroll = if (scroll == null) Modifier else Modifier.nestedScroll(scroll.nestedScrollConnection)
        val page = Modifier.fillMaxSize().padding(inset)
        val padding = PaddingValues(start = Spacing.page, end = Spacing.page, top = Spacing.small,
            bottom = Spacing.section + gutters.calculateBottomPadding())
        if (pullRefresh != null && onlineMotionEnabled()) {
            PullToRefresh(
                isRefreshing = refreshing,
                onRefresh = pullRefresh,
                modifier = page,
                topAppBarScrollBehavior = scroll,
                color = StudioTheme.colorScheme.primary,
                refreshTexts = listOf(
                    stringResource(R.string.online_pull),
                    stringResource(R.string.online_release),
                    stringResource(R.string.online_loading_catalog),
                    stringResource(if (refreshFailed) R.string.online_refresh_failed else R.string.online_refreshed),
                ),
            ) { content(Modifier.fillMaxSize().then(nestedScroll), padding) }
        } else {
            content(page.then(nestedScroll), padding)
        }
    }
}

@Composable
internal fun OnlineIconButton(icon: ProductIcon, label: String, onClick: () -> Unit, modifier: Modifier) {
    val rtlBack = icon == ProductIcon.Back && LocalLayoutDirection.current == LayoutDirection.Rtl
    IconButton(onClick = onClick, modifier = modifier.size(Spacing.touchTarget).semantics { contentDescription = label }) {
        ProductGlyph(icon, StudioTheme.colorScheme.onSurface,
            Modifier.size(22.dp).scale(scaleX = if (rtlBack) -1f else 1f, scaleY = 1f))
    }
}

private data class PrepareAction(val play: Boolean, val update: Boolean = false, val refreshDetail: Boolean = false)

@Composable
private fun OnlineDetailScreen(
    entry: OnlineEntry,
    local: OnlineDownloadStatus?,
    localLoading: Boolean,
    canPrepare: Boolean,
    defaultOptions: OnlineConversionOptions,
    loadDetail: LoadOnlineDetail,
    prepare: PrepareOnlineSong,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    inspect: InspectOnlineScore?,
    favorite: Boolean,
    onToggleFavorite: ((OnlineEntry) -> Boolean)?,
    azure: AzureApi?,
) {
    val scope = rememberCoroutineScope()
    val downloaded = local != null
    val retired = OnlineSource.fromId(entry.id) == null
    val stats = azure?.stats?.collectAsStateWithLifecycle()?.value?.get(entry.id)
    val quota = azure?.quota?.collectAsStateWithLifecycle()?.value
    var expired by remember(quota) { mutableStateOf(false) }
    LaunchedEffect(quota) {
        if (quota != null) {
            kotlinx.coroutines.delay((quota.resetAt - System.currentTimeMillis()).coerceAtLeast(0))
            expired = true
        }
    }
    val limited = quota != null && !expired
    var liking by remember { mutableStateOf(false) }
    var likeFailure by remember { mutableStateOf(false) }
    LaunchedEffect(entry.id, azure) {
        if (azure != null && stats == null) {
            try { azure.metadata(entry.id) } catch (_: OnlineLibraryException) { /* Offline songs still play. */ }
        }
    }
    val feedback = LocalStudioFeedback.current
    val saved = stringResource(if (downloaded) R.string.online_downloaded else R.string.game_music_saved_done)
    val favoriteResult = stringResource(if (favorite) R.string.library_unfavorited else R.string.library_favorited)
    var favoriteError by remember { mutableStateOf(false) }
    val baseline = local?.options ?: defaultOptions
    var customPolicy by rememberSaveable { mutableStateOf<MonophonyPolicy?>(null) }
    var customTranspose by rememberSaveable { mutableStateOf<Int?>(null) }
    val chosen = OnlineConversionOptions(customPolicy ?: baseline.policy, customTranspose ?: baseline.transpose)
    var editing by remember { mutableStateOf<OnlineConversionOptions?>(null) }
    var detail by remember { mutableStateOf<OnlineScore?>(null) }
    var fetchedUpdate by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf<OnlineSongStage?>(null) }
    var transferPercent by remember { mutableStateOf<Int?>(null) }
    var actionError by remember { mutableStateOf<Exception?>(null) }
    var failedAction by remember { mutableStateOf<PrepareAction?>(null) }
    val compatibility by produceState<SongCompatibilityReport?>(null, detail, chosen) {
        value = null
        val score = detail
        if (inspect != null && score != null) value = inspect(score, chosen)
    }

    fun run(action: PrepareAction) {
        val fetch = action.refreshDetail || (!downloaded && detail == null) ||
            (azure != null && action.update && !fetchedUpdate)
        if (!canPrepare || stage != null || localLoading || limited && fetch) return
        val options = chosen.takeUnless { it == baseline }
        actionError = null
        failedAction = null
        transferPercent = null
        stage = when {
            fetch || action.update && azure == null -> OnlineSongStage.DOWNLOADING
            downloaded -> OnlineSongStage.ACTIVATING
            else -> OnlineSongStage.CONVERTING
        }
        scope.launch {
            try {
                if (fetch) {
                    detail = loadDetail(entry, action.refreshDetail || action.update) { read, total ->
                        transferPercent = downloadPercent(read, total)
                    }
                    fetchedUpdate = action.update
                }
                val payload = detail.takeUnless { azure != null && downloaded && !action.update }
                prepare(payload?.entry ?: entry, payload, action.play, action.update, { stage = it },
                    { read, total -> transferPercent = downloadPercent(read, total) }, options)
                if (action.update) fetchedUpdate = false
                if (action.play) onPlay() else feedback?.show(saved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                actionError = failure
                failedAction = action.copy(
                    refreshDetail = azure == null && !action.update && (action.refreshDetail || stage == OnlineSongStage.CONVERTING),
                )
            } finally {
                stage = null
            }
        }
    }

    val current = detail?.entry ?: entry
    val ready = canPrepare && stage == null && !localLoading
    OnlinePage(stringResource(R.string.online_score_details), onBack) { page, padding ->
        LazyColumn(page.testTag("online/details"), contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(Spacing.item)) {
            item(key = "title") {
                ProductCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.item),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MusicArtwork(entry.id, Modifier.size(84.dp), corner = 14.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                            Text(
                                current.title,
                                Modifier.semantics { heading() },
                                style = StudioTheme.typography.headlineMedium.copy(lineBreak = LineBreak.Heading),
                            )
                            if (current.composer.isNotBlank()) SupportingText(current.composer)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (current.durationMs > 0) StudioBadge(musicDuration(current.durationMs))
                                if (current.bpm > 0) StudioBadge(stringResource(R.string.online_bpm_value, onlineBpm(current.bpm)))
                                if (current.difficulty > 0) StudioBadge(onlineDifficulty(current.difficulty))
                            }
                        }
                    }
                }
            }
            detail?.takeIf { it.stale }?.let { cached ->
                item(key = "cached-detail") {
                    OnlineNotice(stringResource(R.string.online_cached_details),
                        cached.staleReason ?: stringResource(R.string.online_cached_details_hint))
                }
            }
            stage?.let { step ->
                item(key = "transfer") {
                    val label = when (step) {
                        OnlineSongStage.DOWNLOADING -> R.string.online_downloading
                        OnlineSongStage.CONVERTING -> R.string.online_converting
                        OnlineSongStage.SAVING -> R.string.online_saving
                        OnlineSongStage.ACTIVATING -> R.string.online_activating
                    }
                    OnlineTransfer(stringResource(label), transferPercent.takeIf { step == OnlineSongStage.DOWNLOADING })
                }
            }
            actionError?.let { failure ->
                item(key = "transfer-error") {
                    OnlineNotice(stringResource(R.string.online_transfer_error), onlineErrorMessage(failure), error = true) {
                        if ((failure as? OnlineSongException)?.code == MessageCode.AZURE_OFFLINE_UNREADABLE && !limited) {
                            SecondaryAction(onClick = { run(PrepareAction(play = false, update = true)) }, enabled = ready) {
                                Text(stringResource(R.string.azure_download_again))
                            }
                        }
                        failedAction?.takeUnless { limited && !downloaded }?.let { action ->
                            SecondaryAction(onClick = { run(action) }, modifier = Modifier.testTag("online/retry-transfer"), enabled = ready) {
                                Text(stringResource(R.string.retry))
                            }
                        }
                    }
                }
            }
            item(key = "actions") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    if (downloaded) {
                        Text(stringResource(R.string.online_available_offline), Modifier.testTag("online/downloaded")
                            .semantics { liveRegion = LiveRegionMode.Polite },
                            color = StudioTheme.colorScheme.primary, style = StudioTheme.typography.labelLarge)
                    }
                    if (azure != null) {
                        SupportingText(stringResource(R.string.azure_local))
                        if (stats != null) {
                            SupportingText(stringResource(R.string.azure_counts, stats.downloadCount, stats.playCount, stats.likeCount))
                            SecondaryAction(enabled = !liking, modifier = Modifier.testTag("online/like"), onClick = {
                                liking = true
                                likeFailure = false
                                scope.launch {
                                    try { azure.setLiked(entry.id, !stats.likedByMe) }
                                    catch (_: OnlineLibraryException) { likeFailure = true }
                                    finally { liking = false }
                                }
                            }) { Text(stringResource(if (stats.likedByMe) R.string.azure_liked else R.string.azure_like_action)) }
                            if (likeFailure) SupportingText(stringResource(R.string.azure_like_error), error = true)
                        }
                        if (limited && actionError == null) {
                            SupportingText(stringResource(R.string.azure_quota, quota.used, quota.limit,
                                java.text.DateFormat.getDateTimeInstance().format(java.util.Date(quota.resetAt))))
                        }
                    }
                    if (retired) SupportingText(stringResource(R.string.online_retired))
                    if (!retired || downloaded) OnlineDetailActions(downloaded, !limited && !retired && local != null && local.revision < maxOf(entry.updatedAt, current.updatedAt),
                        ready && (downloaded || !limited), ::run)
                    if (!canPrepare && stage == null) SupportingText(stringResource(R.string.online_play_blocked))
                }
            }
            item(key = "conversion") {
                ProductCard {
                    ArrowPreference(
                        title = stringResource(R.string.online_conversion_options),
                        summary = stringResource(
                            R.string.online_conversion_summary,
                            stringResource(onlinePolicyLabel(chosen.policy)),
                            stringResource(R.string.import_transpose, chosen.transpose),
                        ),
                        modifier = Modifier.onlineRow().testTag("online/conversion-options"),
                        insideMargin = PaddingValues(vertical = Spacing.small),
                        enabled = canPrepare && stage == null,
                        onClick = { editing = chosen },
                    )
                    if (onToggleFavorite != null) {
                        HorizontalDivider(thickness = Dp.Hairline)
                        BasicComponent(
                            title = stringResource(if (favorite) R.string.game_music_unfavorite else R.string.game_music_favorite),
                            modifier = Modifier.onlineRow().testTag("online/favorite"),
                            insideMargin = PaddingValues(vertical = Spacing.small),
                            role = Role.Button,
                            onClick = {
                                favoriteError = !onToggleFavorite(current)
                                if (!favoriteError) feedback?.show(favoriteResult)
                            },
                        )
                        if (favoriteError) {
                            SupportingText(
                                stringResource(R.string.favorite_read_error),
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                error = true,
                            )
                        }
                    }
                }
            }
            if (inspect != null && detail != null) item(key = "compatibility") {
                ProductCard {
                    val report = compatibility
                    if (report == null) {
                        SupportingText(stringResource(R.string.score_compatibility_checking))
                    } else {
                        val invalid = report.status == SongCompatibility.INCOMPATIBLE
                        StudioBadge(stringResource(report.status.label()), accent = !invalid, error = invalid)
                        report.errors.forEach { SupportingText(musicDiagnostic(it), error = true) }
                        if (report.unmappedCount > 0) {
                            SupportingText(pluralStringResource(R.plurals.score_unmapped, report.unmappedCount, report.unmappedCount), error = true)
                        }
                    }
                }
            }
            item(key = "metadata") { ProductCard { OnlineDetails(current) } }
        }
    }
    ModalSlot(editing) { draft, show, onDismissFinished ->
        OnlineConversionSheet(
            draft = draft,
            baseline = baseline,
            downloaded = downloaded,
            show = show,
            onDismissFinished = onDismissFinished,
            onChange = { if (editing != null) editing = it },
            onDismiss = { editing = null },
            onApply = {
                customPolicy = draft.policy.takeUnless { draft == baseline }
                customTranspose = draft.transpose.takeUnless { draft == baseline }
                editing = null
            },
        )
    }
}

@Composable
private fun OnlineDetailActions(
    downloaded: Boolean,
    updateAvailable: Boolean,
    ready: Boolean,
    onAction: (PrepareAction) -> Unit,
) {
    val primary: @Composable (Modifier) -> Unit = { modifier ->
        PrimaryButton(stringResource(if (downloaded) R.string.online_play else R.string.online_download_play),
            { onAction(PrepareAction(play = true)) }, modifier.testTag("online/play"), enabled = ready)
    }
    if (downloaded && !updateAvailable) {
        primary(Modifier.fillMaxWidth())
        return
    }
    val secondary: @Composable (Modifier) -> Unit = { modifier ->
        val tag = if (downloaded) "online/update" else "online/download"
        SecondaryAction(onClick = { onAction(PrepareAction(play = false, update = downloaded)) },
            modifier = modifier.testTag(tag), enabled = ready) {
            Text(stringResource(if (downloaded) R.string.online_download_update else R.string.online_download_only))
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 360.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                primary(Modifier.weight(1f))
                secondary(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                primary(Modifier.fillMaxWidth())
                secondary(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun OnlineConversionSheet(
    draft: OnlineConversionOptions,
    baseline: OnlineConversionOptions,
    downloaded: Boolean,
    show: Boolean = true,
    onDismissFinished: () -> Unit = {},
    onChange: (OnlineConversionOptions) -> Unit,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
) {
    ProductSheet(
        stringResource(R.string.online_conversion_options),
        onDismiss,
        show = show,
        onDismissFinished = onDismissFinished,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.item)) {
            SectionTitle(stringResource(R.string.import_monophony))
            Column(Modifier.selectableGroup()) {
                for (policy in MonophonyPolicy.entries) {
                    RadioButtonPreference(
                        title = stringResource(onlinePolicyLabel(policy)),
                        selected = draft.policy == policy,
                        enabled = show,
                        onClick = { if (show) onChange(draft.copy(policy = policy)) },
                        modifier = Modifier.onlineRow(),
                        insideMargin = PaddingValues(horizontal = Spacing.item, vertical = Spacing.small),
                    )
                }
            }
            HorizontalDivider(thickness = Dp.Hairline)
            QuantityControl(
                stringResource(R.string.import_transpose_label),
                stringResource(R.string.import_transpose, draft.transpose),
                show && draft.transpose > -24,
                show && draft.transpose < 24,
                { if (show) onChange(draft.copy(transpose = draft.transpose - 1)) },
                { if (show) onChange(draft.copy(transpose = draft.transpose + 1)) },
            )
            SupportingText(stringResource(if (downloaded) R.string.online_conversion_local_hint else R.string.online_conversion_hint))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                PrimaryButton(
                    stringResource(R.string.import_done),
                    { if (show) onApply() },
                    Modifier.testTag("online/apply-conversion"),
                    enabled = show,
                )
                if (draft != baseline) {
                    TextAction(
                        onClick = { if (show) onChange(baseline) },
                        enabled = show,
                    ) { Text(stringResource(R.string.online_conversion_reset)) }
                }
            }
        }
    }
}

private fun onlinePolicyLabel(policy: MonophonyPolicy): Int = when (policy) {
    MonophonyPolicy.HIGHEST_NOTE -> R.string.import_highest
    MonophonyPolicy.LOWEST_NOTE -> R.string.import_lowest
    MonophonyPolicy.LONGEST_NOTE -> R.string.import_longest
    MonophonyPolicy.TRACK_SELECTION -> R.string.import_track_policy
}

@Composable
private fun OnlineDetails(entry: OnlineEntry) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        SectionTitle(stringResource(R.string.online_score_metadata))
        if (entry.uploader.isNotBlank()) OnlineMetadata(stringResource(R.string.online_uploader), entry.uploader)
        if (entry.bpm > 0) OnlineMetadata(stringResource(R.string.online_tempo), onlineBpm(entry.bpm), numeric = true)
        when (OnlineSource.fromId(entry.id)) {
            OnlineSource.TDHP -> SupportingText(stringResource(R.string.online_tdhp_adaptation))
            OnlineSource.PRECISION ->
                SupportingText(stringResource(R.string.online_midi_adaptation))
            else -> Unit
        }
        if (entry.durationMs > 0) {
            OnlineMetadata(stringResource(R.string.online_length), musicDuration(entry.durationMs), numeric = true)
        }
        if (entry.noteCount > 0) {
            OnlineMetadata(stringResource(R.string.online_note_count), musicNumber(entry.noteCount), numeric = true)
        }
        if (entry.difficulty > 0) {
            OnlineMetadata(stringResource(R.string.online_difficulty), onlineDifficulty(entry.difficulty), numeric = true)
        }
        if (entry.updatedAt > 0) OnlineMetadata(stringResource(R.string.online_updated), musicDate(entry.updatedAt))
        if (entry.tags.isNotEmpty()) {
            OnlineMetadata(stringResource(R.string.online_tags), entry.tags.joinToString(" · "))
        }
    }
}

@Composable
private fun OnlineMetadata(label: String, value: String, numeric: Boolean = false) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Spacing.item), verticalAlignment = Alignment.Top) {
        SupportingText(label, Modifier.weight(1f))
        Text(value, Modifier.weight(1.5f), textAlign = TextAlign.End,
            style = if (numeric) StudioTheme.typography.value else StudioTheme.typography.bodyMedium)
    }
}

@Composable
internal fun OnlineNotice(
    title: String,
    detail: String? = null,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    action: @Composable ColumnScope.() -> Unit = {},
) {
    Column(modifier.fillMaxWidth().padding(vertical = Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
            Text(title, color = if (error) StudioTheme.colorScheme.error else StudioTheme.colorScheme.onSurface,
                style = StudioTheme.typography.titleMedium)
            if (detail != null) SupportingText(detail)
        }
        action()
    }
}

@Composable
internal fun OnlineTransfer(label: String, percent: Int?, modifier: Modifier = Modifier.testTag("online/transfer")) {
    val fraction = percent?.div(100f)
    Column(modifier.fillMaxWidth().padding(vertical = Spacing.small).clearAndSetSemantics {
        contentDescription = label
        progressBarRangeInfo = fraction?.let { ProgressBarRangeInfo(it, 0f..1f) } ?: ProgressBarRangeInfo.Indeterminate
    }, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(if (percent == null) label else stringResource(R.string.online_transfer_percent, label, percent),
            style = StudioTheme.typography.value)
        if (fraction != null || onlineMotionEnabled()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), progress = fraction)
        } else {
            HorizontalDivider(thickness = Dp.Hairline)
        }
    }
}

@Composable
private fun onlineMotionEnabled(): Boolean = studioMotionEnabled()

private fun downloadPercent(bytes: Long, total: Long?): Int? =
    total?.takeIf { it > 0 }?.let { (bytes.toDouble() * 100 / it).toInt().coerceIn(0, 100) }

@Composable
internal fun onlineErrorMessage(error: Exception): String =
    if (error is HasAppError) messageText(error.error) else stringResource(R.string.online_error_generic)

@Composable
internal fun onlineBpm(bpm: Double): String = NumberFormat.getNumberInstance(LocalConfiguration.current.locales[0])
    .apply { maximumFractionDigits = 2 }.format(bpm)

@Composable
internal fun onlineDifficulty(value: Int): String = if (value == 0) stringResource(R.string.online_unknown_difficulty)
    else stringResource(R.string.online_difficulty_level, value)
