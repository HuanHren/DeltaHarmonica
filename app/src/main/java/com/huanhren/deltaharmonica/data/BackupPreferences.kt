package com.huanhren.deltaharmonica.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.huanhren.deltaharmonica.DeltaHarmonicaApp
import com.huanhren.deltaharmonica.online.OnlineEntry
import com.huanhren.deltaharmonica.online.OnlineSource
import com.huanhren.deltaharmonica.update.releasePreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

/** Explicit allowlist. No access tokens, app identity, permissions, file URIs or input recovery state. */
internal class BackupPreferences(private val app: DeltaHarmonicaApp) {
    private val automatic = booleanPreferencesKey("automatic")
    private val groups = listOf("player_ui", "overlay_ui", "overlay_music")
    private fun store(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun kind(group: String, key: String): String? = when (group) {
        "overlay_ui" -> if (key.startsWith("anchor_") || key.matches(Regex("[xy](_[a-z]+)?"))) "float" else null
        "overlay_music" -> if (key in setOf("online_source", "favorites", "searches")) "text" else null
        "player_ui" -> when (key) {
            "theme", "seed", "home_layout", "language", "launcher", "navigation_style",
            "default_range", "input_backend" -> "text"
            "navigation_labels", "hide_navigation_on_scroll", "studio_blur", "studio_glass",
            "studio_reduce_effects", "studio_haptics", "predictive_back", "equivalent_octave", "skip_semitone",
            "volume_stop", "accessibility_volume_pause", "fast" -> "bool"
            "studio_tabs" -> "set"
            "studio_scale" -> "float"
            "speed_step" -> "int"
            else -> if (key.startsWith("played_")) "long" else null
        }
        else -> null
    }

    suspend fun snapshot() = BackupSettings(
        calibration = app.layouts.load()?.let(LayoutCodec::encode),
        previousLayout = app.layouts.legacyBackup(),
        automaticUpdates = app.releasePreferences.data.first()[automatic] ?: true,
        preferences = groups.associateWith { group ->
            store(group).all.mapNotNull { (key, value) ->
                val type = kind(group, key) ?: return@mapNotNull null
                val values = if (value is Set<*>) value.map { it as String } else listOf(value.toString())
                key to PreferenceValue(type, values)
            }.toMap()
        },
    )

    private suspend fun apply(settings: BackupSettings) {
        require(settings.preferences.keys == groups.toSet())
        val editors = groups.map { group ->
            val prefs = store(group)
            val editor = prefs.edit()
            prefs.all.keys.filter { kind(group, it) != null }.forEach(editor::remove)
            for ((key, entry) in settings.preferences.getValue(group)) {
                require(entry.kind == kind(group, key))
                if (entry.kind == "set") {
                    editor.putStringSet(key, entry.values.toSet())
                    continue
                }
                val value = entry.values.single()
                when (entry.kind) {
                    "bool" -> editor.putBoolean(key, value.toBooleanStrict())
                    "int" -> editor.putInt(key, value.toInt())
                    "long" -> editor.putLong(key, value.toLong())
                    "float" -> editor.putFloat(key, value.toFloat().also { require(it.isFinite()) })
                    "text" -> {
                        if (key == "favorites") require(Json.decodeFromString<List<OnlineEntry>>(value)
                            .all { OnlineSource.storedSourceKey(it.id) != null })
                        if (key == "searches") require(Json.decodeFromString<List<String>>(value).size <= 1000)
                        editor.putString(key, value)
                    }
                }
            }
            editor
        }
        app.layouts.restoreLayout(settings.calibration, settings.previousLayout)
        app.releasePreferences.edit { it[automatic] = settings.automaticUpdates }
        editors.forEach { check(it.commit()) }
        app.preferences.reloadAfterRestore()
    }

    /** Called from the repository IO worker while the newly imported records are still reversible. */
    fun restore(next: BackupSettings) = runBlocking {
        val before = snapshot()
        try {
            apply(next)
        } catch (e: Exception) {
            runCatching { apply(before) }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        }
    }
}
