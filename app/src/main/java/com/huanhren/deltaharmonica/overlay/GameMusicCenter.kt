package com.huanhren.deltaharmonica.overlay

import com.huanhren.deltaharmonica.message.*
import com.huanhren.deltaharmonica.ui.messageText

import android.content.res.ColorStateList
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.AbsListView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.isEmpty
import androidx.core.view.isNotEmpty
import androidx.core.widget.doAfterTextChanged
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.data.SongLibraryItem
import com.huanhren.deltaharmonica.midi.SongCompatibility
import com.huanhren.deltaharmonica.midi.SongCompatibilityReport
import com.huanhren.deltaharmonica.model.InstrumentLayout
import com.huanhren.deltaharmonica.online.HydraFeed
import com.huanhren.deltaharmonica.online.CatalogPager
import com.huanhren.deltaharmonica.online.OnlineCatalog
import com.huanhren.deltaharmonica.online.OnlineEntry
import com.huanhren.deltaharmonica.online.OnlineScore
import com.huanhren.deltaharmonica.online.OnlineSource
import com.huanhren.deltaharmonica.ui.AppViewModel
import com.huanhren.deltaharmonica.ui.OnlineSongStage
import com.huanhren.deltaharmonica.ui.currentPlaybackControls
import com.huanhren.deltaharmonica.ui.songCompatibilityLabel
import com.huanhren.deltaharmonica.ui.songDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

