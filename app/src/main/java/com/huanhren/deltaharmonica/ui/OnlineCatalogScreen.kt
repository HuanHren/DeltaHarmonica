package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.message.*
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.online.ChartPosition
import com.huanhren.deltaharmonica.online.HydraFeed
import com.huanhren.deltaharmonica.online.HydraStage
import com.huanhren.deltaharmonica.online.HydraTiming
import com.huanhren.deltaharmonica.online.OnlineCatalog
import com.huanhren.deltaharmonica.online.OnlineEntry
import com.huanhren.deltaharmonica.online.OnlineLibraryException
import com.huanhren.deltaharmonica.online.OnlineSort
import com.huanhren.deltaharmonica.online.OnlineSource
import com.huanhren.deltaharmonica.ui.theme.ProductSheet
import com.huanhren.deltaharmonica.ui.theme.SecondaryAction
import com.huanhren.deltaharmonica.ui.theme.SectionTitle
import com.huanhren.deltaharmonica.ui.theme.ShapeTokens
import com.huanhren.deltaharmonica.ui.theme.Spacing
import com.huanhren.deltaharmonica.ui.theme.StudioBadge
import com.huanhren.deltaharmonica.ui.theme.StudioFilterChip
import com.huanhren.deltaharmonica.ui.theme.StudioTheme
import com.huanhren.deltaharmonica.ui.theme.SupportingText
import com.huanhren.deltaharmonica.ui.theme.hyperPress
import com.huanhren.deltaharmonica.ui.theme.studioMotionEnabled
import com.huanhren.deltaharmonica.ui.theme.onSurfaceVariant
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference

