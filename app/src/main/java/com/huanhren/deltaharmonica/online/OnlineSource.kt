package com.huanhren.deltaharmonica.online

import androidx.annotation.StringRes
import com.huanhren.deltaharmonica.R

enum class OnlineSource(
    val key: String,
    @param:StringRes val label: Int,
    internal val prefix: String,
    internal val category: String? = null,
) {
    SKY("sky-piano", R.string.online_source_sky, "sky."),
    TDHP("tdhp", R.string.online_source_tdhp, "td."),
    GAME("midicn-game", R.string.online_source_game, "mg.", "game"),
    FOLK("midicn-british", R.string.online_source_folk, "mf.", "folk-british"),
    CLASSICAL("midicn-classical", R.string.online_source_classical, "mc.", "classical-open"),
    PRECISION("precision-midi-deltaforce", R.string.online_source_precision, "pm."),
    ORIGINAL("dr-hydra-dfh-public", R.string.online_source_original, "");

    companion object {
        private val midiId = Regex("[a-z0-9-]{1,28}")
        private val titleHash = Regex("[a-f0-9]{24}")

        // Legacy IDs never contain a dot. Favorites resolve their source after a switch.
        fun fromId(id: String): OnlineSource? {
            if (OnlineLibraryProtocol.validId(id)) return ORIGINAL
            val source = entries.firstOrNull { it != ORIGINAL && id.startsWith(it.prefix) } ?: return null
            val pattern = if (source == SKY || source == TDHP || source == PRECISION) titleHash else midiId
            return source.takeIf { pattern.matches(id.removePrefix(source.prefix)) }
        }
    }
}
