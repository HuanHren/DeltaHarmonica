package com.huanhren.deltaharmonica.overlay

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.huanhren.deltaharmonica.data.OnlineSongOrigin
import com.huanhren.deltaharmonica.data.SongLibraryItem
import com.huanhren.deltaharmonica.model.ScreenPoint
import com.huanhren.deltaharmonica.model.ScreenSize
import com.huanhren.deltaharmonica.online.OnlineEntry
import com.huanhren.deltaharmonica.online.OnlineSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlin.math.floor

internal fun adjacentTrack(ids: List<String>, current: String?, step: Int): String? {
    require(step == -1 || step == 1)
    val index = ids.indexOf(current)
    return ids.getOrNull(index + step)
}

internal fun rememberMusicQuery(history: List<String>, query: String): List<String> {
    val value = query.trim().take(128)
    if (value.isEmpty()) return history
    return (listOf(value) + history.filterNot { it.equals(value, ignoreCase = true) }).take(12)
}

internal fun SongLibraryItem.toOnlineFavoriteEntry(origin: OnlineSongOrigin = requireNotNull(online)): OnlineEntry =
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

class MusicCenterPreferences(context: Context) {
    private val storage = context.applicationContext.getSharedPreferences("overlay_music", Context.MODE_PRIVATE)
    private fun readSource() = OnlineSource.entries.firstOrNull { it.key == storage.getString(SOURCE, null) } ?: OnlineSource.SKY
    private val mutableSource = MutableStateFlow(readSource())
    val source = mutableSource.asStateFlow()

    fun selectSource(value: OnlineSource) {
        storage.edit { putString(SOURCE, value.key) }
        mutableSource.value = value
    }

    private val mutableFavorites = MutableStateFlow(readFavorites())
    private val mutableSearches = MutableStateFlow(readSearches())
    private val preferenceChanges = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SOURCE || key == null) mutableSource.value = readSource()
        if (key == FAVORITES || key == null) mutableFavorites.value = readFavorites()
        if (key == SEARCHES || key == null) mutableSearches.value = readSearches()
    }
    val favoriteEntries = mutableFavorites.asStateFlow()
    val favorites get() = favoriteEntries.value
    val searchHistory = mutableSearches.asStateFlow()
    val searches: List<String> get() = searchHistory.value

    init {
        storage.registerOnSharedPreferenceChangeListener(preferenceChanges)
    }

    fun remember(query: String) = synchronized(storage) {
        val current = readSearches()
        val next = rememberMusicQuery(current, query)
        if (next != current) {
            storage.edit { putString(SEARCHES, Json.encodeToString(next)) }
            mutableSearches.value = next
        } else if (mutableSearches.value != current) {
            mutableSearches.value = current
        }
    }

    fun clearSearches() = synchronized(storage) {
        storage.edit { remove(SEARCHES) }
        mutableSearches.value = emptyList()
    }

    fun toggleFavorite(entry: OnlineEntry) = toggleFavorite(entry, setOf(entry.id))

    fun toggleFavorite(entry: OnlineEntry, relatedIds: Set<String>) = synchronized(storage) {
        // A missing list is empty. A malformed or newer list must survive intact.
        val current = if (storage.contains(FAVORITES)) {
            read<List<OnlineEntry>>(FAVORITES)?.associateBy(OnlineEntry::id)
                ?: return@synchronized false
        } else emptyMap()
        val next = if (relatedIds.any(current::containsKey)) current - relatedIds else current + (entry.id to entry)
        storage.edit { putString(FAVORITES, Json.encodeToString(next.values.toList())) }
        mutableFavorites.value = next
        true
    }

    private fun readFavorites(): Map<String, OnlineEntry> =
        read<List<OnlineEntry>>(FAVORITES).orEmpty().associateBy(OnlineEntry::id)

    private fun readSearches(): List<String> = read<List<String>>(SEARCHES).orEmpty()

    private inline fun <reified T> read(key: String): T? = runCatching {
        storage.getString(key, null)?.let { Json.decodeFromString<T>(it) }
    }.getOrNull()

    private companion object {
        const val SOURCE = "online_source"
        const val FAVORITES = "favorites"
        const val SEARCHES = "searches"
    }
}

internal data class OverlayRect(val x: Int, val y: Int, val width: Int, val height: Int) {
    val right get() = x + width
    val bottom get() = y + height

    fun contains(point: ScreenPoint) = point.x >= x && point.x < right && point.y >= y && point.y < bottom
    fun overlaps(other: OverlayRect) = x < other.right && other.x < right && y < other.bottom && other.y < bottom
}

/** Screen-space candidates where a window becomes flush with a protected point or the control bar. */
internal fun musicWindowOrigin(
    screen: ScreenSize,
    width: Int,
    height: Int,
    protected: List<ScreenPoint>,
    bar: OverlayRect,
    insets: OverlayInsets = OverlayInsets(),
): ScreenPoint? {
    if (width <= 0 || height <= 0 || width > insets.availableWidth(screen) || height > insets.availableHeight(screen)) return null
    val right = screen.width - insets.right - width
    val bottom = screen.height - insets.bottom - height
    val xs = (listOf(right, insets.left, bar.right, bar.x - width) + protected.flatMap {
        val x = floor(it.x).toInt()
        listOf(x + 1, x - width)
    }).filter { it in insets.left..right }.distinct()
    val ys = (listOf(insets.top, bottom, bar.bottom, bar.y - height) + protected.flatMap {
        val y = floor(it.y).toInt()
        listOf(y + 1, y - height)
    }).filter { it in insets.top..bottom }.distinct()
    for (x in xs) for (y in ys) {
        val window = OverlayRect(x, y, width, height)
        if (!window.overlaps(bar) && protected.none(window::contains)) return ScreenPoint(x.toFloat(), y.toFloat())
    }
    return null
}