@Composable
internal fun OnlineCatalogScreen(
    timings: List<HydraTiming> = emptyList(),
    menuOpen: Boolean,
    onMenuChange: (Boolean) -> Unit,
    source: OnlineSource,
    feed: HydraFeed?,
    onFeed: (HydraFeed) -> Unit,
    appending: Boolean,
    onNextPage: (Boolean) -> Unit,
    onSource: ((OnlineSource) -> Unit)?,
    catalog: OnlineCatalog?,
    error: Exception?,
    loading: Boolean,
    cacheCleared: Boolean,
    favoritesOnly: Boolean,
    onFavorites: ((Boolean) -> Unit)?,
    results: List<OnlineEntry>?,
    tags: List<String>,
    downloadedIds: Set<String>,
    searchText: TextFieldState,
    tag: String?,
    sort: OnlineSort,
    limit: Int,
    listState: LazyListState,
    onTag: (String?) -> Unit,
    onSort: (OnlineSort) -> Unit,
    onMore: () -> Unit,
    onSelect: (OnlineEntry) -> Unit,
    onRefresh: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
) {
    val rows = results.orEmpty()
    val reconnect = (error as? OnlineLibraryException)?.reconnectHydra == true
    val query = searchText.text
    val chart = feed?.window != null
    val canLoadMore = !favoritesOnly && !chart && catalog?.nextCursor != null
    val pull: (() -> Unit)? = if (favoritesOnly) null else {
        { if (!loading && !menuOpen && !listState.canScrollBackward) onRefresh() }
    }
    val refreshing = loading && !appending && catalog != null
    if (canLoadMore) {
        val requestMore by androidx.compose.runtime.rememberUpdatedState(onNextPage)
        LaunchedEffect(listState) {
            var requested = false
            snapshotFlow {
                val moving = listState.isScrollInProgress
                moving to (listState.lastScrolledForward &&
                    listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key == "catalog-more")
            }.collect { (moving, atEnd) ->
                if (!moving) requested = false
                else if (atEnd && !requested) {
                    requested = true
                    requestMore(false)
                }
            }
        }
    }
    OnlinePage(
        title = stringResource(R.string.online_library_title),
        onBack = onBack,
        expandTitle = true,
        pullRefresh = pull,
        refreshing = refreshing,
        refreshFailed = error != null || catalog?.stale == true,
        actions = {
            OnlineIconButton(ProductIcon.More, stringResource(R.string.online_catalog_options),
                { onMenuChange(true) }, Modifier.testTag("online/options"))
        },
    ) { page, padding ->
        // A header-only loading pass would clamp the restored song index to the top.
        val loadingList = remember { LazyListState() }
        val waiting = results == null || (!favoritesOnly && catalog == null)
        val still = !studioMotionEnabled()
        val fallback = if (still && pull != null) Modifier.staticPull(listState, pull) else Modifier
        LazyColumn(page.then(fallback).testTag("online/catalog-list"), state = if (waiting) loadingList else listState, contentPadding = padding) {
            if (onSource != null && !favoritesOnly) item(key = "source") {
                val sources = OnlineSource.entries
                val names = sources.map { stringResource(it.label) }
                OnlineSelector(
                    items = names,
                    selectedIndex = source.ordinal,
                    title = stringResource(R.string.online_source),
                    summary = names[source.ordinal] + (catalog?.let {
                        "  ·  " + if (it.nextCursor != null) pluralStringResource(R.plurals.hydra_loaded, it.entries.size, it.entries.size)
                        else pluralStringResource(R.plurals.library_track_count, it.entries.size, it.entries.size)
                    } ?: ""),
                    modifier = Modifier.testTag("online/source"),
                    onSelect = { index -> sources.getOrNull(index)?.let(onSource) },
                )
            }
            item(key = "search") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextField(state = searchText, modifier = Modifier.weight(1f).testTag("online/search"),
                        lineLimits = TextFieldLineLimits.SingleLine,
                        label = stringResource(when {
                            chart -> R.string.hydra_search_chart
                            canLoadMore && feed == null -> R.string.online_search_loaded
                            else -> R.string.online_search
                        }))
                    if (query.isNotEmpty()) {
                        OnlineIconButton(ProductIcon.Close, stringResource(R.string.library_clear_query),
                            { searchText.setTextAndPlaceCursorAtEnd("") }, Modifier.testTag("online/clear-search"))
                    }
                }
            }
            if (onFavorites != null) item(key = "scope") {
                val trackShape = RoundedCornerShape(14.dp)
                Row(
                    Modifier.fillMaxWidth()
                        .padding(top = Spacing.small)
                        .clip(trackShape)
                        .background(StudioTheme.colorScheme.surfaceVariant, trackShape)
                        .padding(3.dp)
                        .selectableGroup()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OnlineCatalogTab(
                        stringResource(R.string.online_catalog_tab),
                        !favoritesOnly,
                        Modifier.weight(1f).testTag("online/catalog-tab"),
                    ) { onFavorites(false) }
                    OnlineCatalogTab(
                        stringResource(R.string.game_music_favorites),
                        favoritesOnly,
                        Modifier.weight(1f).testTag("online/favorites-tab"),
                    ) { onFavorites(true) }
                }
            }
            if (feed != null) item(key = "hydra-feed") {
                if (source == OnlineSource.AZURE) AzureFeedTabs(feed, onFeed) else CatalogFeedTabs(feed, onFeed)
            }
            if (tags.isNotEmpty()) item(key = "tags") {
                val allTags = stringResource(R.string.online_all_tags)
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
                    LazyRow(
                        Modifier.padding(top = Spacing.small),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        item(key = "all-tags") {
                            StudioFilterChip(allTags, tag == null, { onTag(null) })
                        }
                        items(tags.take(10), key = { "tag-$it" }) { candidate ->
                            StudioFilterChip(candidate, tag == candidate, {
                                onTag(if (tag == candidate) null else candidate)
                            }, modifier = Modifier.testTag("online/tag/$candidate"))
                        }
                    }
                    if (tags.size > 10) OnlineSelector(
                        items = listOf(allTags) + tags,
                        selectedIndex = tag?.let { tags.indexOf(it) + 1 } ?: 0,
                        title = stringResource(R.string.online_tags),
                        summary = tag ?: allTags,
                        modifier = Modifier.testTag("online/tag-filter"),
                        onSelect = { onTag(tags.getOrNull(it - 1)) },
                    )
                    HorizontalDivider(thickness = Dp.Hairline)
                }
            }
            if (!appending && (loading || results == null) && (!refreshing || still)) item(key = "loading") {
                val label = if (loading) R.string.online_loading_catalog else R.string.online_searching_catalog
                OnlineTransfer(stringResource(label), null, Modifier.testTag("online/loading"))
            }
            if (catalog?.stale == true) item(key = "cached") {
                OnlineNotice(stringResource(R.string.online_cached),
                    catalog.reconnectFailure?.let { onlineErrorMessage(it) }
                        ?: catalog.staleReason ?: stringResource(R.string.online_cached_hint), Modifier.testTag("online/cached")) {
                    SecondaryAction(onRefresh, enabled = !loading) {
                        Text(stringResource(if (catalog.reconnectFailure != null) R.string.hydra_reconnect else R.string.online_refresh))
                    }
                }
            }
            if (error != null && !appending) item(key = "catalog-error") {
                val hint = if (onSource != null && !reconnect) {
                    onlineErrorMessage(error) + "\n" + stringResource(R.string.online_switch_hint)
                } else onlineErrorMessage(error)
                OnlineNotice(stringResource(R.string.online_catalog_error), hint, error = true) {
                    SecondaryAction(onRefresh, Modifier.testTag("online/retry-catalog")) {
                        Text(stringResource(if (reconnect) R.string.hydra_reconnect else R.string.retry))
                    }
                }
            }
            if (!loading && error == null && results?.isEmpty() == true) item(key = "empty") {
                val filtered = !query.isBlank() || tag != null
                val title = when {
                    cacheCleared -> R.string.online_cache_cleared
                    filtered -> R.string.library_no_matches
                    favoritesOnly -> R.string.online_favorites_empty
                    chart -> R.string.hydra_empty
                    else -> R.string.online_catalog_empty
                }
                OnlineNotice(stringResource(title), modifier = Modifier.testTag("online/empty")) {
                    if (filtered) SecondaryAction(onClick = {
                        searchText.setTextAndPlaceCursorAtEnd("")
                        onTag(null)
                    }) {
                        Text(stringResource(R.string.library_clear_filters))
                    } else if (!favoritesOnly) SecondaryAction(onRefresh) { Text(stringResource(R.string.online_refresh)) }
                }
            }
            items(count = minOf(rows.size, limit), key = { "song/${rows[it].id}" }) { index ->
                val entry = rows[index]
                OnlineCatalogRow(entry, entry.id in downloadedIds, catalog?.chart?.get(entry.id)) { onSelect(entry) }
            }
            if (canLoadMore) item(key = "catalog-more") {
                if (appending && loading) {
                    OnlineTransfer(stringResource(R.string.online_loading_catalog), null, Modifier.testTag("online/appending"))
                } else {
                    if (reconnect) SupportingText(onlineErrorMessage(error), error = true)
                    SecondaryAction({ onNextPage(true) }, Modifier.fillMaxWidth().padding(top = Spacing.small)
                        .testTag("online/next-page"), enabled = !loading) {
                        Text(stringResource(when {
                            reconnect -> R.string.hydra_reconnect
                            error != null -> R.string.hydra_more_failed
                            else -> R.string.hydra_more
                        }))
                    }
                }
            }
            if (rows.size > limit) item(key = "more") {
                SecondaryAction(onMore, Modifier.padding(top = Spacing.item).testTag("online/load-more")) {
                    Text(stringResource(R.string.online_more))
                }
            }
        }
    }
    ProductSheet(stringResource(R.string.online_catalog_options), { onMenuChange(false) }, show = menuOpen) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (!chart) {
                SectionTitle(stringResource(R.string.online_sort))
                Column(Modifier.selectableGroup()) {
                    for (order in OnlineSort.entries) {
                        if (!source.hasCharts && !favoritesOnly && order == OnlineSort.DIFFICULTY) continue
                        RadioButtonPreference(
                            title = stringResource(when (order) {
                                OnlineSort.NEWEST -> if (source.hasCharts) R.string.online_sort_newest else R.string.online_sort_default
                                OnlineSort.TITLE -> R.string.online_sort_title
                                OnlineSort.DIFFICULTY -> R.string.online_sort_difficulty
                            }),
                            selected = sort == order,
                            enabled = menuOpen,
                            onClick = {
                                if (!menuOpen) return@RadioButtonPreference
                                onSort(order)
                                onMenuChange(false)
                            },
                            modifier = Modifier.onlineRow(),
                            insideMargin = PaddingValues(horizontal = Spacing.item, vertical = Spacing.small),
                        )
                    }
                }
                HorizontalDivider(thickness = Dp.Hairline, modifier = Modifier.padding(vertical = Spacing.small))
            }
            if (!favoritesOnly) BasicComponent(title = stringResource(R.string.online_refresh), enabled = menuOpen && !loading,
                modifier = Modifier.onlineRow(), role = Role.Button,
                insideMargin = PaddingValues(horizontal = Spacing.item, vertical = Spacing.small),
                onClick = { if (menuOpen && !loading) { onMenuChange(false); onRefresh() } })
            BasicComponent(title = stringResource(R.string.online_clear_cache), enabled = menuOpen && !loading,
                modifier = Modifier.onlineRow(), role = Role.Button,
                insideMargin = PaddingValues(horizontal = Spacing.item, vertical = Spacing.small),
                onClick = { if (menuOpen && !loading) { onMenuChange(false); onClear() } })
            if (source == OnlineSource.ORIGINAL && menuOpen) {
                SectionTitle(stringResource(R.string.hydra_network))
                Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.item).testTag("online/network"),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    SupportingText(stringResource(R.string.hydra_directory_hint))
                    for (sample in timings.asReversed()) {
                        val label = stringResource(when (sample.stage) {
                            HydraStage.INSTALLATION -> R.string.hydra_install
                            HydraStage.SESSION -> R.string.hydra_session
                            HydraStage.CATALOG -> R.string.online_library_title
                            HydraStage.DETAIL -> R.string.online_score_details
                            HydraStage.CONTENT -> R.string.online_downloading
                        })
                        val status = if (sample.status == 0) stringResource(R.string.hydra_no_response)
                            else "${sample.protocol} · ${sample.status}"
                        val connection = if (sample.reused) stringResource(R.string.hydra_reused)
                            else stringResource(R.string.hydra_connection, sample.dnsMs, sample.connectMs, sample.tlsMs)
                        SupportingText(stringResource(R.string.hydra_timing, label, status, sample.totalMs,
                            connection, sample.waitMs, sample.downloadMs))
                    }
                }
            }
        }
    }
}