/** Retain the search field and list when transfer progress or playback changes. */
internal class GameMusicCenter(
    private val style: OverlayStyle,
    private val model: AppViewModel,
    parentScope: CoroutineScope,
    private val prefs: MusicCenterPreferences,
    private val layout: () -> InstrumentLayout?,
    private val onKeyboard: (Boolean) -> Unit,
    private val onPlay: () -> Unit,
) {
    private enum class Tab(val title: Int) {
        ONLINE(R.string.game_music_online), LOCAL(R.string.game_music_saved),
        RECENT(R.string.game_music_recent), FAVORITES(R.string.game_music_favorites),
    }

    private data class Row(val title: String, val subtitle: String = "", val entry: OnlineEntry? = null,
        val item: SongLibraryItem? = null, val query: String? = null, val source: OnlineSource? = null,
        val feed: HydraFeed? = null, val more: Boolean = false)

    private val context = style.context
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val pager = CatalogPager(scope) { request, force -> model.onlineLibrary.page(source, request, force) }
    private var feed = HydraFeed.LATEST
    private var choosingFeed = false
    private val tabs = row()
    private val tools = row()
    private val feedTabs = row().apply { visibility = View.GONE }
    private val status = style.text("").apply { setPadding(style.dp(4), style.dp(3), style.dp(4), style.dp(3)) }
    private val search = object : EditText(context) {
        override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
            if (keyCode == KeyEvent.KEYCODE_BACK && editing) {
                if (event.action == KeyEvent.ACTION_UP) releaseKeyboard()
                return true
            }
            return super.onKeyPreIme(keyCode, event)
        }
    }.apply {
        setSingleLine(true)
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        hint = label(R.string.game_music_search_hint)
        contentDescription = label(R.string.online_search)
        setTextColor(style.foreground)
        setHintTextColor(style.secondaryForeground)
        backgroundTintList = ColorStateList.valueOf(style.accent)
        textSize = 14f
        filters = arrayOf(InputFilter.LengthFilter(128))
    }
    private val adapter = object : BaseAdapter() {
        private var rows = emptyList<Row>()
        fun submit(next: List<Row>) {
            if (rows == next) return
            rows = next
            notifyDataSetChanged()
        }

        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            ((convertView as? TextView) ?: style.text("", 13f, strong = true).apply {
                maxLines = 2
                minHeight = style.touchSize
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                setPadding(style.dp(5), style.dp(2), style.dp(5), style.dp(2))
            }).apply {
                val item = getItem(position)
                text = if (item.subtitle.isBlank()) item.title else item.title + "\n" + item.subtitle
            }
    }
    private val list = ListView(context).apply {
        adapter = this@GameMusicCenter.adapter
        dividerHeight = style.dp(1)
        setOnItemClickListener { _, _, index, _ ->
            val item = this@GameMusicCenter.adapter.getItem(index)
            if (item.more) pager.more(retry = true)
            item.feed?.let(::selectFeed)
            item.source?.let { selected ->
                choosingSource = false
                if (selected == source) render() else prefs.selectSource(selected)
            }
            item.query?.let(::commitQuery)
            item.entry?.let { entry ->
                prefs.remember(query)
                openDetail(entry)
            }
            item.item?.let(::openLocal)
        }
    }
    private val detailBody = column()
    private val detailScroll = ScrollView(context).apply { addView(detailBody); visibility = View.GONE }
    val view = column().apply {
        isFocusableInTouchMode = true
        addView(tabs)
        addView(search, -1, -2)
        addView(tools)
        addView(feedTabs)
        addView(status, -1, -2)
        addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(detailScroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private var tab = Tab.ONLINE
    private var source = prefs.source.value
    private var choosingSource = false
    private var catalog: OnlineCatalog? = null
    private var results = emptyList<OnlineEntry>()
    private var query = ""
    private var pageSize = 24
    private var history = false
    private var editing = false
    private var activeSession = false
    private var shown = false
    private var currentEntry: OnlineEntry? = null
    private val liking = mutableSetOf<String>()
    private var currentLocal: SongLibraryItem? = null
    private var score: OnlineScore? = null
    private var compatibility: SongCompatibilityReport? = null
    private var catalogJob: Job? = null
    private var searchJob: Job? = null
    private var transferJob: Job? = null
    private var catalogFailure: String? = null
    private var operation: String? = null
    private var transferMessage: String? = null
    private var transferSequence = 0
    private var cached = emptyMap<String, SongLibraryItem>()

    init {
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            private var armed = false
            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) armed = true
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_IDLE) armed = false
            }
            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                if (armed && first > 0 && first + visible >= total && shown && tab == Tab.ONLINE &&
                    source != OnlineSource.PRECISION && !history && !choosingSource && !choosingFeed &&
                    currentEntry == null && feed == HydraFeed.LATEST && catalog?.nextCursor != null
                ) {
                    armed = false
                    pager.more()
                }
            }
        })
        scope.launch {
            pager.state.collect { page ->
                if (source == OnlineSource.PRECISION) return@collect
                searchJob?.cancel()
                catalog = page.catalog
                catalogFailure = page.error?.let { context.resources.messageText(it.asAppError()) }
                results = if (source.hasCharts && feed == HydraFeed.LATEST) catalog?.entries.orEmpty()
                    else catalog?.search(query).orEmpty()
                render()
            }
        }
        search.doAfterTextChanged { text ->
            val value = text.toString()
            if (value != query) {
                query = value
                history = false
                filter()
            }
        }
        search.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            commitQuery(query)
            true
        }
        installSearchFocus()
        scope.launch {
            combine(model.songs.items, model.songs.problems, model.libraryBusy) { items, problems, _ ->
                buildMap<String, SongLibraryItem> {
                    for (item in items) {
                        if (item.id in problems) continue
                        for (id in item.online?.remoteIds.orEmpty()) {
                            val revision = item.online?.revision(id) ?: continue
                            if (revision >= (get(id)?.online?.revision(id) ?: Long.MIN_VALUE)) put(id, item)
                        }
                    }
                }
            }.collect { downloaded: Map<String, SongLibraryItem> ->
                cached = downloaded
                if (transferJob?.isActive != true) render()
            }
        }
        model.preferences?.let { scope.launch { it.recent.collect { if (tab == Tab.RECENT) render() } } }
        scope.launch {
            prefs.source.collect { selected ->
                if (selected != source) {
                    source = selected
                    pager.clear()
                    feed = HydraFeed.LATEST
                    choosingFeed = false
                    catalogJob?.cancel()
                    catalogJob = null
                    searchJob?.cancel()
                    catalog = null
                    catalogFailure = null
                    results = emptyList()
                    choosingSource = false
                    history = false
                    query = ""
                    search.setText("")
                    if (shown && tab == Tab.ONLINE) reload(false)
                }
            }
        }
        scope.launch {
            model.onlineLibrary.azure.stats.collect {
                if (shown && currentEntry?.id?.let(OnlineSource::fromId) == OnlineSource.AZURE) render()
            }
        }
        scope.launch {
            prefs.favoriteEntries.collect { if (shown && (tab == Tab.FAVORITES || currentEntry != null)) render() }
        }
        scope.launch {
            prefs.searchHistory.collect { if (shown && tab == Tab.ONLINE && history) render() }
        }
        scope.launch {
            model.playback.progress
                .collect { if (shown && !activeSession && (currentEntry != null || currentLocal != null)) render() }
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun installSearchFocus() {
        search.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN && !editing && !activeSession) startEditing()
            false
        }
        search.setOnFocusChangeListener { _, focused -> if (!focused && editing) releaseKeyboard() }
    }

    private fun startEditing() {
        editing = true
        onKeyboard(true)
        search.post {
            if (editing && shown) {
                search.requestFocus()
                context.getSystemService(InputMethodManager::class.java)?.showSoftInput(search, 0)
            }
        }
    }

    fun releaseKeyboard() {
        if (!editing) return
        editing = false
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
        view.requestFocus()
        onKeyboard(false)
    }

    fun show(duringPlayback: Boolean) {
        if (duringPlayback) releaseKeyboard()
        activeSession = duringPlayback
        shown = true
        if (catalog == null && catalogFailure == null && catalogJob?.isActive != true && tab == Tab.ONLINE) reload(false)
        render()
    }

    fun hide() {
        shown = false
        releaseKeyboard()
    }

    fun dispose() {
        hide()
        scope.cancel()
    }

    private fun commitQuery(value: String) {
        val saved = value.trim()
        prefs.remember(saved)
        query = saved
        search.setText(saved)
        search.setSelection(saved.length)
        history = false
        releaseKeyboard()
        filter()
    }

    private fun filter() {
        searchJob?.cancel()
        if (source.hasCharts) {
            if (feed == HydraFeed.LATEST) pager.select(feed, query, debounce = editing)
            else results = catalog?.search(query).orEmpty()
            list.setSelection(0)
            render()
            return
        }
        pageSize = 24
        val current = catalog ?: return render()
        val needle = query
        searchJob = scope.launch {
            if (editing) delay(100)
            results = withContext(Dispatchers.Default) { current.search(needle) }
            list.setSelection(0)
            render()
        }
    }

    private fun reload(force: Boolean) {
        if (source != OnlineSource.PRECISION) {
            pager.select(feed, if (source.hasCharts) query else "", force)
            list.setSelection(0)
            return
        }
        if (catalogJob?.isActive == true) return
        catalogFailure = null
        val requestedSource = source
        catalogJob = scope.launch {
            try {
                catalog = model.onlineLibrary.catalog(requestedSource, force)
                filter()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                catalogFailure = context.resources.messageText(error.asAppError())
            } finally {
                if (catalogJob === coroutineContext[Job]) {
                    catalogJob = null
                    render()
                }
            }
        }
        render()
    }

    private fun openDetail(entry: OnlineEntry) {
        releaseKeyboard()
        currentEntry = entry
        if (OnlineSource.fromId(entry.id) == OnlineSource.AZURE && entry.id !in model.onlineLibrary.azure.stats.value) {
            scope.launch {
                try { model.onlineLibrary.azure.metadata(entry.id) }
                catch (_: com.huanhren.deltaharmonica.online.OnlineLibraryException) { /* offline */ }
            }
        }
        currentLocal = null
        score = null
        compatibility = null
        transferMessage = null
        detailScroll.scrollTo(0, 0)
        render()
    }

    private fun openLocal(item: SongLibraryItem) {
        releaseKeyboard()
        currentLocal = item
        currentEntry = null
        transferMessage = null
        detailScroll.scrollTo(0, 0)
        render()
    }

    private fun backToList() {
        currentEntry = null
        currentLocal = null
        render()
    }

    private fun mayActivate() =
        !activeSession && currentPlaybackControls().canStart && !model.libraryBusy.value && !model.imports.state.value.active

    private fun transfer(entry: OnlineEntry, activate: Boolean) {
        if (transferJob?.isActive == true || (activate && !mayActivate())) return
        val sequence = ++transferSequence
        transferMessage = null
        val selected = score
        transferJob = scope.launch {
            var stage = R.string.online_downloading
            try {
                val transferLayout = layout()
                val requested = when {
                    entry.id in cached -> null
                    selected?.entry?.id == entry.id -> selected
                    else -> {
                        operation = label(R.string.online_downloading)
                        renderStatus()
                        model.onlineLibrary.detail(entry) { bytes, total ->
                            if (total != null && total > 0) view.post {
                                if (sequence == transferSequence && stage == R.string.online_downloading) {
                                    operation = label(R.string.online_transfer_percent, label(stage), (bytes * 100 / total).toInt())
                                    renderStatus()
                                }
                            }
                        }
                    }
                }
                if (requested != null) {
                    stage = R.string.online_converting
                    operation = label(R.string.score_compatibility_checking)
                    renderStatus()
                    val report = model.inspectOnlineSong(requested, transferLayout)
                    if (currentEntry?.id == entry.id) {
                        score = requested
                        compatibility = report
                    }
                    check(report.status != SongCompatibility.INCOMPATIBLE) {
                        songCompatibilityLabel(context, report.status)
                    }
                    check(!activate || report.unmappedCount == 0) {
                        label(R.string.game_music_unmapped, report.unmappedCount)
                    }
                }
                model.prepareOnlineSong(requested?.entry ?: entry, requested, transferLayout, activate, onStage = {
                    stage = when (it) {
                        OnlineSongStage.DOWNLOADING -> R.string.online_downloading
                        OnlineSongStage.CONVERTING -> R.string.online_converting
                        OnlineSongStage.SAVING -> R.string.online_saving
                        OnlineSongStage.ACTIVATING -> R.string.online_activating
                    }
                    operation = label(stage)
                    renderStatus()
                }, onProgress = { bytes, total ->
                    if (total != null && total > 0) view.post {
                        if (sequence == transferSequence && stage == R.string.online_downloading) {
                            operation = label(R.string.online_transfer_percent, label(stage), (bytes * 100 / total).toInt())
                            renderStatus()
                        }
                    }
                })
                transferMessage = label(R.string.game_music_saved_done)
                if (activate && shown && !activeSession && currentEntry?.id == entry.id) onPlay()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                transferMessage = context.resources.messageText(error.asAppError())
            } finally {
                transferSequence++
                operation = null
                transferJob = null
                render()
            }
        }
        render()
    }

    private fun activateLocal(item: SongLibraryItem) {
        if (!mayActivate()) return
        model.activateSong(item.id) { error ->
            if (!shown || currentLocal?.id != item.id) return@activateSong
            if (error == null) onPlay() else {
                transferMessage = context.resources.messageText(error)
                render()
            }
        }
    }

    private fun renderStatus() {
        if (shown && (currentEntry != null || currentLocal != null)) {
            status.visibility = View.VISIBLE
            status.text = operation.orEmpty()
        }
    }

    private fun selectFeed(selected: HydraFeed) {
        releaseKeyboard()
        choosingFeed = false
        choosingSource = false
        history = false
        if (selected != feed) {
            feed = selected
            query = ""
            search.setText("")
            reload(false)
        }
        list.setSelection(0)
        render()
    }

    private fun render() {
        if (!shown) return
        val entry = currentEntry
        val local = currentLocal
        val detailOpen = entry != null || local != null
        tabs.visibility = if (detailOpen) View.GONE else View.VISIBLE
        tools.visibility = if (detailOpen) View.GONE else View.VISIBLE
        if (detailOpen) feedTabs.visibility = View.GONE
        search.visibility = if (!detailOpen && tab == Tab.ONLINE && !activeSession) View.VISIBLE else View.GONE
        list.visibility = if (detailOpen) View.GONE else View.VISIBLE
        detailScroll.visibility = if (detailOpen) View.VISIBLE else View.GONE
        if (detailOpen) renderDetail(entry, local) else renderList()
    }

    private fun renderList() {
        tabs.removeAllViews()
        Tab.entries.forEach { next ->
            tabs.action(label(next.title), selected = tab == next) {
                releaseKeyboard()
                tab = next
                choosingSource = false
                choosingFeed = false
                history = false
                if (tab == Tab.ONLINE && catalog == null) reload(false)
                list.setSelection(0)
                render()
            }
        }
        tools.removeAllViews()
        feedTabs.removeAllViews()
        val directFeeds = tab == Tab.ONLINE && source == OnlineSource.ORIGINAL && !choosingSource
        feedTabs.visibility = if (directFeeds) View.VISIBLE else View.GONE
        if (directFeeds) HydraFeed.options(source).forEach { next ->
            feedTabs.action(feedTitle(next), selected = feed == next) { selectFeed(next) }
        }
        val hydra = source.hasCharts && tab == Tab.ONLINE
        val paged = source != OnlineSource.PRECISION && tab == Tab.ONLINE
        val paging = pager.state.value
        search.hint = label(when {
            hydra && feed != HydraFeed.LATEST -> R.string.hydra_search_chart
            paged && !hydra && catalog?.nextCursor != null -> R.string.online_search_loaded
            else -> R.string.game_music_search_hint
        })
        val rows = when (tab) {
            Tab.ONLINE -> {
                tools.action(label(R.string.online_source_short), selected = choosingSource) {
                    releaseKeyboard()
                    choosingSource = !choosingSource
                    choosingFeed = false
                    history = false
                    list.setSelection(0)
                    render()
                }
                if (hydra && source != OnlineSource.ORIGINAL) tools.action(feedTitle(feed), selected = choosingFeed) {
                    releaseKeyboard()
                    choosingSource = false
                    choosingFeed = !choosingFeed
                    history = false
                    list.setSelection(0)
                    render()
                }
                tools.action(label(when {
                    hydra && paging.reconnectFailure != null -> R.string.hydra_reconnect
                    catalogFailure != null -> R.string.retry
                    else -> R.string.online_refresh
                }),
                    enabled = catalogJob?.isActive != true && !paging.loading) {
                    if (paged && paging.appending) pager.more(retry = true) else reload(true)
                }
                if (!choosingSource && !choosingFeed && (!activeSession || prefs.searches.isNotEmpty())) {
                    tools.action(label(R.string.game_music_history), selected = history) {
                        releaseKeyboard()
                        history = !history
                        render()
                    }
                    tools.action(label(if (history) R.string.game_music_clear_history else R.string.game_music_clear_query)) {
                        if (history) { prefs.clearSearches(); render() } else commitQuery("")
                    }
                }
                if (!paged && !choosingSource && !history && results.size > pageSize) tools.action(label(R.string.online_more)) { pageSize += 24; render() }
                if (choosingSource) OnlineSource.entries.map {
                    Row((if (it == source) "✓  " else "") + label(it.label), source = it)
                } else if (choosingFeed) HydraFeed.options(source).map {
                    Row((if (it == feed) "✓  " else "") + feedTitle(it), feed = it)
                } else if (history) prefs.searches.map { Row(it, query = it) }
                else if (paged) buildList {
                    results.forEach { add(onlineRow(it)) }
                    if (catalog?.nextCursor != null) add(Row(label(when {
                        paging.loading -> R.string.studio_library_wait
                        paging.error != null -> R.string.hydra_more_failed
                        else -> R.string.hydra_more
                    }), more = true))
                } else results.take(pageSize).map(::onlineRow)
            }
            Tab.LOCAL -> model.songs.items.value.map { Row(it.displayName, localSource(it), item = it) }
            Tab.RECENT -> {
                val items = model.songs.items.value.associateBy { it.id }
                model.preferences?.recent?.value.orEmpty().entries.sortedByDescending { it.value }.mapNotNull { (id, time) ->
                    items[id]?.let { item ->
                        val date = DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                        Row(item.displayName, label(R.string.game_music_recent_track, localSource(item), date.toString()), item = item)
                    }
                }
            }
            Tab.FAVORITES -> {
                val localFavorites = model.songs.items.value
                    .filter { it.online == null && it.favorite && it.id !in model.songs.problems.value }
                    .map { Row("★ " + it.displayName, label(R.string.game_music_local_favorite_tag), item = it) }
                val onlineFavorites = prefs.favorites.values.toList().asReversed().map(::onlineRow)
                localFavorites + onlineFavorites
            }
        }
        tools.visibility = if (tools.isEmpty()) View.GONE else View.VISIBLE
        adapter.submit(rows)
        status.text = when {
            tab == Tab.ONLINE && choosingSource -> label(R.string.online_source)
            hydra && choosingFeed -> ""
            hydra && paging.reconnectFailure != null ->
                context.resources.messageText(requireNotNull(paging.reconnectFailure).error)
            paged && paging.appending -> (catalog?.entries?.size ?: 0).let { context.resources.getQuantityString(R.plurals.hydra_loaded, it, it) }
            paged && paging.loading -> label(R.string.studio_library_wait)
            tab == Tab.ONLINE && catalogFailure != null -> label(R.string.online_switch_hint)
            tab == Tab.ONLINE && catalogJob?.isActive == true -> label(R.string.studio_library_wait)
            rows.isEmpty() -> label(R.string.game_music_no_matches)
            tab == Tab.ONLINE && catalog?.stale == true -> label(R.string.online_cached)
            tab == Tab.ONLINE && activeSession -> label(R.string.game_music_playback_search_blocked)
            tab == Tab.ONLINE && query.isBlank() && !history -> label(source.label)
            else -> ""
        }
        status.visibility = if (status.text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun feedTitle(feed: HydraFeed) = when {
        feed.type != null -> label(R.string.azure_rank_label, label(feed.label), label(feed.periodLabel))
        source == OnlineSource.AZURE -> label(R.string.azure_latest)
        else -> label(feed.label)
    }

    private fun onlineRow(entry: OnlineEntry): Row {
        val byline = entry.composer.ifBlank { entry.uploader }
        val title = if (entry.id in cached) label(R.string.game_music_cached_track, entry.title) else entry.title
        if (tab == Tab.ONLINE) catalog?.chart?.get(entry.id)?.let { position ->
            val heat = position.count?.let { NumberFormat.getIntegerInstance().format(it) }
                ?: label(R.string.hydra_points, NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(position.points))
            return Row("#${position.rank}  $title", listOf(heat, byline)
                .filter { it.isNotBlank() }.joinToString(" · "), entry = entry)
        }
        return Row(title, byline, entry = entry)
    }

    private fun localSource(item: SongLibraryItem) =
        label(if (item.online == null) R.string.game_music_saved else R.string.online_available_offline)

    private fun renderDetail(entry: OnlineEntry?, item: SongLibraryItem?) {
        val cachedItem = entry?.id?.let(cached::get)
        status.text = operation ?: transferMessage ?: when {
            entry != null && cachedItem != null -> label(R.string.online_available_offline)
            score?.stale == true -> label(R.string.online_cached_details)
            else -> ""
        }
        status.visibility = if (status.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        detailBody.removeAllViews()
        detailBody.addView(style.text(entry?.title ?: item?.displayName.orEmpty(), 15f, strong = true))
        val actions = row()
        actions.action(label(R.string.action_back)) { backToList() }
        if (entry == null) {
            if (item != null) {
                val localFav = model.isSongFavorite(item, prefs.favorites)
                actions.action(
                    label(if (localFav) R.string.game_music_unfavorite else R.string.game_music_favorite),
                    selected = localFav,
                    enabled = mayActivate(),
                ) {
                    model.toggleSongFavorite(item, prefs) { failure ->
                        if (failure != null) transferMessage = context.resources.messageText(failure)
                        render()
                    }
                }
            }
            detailBody.addView(actions)
            if (item != null) {
                detailBody.addView(style.text(localSource(item)))
                item.warnings.take(8).forEach { detailBody.addView(style.text(it)) }
                val playback = row()
                playback.action(label(R.string.online_play), enabled = mayActivate() && item.id !in model.songs.problems.value,
                    primary = true) { activateLocal(item) }
                detailBody.addView(playback)
            }
            return
        }
        val current = compatibility
        val selected = score?.entry ?: entry
        val favorite = entry.id in prefs.favorites
        actions.action(label(if (favorite) R.string.game_music_unfavorite else R.string.game_music_favorite), selected = favorite) {
            if (!prefs.toggleFavorite(selected)) {
                transferMessage = label(R.string.favorite_read_error)
                render()
            }
        }
        val azure = model.onlineLibrary.azure.takeIf { OnlineSource.fromId(entry.id) == OnlineSource.AZURE }
        val stats = azure?.stats?.value?.get(entry.id)
        if (stats != null) {
            actions.action(label(if (stats.likedByMe) R.string.azure_liked else R.string.azure_like_action),
                selected = stats.likedByMe, enabled = entry.id !in liking) {
                if (liking.add(entry.id)) {
                    render()
                    scope.launch {
                        try { azure.setLiked(entry.id, !stats.likedByMe) }
                        catch (_: com.huanhren.deltaharmonica.online.OnlineLibraryException) {
                            if (entry.id == currentEntry?.id) transferMessage = label(R.string.azure_like_error)
                        } finally {
                            liking.remove(entry.id)
                            if (shown && entry.id == currentEntry?.id) render()
                        }
                    }
                }
            }
        }
        detailBody.addView(actions)
        if (azure != null) detailBody.addView(style.text(label(R.string.azure_local)))
        if (stats != null) detailBody.addView(style.text(label(R.string.azure_counts,
            stats.downloadCount, stats.playCount, stats.likeCount)))
        val composer = selected.composer.ifBlank { label(R.string.online_unknown_composer) }
        val bpm = if (selected.bpm > 0) NumberFormat.getNumberInstance().format(selected.bpm) else "—"
        val metadata = if (selected.noteCount > 0) {
            label(R.string.game_music_online_meta, composer, bpm, songDuration(selected.durationMs), selected.noteCount)
        } else {
            listOfNotNull(composer, bpm.takeIf { selected.bpm > 0 }?.let { "$it BPM" },
                selected.durationMs.takeIf { it > 0 }?.let(::songDuration)).joinToString(" · ")
        }
        detailBody.addView(style.text(metadata))
        detailBody.addView(style.text(label(R.string.online_uploader) + "  " + selected.uploader))
        if (selected.difficulty > 0) detailBody.addView(style.text(label(R.string.online_difficulty_level, selected.difficulty)))
        if (selected.tags.isNotEmpty()) detailBody.addView(style.text(selected.tags.joinToString(" · ")))
        detailBody.addView(style.text(current?.let { songCompatibilityLabel(context, it.status) }
            ?: label(R.string.game_music_compat_unknown)))
        if (current != null && current.unmappedCount > 0) {
            detailBody.addView(style.text(label(R.string.game_music_unmapped, current.unmappedCount)))
        }
        (current?.errors.orEmpty() + current?.warnings.orEmpty()).take(8).forEach { detailBody.addView(style.text(it)) }
        val ready = transferJob?.isActive != true && !model.libraryBusy.value && !model.imports.state.value.active
        if (OnlineSource.fromId(entry.id) == null && cachedItem == null) {
            detailBody.addView(style.text(label(R.string.online_retired)))
            return
        }
        val quota = azure?.quota?.value
        if (cachedItem == null && quota != null && quota.resetAt > System.currentTimeMillis()) {
            detailBody.addView(style.text(label(R.string.azure_quota, quota.used, quota.limit,
                java.text.DateFormat.getDateTimeInstance().format(java.util.Date(quota.resetAt)))))
            return
        }
        val playable = current == null || (current.status != SongCompatibility.INCOMPATIBLE && current.unmappedCount == 0)
        val download = row()
        if (cachedItem == null) download.action(label(R.string.online_download_only),
            enabled = ready && current?.status != SongCompatibility.INCOMPATIBLE) { transfer(selected, false) }
        download.action(label(if (cachedItem == null) R.string.online_download_play else R.string.online_play),
            enabled = ready && mayActivate() && (cachedItem != null || playable), primary = true) { transfer(selected, true) }
        detailBody.addView(download)
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, style.dp(2), 0, style.dp(2))
    }

    private fun LinearLayout.action(text: String, enabled: Boolean = true, selected: Boolean = false,
        primary: Boolean = false, onClick: () -> Unit) {
        addView(style.button(text, selected = selected, primary = primary, size = 11f, action = onClick).apply {
            isEnabled = enabled
        }, LinearLayout.LayoutParams(0, -2, 1f).apply {
            if (isNotEmpty()) marginStart = style.dp(3)
        })
    }

    private fun label(@StringRes res: Int, vararg args: Any): String =
        if (args.isEmpty()) context.getString(res) else context.getString(res, *args)
}
