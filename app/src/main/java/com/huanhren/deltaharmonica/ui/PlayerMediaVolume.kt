package com.huanhren.deltaharmonica.ui

import android.media.AudioManager
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import com.huanhren.deltaharmonica.playback.readMediaVolumeState
import com.huanhren.deltaharmonica.playback.setMediaVolumeLevel
import com.huanhren.deltaharmonica.ui.theme.ProductSheet
import com.huanhren.deltaharmonica.ui.theme.Spacing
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
internal fun PlayerMediaVolume(insideMargin: PaddingValues = PaddingValues(vertical = Spacing.item)) {
    val context = LocalContext.current
    val audio = remember(context) { context.getSystemService(AudioManager::class.java) }
    var open by rememberSaveable { mutableStateOf(false) }
    var volume by remember(audio) { mutableStateOf(audio?.readMediaVolumeState()) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(audio, open) {
        volume = audio?.readMediaVolumeState()
        val refresh = if (open && audio != null) {
            // Read platform changes made by hardware keys or game overlay while the sheet is active.
            scope.launch {
                while (isActive) {
                    volume = audio.readMediaVolumeState()
                    delay(600)
                }
            }
        } else null
        onPauseOrDispose { refresh?.cancel() }
    }
    val title = stringResource(R.string.player_media_volume)
    val summary = volume?.let { stringResource(R.string.game_music_volume_percent, it.percent) }
    ArrowPreference(
        title,
        summary = summary,
        modifier = Modifier.heightIn(min = Spacing.touchTarget).testTag("player/volume"),
        startAction = {
            Symbol(MiuixIcons.Symbol.VolumeUp, contentDescription = null, modifier = Modifier.size(22.dp),
                tint = StudioTheme.colorScheme.onSurfaceSecondary)
        },
        insideMargin = insideMargin,
        enabled = audio != null,
        onClick = {
            volume = audio?.readMediaVolumeState()
            open = true
        },
    )
    if (open && audio != null) ProductSheet(title, { open = false }) {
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
                        audio.setMediaVolumeLevel(level)
                        volume = audio.readMediaVolumeState()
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