// Reduced motion keeps the gesture without the elastic header or a spinning indicator.
@Composable
private fun Modifier.staticPull(list: LazyListState, onRefresh: () -> Unit): Modifier {
    val refresh by androidx.compose.runtime.rememberUpdatedState(onRefresh)
    return pointerInput(list) {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (list.canScrollBackward) return@awaitEachGesture
            while (true) {
                val next = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                if (next.id != first.id || next.isConsumed) break
                val delta = next.position - first.position
                if (delta.y < -viewConfiguration.touchSlop || kotlin.math.abs(delta.x) > 48.dp.toPx()) break
                if (!next.pressed) {
                    if (delta.y >= 88.dp.toPx() && !list.canScrollBackward) refresh()
                    break
                }
            }
        }
    }
}

@Composable
private fun OnlineSelector(
    items: List<String>,
    selectedIndex: Int,
    title: String,
    summary: String,
    modifier: Modifier,
    onSelect: (Int) -> Unit,
) {
    val colors = StudioTheme.colorScheme
    val shape = RoundedCornerShape(ShapeTokens.controlRadius)
    // Clip the whole preference, including Miuix's pressed and expanded overlays.
    Box(
        Modifier.fillMaxWidth()
            .padding(bottom = Spacing.item)
            .clip(shape)
            .background(lerp(colors.background, colors.primary, 0.06f))
            .border(1.dp, colors.primary.copy(alpha = 0.12f), shape),
    ) {
        OverlayDropdownPreference(
            items = items,
            selectedIndex = selectedIndex,
            title = title,
            summary = summary,
            showValue = false,
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = Spacing.item),
            modifier = modifier.heightIn(min = Spacing.touchTarget),
            onSelectedIndexChange = onSelect,
        )
    }
}

