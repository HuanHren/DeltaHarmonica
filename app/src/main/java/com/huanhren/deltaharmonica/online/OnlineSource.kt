package com.huanhren.deltaharmonica.online

import androidx.annotation.StringRes
import com.huanhren.deltaharmonica.R

enum class OnlineSource(
    val key: String,
    @param:StringRes val label: Int,
    internal val prefix: String,
) {
    AZURE("azure", R.string.online_source_azure, "az."),
    ORIGINAL("dr-hydra-dfh-public", R.string.online_source_original, ""),
    TDHP("tdhp", R.string.online_source_tdhp, "td."),
    PRECISION("precision-midi-deltaforce", R.string.online_source_precision, "pm.");

    internal val hasCharts get() = this == ORIGINAL || this == AZURE

    companion object {
        private val midiId = Regex("[a-z0-9-]{1,28}")
        private val titleHash = Regex("[a-f0-9]{24}")
        internal val retired = mapOf(
            "sky." to "sky-piano", "mg." to "midicn-game", "mf." to "midicn-british", "mc." to "midicn-classical",
        )

        fun resolve(saved: String?) = entries.firstOrNull { it.key == saved } ?: AZURE

        fun fromId(id: String): OnlineSource? {
            if (OnlineLibraryProtocol.validId(id)) return ORIGINAL
            val source = entries.firstOrNull { it.prefix.isNotEmpty() && id.startsWith(it.prefix) } ?: return null
            val raw = id.removePrefix(source.prefix)
            return source.takeIf { if (source == AZURE) OnlineLibraryProtocol.validId(raw) else titleHash.matches(raw) }
        }

        internal fun wireId(id: String): String {
            require(fromId(id) == AZURE)
            return id.removePrefix(AZURE.prefix)
        }

        // Legacy keys are valid for local files, backup and favorites only.
        fun storedSourceKey(id: String): String? {
            fromId(id)?.let { return it.key }
            val prefix = retired.keys.firstOrNull { id.startsWith(it) } ?: return null
            val pattern = if (prefix == "sky.") titleHash else midiId
            return retired[prefix]?.takeIf { pattern.matches(id.removePrefix(prefix)) }
        }
    }
}
