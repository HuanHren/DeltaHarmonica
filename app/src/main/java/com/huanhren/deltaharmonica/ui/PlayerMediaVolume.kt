package com.huanhren.deltaharmonica.ui

import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.ui.theme.ProductSheet
import com.huanhren.deltaharmonica.ui.theme.StudioTheme
import com.huanhren.deltaharmonica.ui.theme.SupportingText
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.VolumeUp
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.Symbol

@Composable
internal fun PlayerMediaVolume() {
    val context = LocalContext.current
    val audio = remember(context) { context.getSystemService(AudioManager::class.java) }
    var open by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.player_media_volume)
    ArrowPreference(
        title,
        modifier = Modifier.testTag("player/volume"),
        startAction = {
            Symbol(MiuixIcons.Symbol.VolumeUp, contentDescription = null, modifier = Modifier.size(22.dp),
                tint = StudioTheme.colorScheme.onSurfaceSecondary)
        },
        insideMargin = PaddingValues(vertical = 13.dp),
        enabled = audio != null,
        onClick = { open = true },
    )
    if (open && audio != null) ProductSheet(title, { open = false }) {
        var volume by remember(audio) { mutableStateOf(audio.currentMediaVolume()) }
        val scope = rememberCoroutineScope()
        LifecycleResumeEffect(audio) {
            // Read platform changes made by the hardware keys or game overlay while the sheet is active.
            val refresh = scope.launch {
                while (isActive) {
                    volume = audio.currentMediaVolume()
                    delay(800)
                }
            }
            onPauseOrDispose { refresh.cancel() }
        }
        val current = volume
        if (current != null) {
            SupportingText(stringResource(R.string.game_music_volume_percent, current.percent))
        }
        if (current?.adjustable == true) {
            Slider(
                value = current.level.toFloat(),
                onValueChange = { value ->
                    val level = value.roundToInt()
                    if (volume?.level != level) {
                        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0) }
                        volume = audio.currentMediaVolume()
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("player/volume-slider").semantics {
                    contentDescription = title
                },
                valueRange = current.minimum.toFloat()..current.maximum.toFloat(),
                steps = (current.maximum - current.minimum - 1).coerceAtLeast(0),
            )
        } else {
            SupportingText(stringResource(R.string.player_volume_unavailable))
        }
    }
}

private data class MediaVolume(val level: Int, val minimum: Int, val maximum: Int, val fixed: Boolean) {
    val adjustable get() = !fixed && maximum > minimum
    val percent get() = ((level - minimum) * 100f / (maximum - minimum).coerceAtLeast(1)).roundToInt()
}

private fun AudioManager.currentMediaVolume(): MediaVolume? = runCatching {
    val stream = AudioManager.STREAM_MUSIC
    val minimum = if (Build.VERSION.SDK_INT >= 28) getStreamMinVolume(stream) else 0
    val maximum = getStreamMaxVolume(stream).coerceAtLeast(minimum)
    MediaVolume(getStreamVolume(stream).coerceIn(minimum, maximum), minimum, maximum, isVolumeFixed)
}.getOrNull()