@Composable
private fun OnlineCatalogTab(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = StudioTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pillShape = RoundedCornerShape(11.dp)
    Box(
        modifier.fillMaxHeight()
            .heightIn(min = Spacing.touchTarget)
            .hyperPress(interaction, pressedScale = 0.96f)
            .clip(pillShape)
            .then(
                if (selected) {
                    Modifier.background(colors.surface, pillShape)
                        .border(1.dp, colors.primary.copy(alpha = 0.28f), pillShape)
                } else {
                    Modifier
                },
            )
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = Spacing.small, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) colors.primary else colors.onSurfaceVariant,
            style = StudioTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun OnlineCatalogRow(entry: OnlineEntry, downloaded: Boolean, position: ChartPosition?, onClick: () -> Unit) {
    BasicComponent(
        modifier = Modifier.onlineRow().testTag("online/song/${entry.id}"),
        startAction = {
            if (position == null) MusicArtwork(entry.id, Modifier.size(46.dp), corner = 12.dp)
            else {
                val rank = stringResource(R.string.hydra_rank, position.rank)
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (position.rank <= 3) StudioTheme.colorScheme.primaryContainer else StudioTheme.colorScheme.surfaceVariant)
                    .semantics { contentDescription = rank }, contentAlignment = Alignment.Center) {
                    Text("#${position.rank}", style = StudioTheme.typography.titleMedium,
                        color = if (position.rank <= 3) StudioTheme.colorScheme.primary else StudioTheme.colorScheme.onSurfaceSecondary)
                }
            }
        },
        insideMargin = PaddingValues(vertical = Spacing.item),
        onClick = onClick,
        role = Role.Button,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Text(
                    entry.title,
                    Modifier.weight(1f, fill = false),
                    style = StudioTheme.typography.titleMedium.copy(lineBreak = LineBreak.Heading),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (downloaded) {
                    StudioBadge(stringResource(R.string.online_downloaded), accent = true)
                }
            }
            if (entry.composer.isNotBlank()) SupportingText(entry.composer, maxLines = 1)
            val metadata = listOfNotNull(
                position?.let { pos -> pos.count?.let { musicNumber(it) } ?: stringResource(R.string.hydra_points, onlineBpm(pos.points)) },
                if (entry.durationMs > 0) musicDuration(entry.durationMs) else null,
                if (entry.bpm > 0) stringResource(R.string.online_bpm_value, onlineBpm(entry.bpm)) else null,
                if (entry.difficulty > 0) onlineDifficulty(entry.difficulty) else null,
            ) + entry.tags.take(2)
            if (metadata.isNotEmpty()) {
                Text(
                    metadata.joinToString("  ·  "),
                    style = StudioTheme.typography.value,
                    color = StudioTheme.colorScheme.onSurfaceSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    HorizontalDivider(thickness = Dp.Hairline)
}

@Composable
private fun AzureFeedTabs(feed: HydraFeed, onFeed: (HydraFeed) -> Unit) {
    val choices = HydraFeed.options(OnlineSource.AZURE)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
        Row(Modifier.fillMaxWidth().selectableGroup().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(Spacing.fine)) {
            choices.filter { it == HydraFeed.LATEST || it.window == (feed.window ?: "day") }.forEach { option ->
                val title = if (option == HydraFeed.LATEST) R.string.azure_latest else option.label
                OnlineCatalogTab(stringResource(title), option == feed,
                    Modifier.weight(1f).testTag("online/feed/${option.type ?: "LATEST"}")) { onFeed(option) }
            }
        }
        if (feed.type != null) Row(Modifier.fillMaxWidth().selectableGroup().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(Spacing.fine)) {
            choices.filter { it.type == feed.type }.forEach { option ->
                OnlineCatalogTab(stringResource(option.periodLabel), option == feed,
                    Modifier.weight(1f).testTag("online/period/${option.window}")) { onFeed(option) }
            }
        }
    }
}

@Composable
internal fun CatalogFeedTabs(feed: HydraFeed, onFeed: (HydraFeed) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = Spacing.small).selectableGroup()
        .height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.fine)) {
        HydraFeed.options(OnlineSource.ORIGINAL).forEach { option ->
            OnlineCatalogTab(stringResource(option.label), feed == option,
                Modifier.weight(1f).testTag("online/feed/${option.name}")) { onFeed(option) }
        }
    }
}
