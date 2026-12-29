package com.huanhren.deltaharmonica.ui

import android.content.Context
import android.content.SharedPreferences
import com.huanhren.deltaharmonica.playback.PlaybackSpeed
import com.huanhren.deltaharmonica.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class PlayerPreferences internal constructor(private val storage: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("player_ui", Context.MODE_PRIVATE))

    init {
        val allTabNames = StudioTab.primary.map(StudioTab::name).toSet()
        val storedTabs = storage.getStringSet("studio_tabs", null)
        if (storedTabs != null && storedTabs != allTabNames) {
            @android.annotation.SuppressLint("UseKtx")
            val editor = storage.edit()
            editor.putStringSet("studio_tabs", allTabNames).apply()
        }
    }

    private val mutableAppearance = MutableStateFlow(
        StudioAppearance(
            theme = storedEnum("theme", ThemeMode.SYSTEM),
            seed = storage.getString("seed", null)?.let { value -> StudioSeed.entries.firstOrNull { it.name == value } },
            layout = storedEnum("home_layout", HomeLayout.WORKBENCH),
            navigation = StudioTab.primary,
            showLabels = storage.getBoolean("navigation_labels", true),
            hideOnScroll = storage.getBoolean("hide_navigation_on_scroll", true),
            blur = storage.getBoolean("studio_blur", true),
            glass = storage.getBoolean("studio_glass", true),
            haptics = storage.getBoolean("studio_haptics", true),
            reducedEffects = storage.getBoolean("studio_reduce_effects", false),
            predictiveBack = storage.getBoolean("predictive_back", true),
            language = storedEnum("language", StudioLanguage.SYSTEM),
            launcher = storedEnum("launcher", LauncherStyle.WAVE),
            navigationStyle = storedEnum("navigation_style", NavigationStyle.DOCKED),
        ).resize(storage.getFloat("studio_scale", 1f)),
    )
    val appearance = mutableAppearance.asStateFlow()

    private inline fun <reified T : Enum<T>> storedEnum(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == storage.getString(key, null) } ?: default
    private val mutableRange = MutableStateFlow(storedEnum("default_range", PlaybackRange.FIRST_8))
    val range = mutableRange.asStateFlow()
    private val mutableSpeed = MutableStateFlow(
        PlaybackSpeed.value(storage.getInt("speed_step", if (storage.getBoolean("fast", false)) PlaybackSpeed.MAX else PlaybackSpeed.NORMAL)),
    )
    val speed = mutableSpeed.asStateFlow()
    internal var equivalentOctave: Boolean
        get() = storage.getBoolean("equivalent_octave", true)
        set(enabled) { storage.edit().putBoolean("equivalent_octave", enabled).apply() }
    internal var skipSemitone: Boolean
        get() = storage.getBoolean("skip_semitone", true)
        set(enabled) { storage.edit().putBoolean("skip_semitone", enabled).apply() }
    private val mutableInputBackend = MutableStateFlow(
        storage.getString("input_backend", null)?.takeIf { it == "Root" || it == "Accessibility" },
    )
    internal val inputBackend = mutableInputBackend.asStateFlow()
    private val mutableVolumeStop = MutableStateFlow(storage.getBoolean("volume_stop", true))
    val volumeStop = mutableVolumeStop.asStateFlow()
    private val mutableVolumePause = MutableStateFlow(storage.getBoolean("accessibility_volume_pause", false))
    val volumePause = mutableVolumePause.asStateFlow()
    private val mutableRecent = MutableStateFlow(storage.all.mapNotNull { (key, value) ->
        if (key.startsWith(RECENT_PREFIX) && value is Long) key.removePrefix(RECENT_PREFIX) to value else null
    }.toMap())
    val recent = mutableRecent.asStateFlow()

    fun setTheme(mode: ThemeMode) = updateAppearance { copy(theme = mode) }

    fun updateAppearance(change: StudioAppearance.() -> StudioAppearance) {
        val previous = mutableAppearance.value
        val next = previous.change()
        if (previous == next) return
        storage.edit()
            .putString("theme", next.theme.name)
            .putString("seed", next.seed?.name)
            .putString("home_layout", next.layout.name)
            .putStringSet("studio_tabs", next.tabs.map(StudioTab::name).toSet())
            .putBoolean("navigation_labels", next.showLabels)
            .putBoolean("hide_navigation_on_scroll", next.hideOnScroll)
            .putBoolean("studio_blur", next.blur)
            .putBoolean("studio_glass", next.glass)
            .putBoolean("studio_haptics", next.haptics)
            .putBoolean("studio_reduce_effects", next.reducedEffects)
            .putFloat("studio_scale", next.scale)
            .putBoolean("predictive_back", next.predictiveBack)
            .putString("language", next.language.name)
            .putString("launcher", next.launcher.name)
            .putString("navigation_style", next.navigationStyle.name)
            .apply()
        mutableAppearance.value = next
    }
    fun setRange(range: PlaybackRange) {
        storage.edit().putString("default_range", range.name).apply()
        mutableRange.value = range
    }

    fun setSpeed(speed: Double) {
        if (speed == mutableSpeed.value) return
        storage.edit().putInt("speed_step", PlaybackSpeed.step(speed)).remove("fast").apply()
        mutableSpeed.value = speed
    }

    internal fun setInputBackend(name: String) {
        require(name == "Root" || name == "Accessibility")
        storage.edit().putString("input_backend", name).apply()
        mutableInputBackend.value = name
    }

    fun setVolumeStop(enabled: Boolean) {
        storage.edit().putBoolean("volume_stop", enabled).apply()
        mutableVolumeStop.value = enabled
    }

    fun setVolumePause(enabled: Boolean) {
        storage.edit().putBoolean("accessibility_volume_pause", enabled).apply()
        mutableVolumePause.value = enabled
    }

    fun recordSession(songId: String, now: Long = System.currentTimeMillis()) {
        val previous = mutableRecent.value
        val updated = (previous + (songId to now)).entries.sortedByDescending { it.value }
            .take(50).associate { it.key to it.value }
        storage.edit().apply {
            (previous.keys - updated.keys).forEach { remove(RECENT_PREFIX + it) }
            putLong(RECENT_PREFIX + songId, now)
        }.apply()
        mutableRecent.value = updated
    }

    fun removeHistory(songId: String) {
        storage.edit().remove(RECENT_PREFIX + songId).apply()
        mutableRecent.value = mutableRecent.value - songId
    }

    companion object { private const val RECENT_PREFIX = "played_" }

    internal fun reloadAfterRestore() {
        val restored = PlayerPreferences(storage)
        mutableAppearance.value = restored.appearance.value
        mutableSpeed.value = restored.speed.value
        mutableRange.value = restored.range.value
        mutableVolumePause.value = restored.volumePause.value
        mutableVolumeStop.value = restored.volumeStop.value
        mutableInputBackend.value = restored.inputBackend.value
        mutableRecent.value = restored.recent.value
    }
}
