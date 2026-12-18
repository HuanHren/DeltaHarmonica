package com.huanhren.deltaharmonica.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.huanhren.deltaharmonica.model.InstrumentLayout
import kotlinx.coroutines.flow.first

val Context.layoutDataStore by preferencesDataStore(name = "instrument_layout")

class LayoutRepository(private val store: DataStore<Preferences>) {
    private val key = stringPreferencesKey("layout_json")
    private val backupKey = stringPreferencesKey("layout_json_v1_backup")
    suspend fun load(): InstrumentLayout? = store.data.first()[key]?.let(LayoutCodec::decode)
    suspend fun save(layout: InstrumentLayout) = write(layout) {}

    /** Compare the original snapshot inside the same DataStore transaction as the write. */
    internal suspend fun saveDraft(layout: InstrumentLayout, expected: InstrumentLayout?) = write(layout) {
        check(it == expected) { "校准已在另一处更新，请重新打开校准后再编辑" }
    }

    private suspend fun write(layout: InstrumentLayout, checkBase: (InstrumentLayout?) -> Unit) {
        val encoded = LayoutCodec.encode(layout)
        store.edit { preferences ->
            val previous = preferences[key]
            checkBase(previous?.let(LayoutCodec::decode))
            previous?.let { old ->
                if (LayoutCodec.isLegacy(old) && preferences[backupKey] == null) preferences[backupKey] = old
            }
            preferences[key] = encoded
        }
    }
    suspend fun legacyBackup(): String? = store.data.first()[backupKey]

    internal suspend fun restoreLayout(current: String?, legacy: String?) {
        current?.let(LayoutCodec::decode)
        legacy?.let(LayoutCodec::decode)
        store.edit { values ->
            if (current == null) values.remove(key) else values[key] = current
            if (legacy == null) values.remove(backupKey) else values[backupKey] = legacy
        }
    }
}
