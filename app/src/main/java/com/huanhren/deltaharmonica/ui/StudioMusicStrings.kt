package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.message.*

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.model.Region
import com.huanhren.deltaharmonica.model.TouchTarget
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun musicDate(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalConfiguration.current.locales[0]))

@Composable
internal fun musicNumber(value: Number): String =
    NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(value)

@Composable
internal fun musicDuration(millis: Long?): String {
    val seconds = millis?.coerceAtLeast(0)?.div(1_000)
    return if (seconds == null) stringResource(R.string.music_duration_unknown)
    else stringResource(R.string.music_duration, seconds / 60, seconds % 60)
}

@Composable
internal fun musicRegion(region: Region?): String = stringResource(
    when (region) {
        Region.HIGH -> R.string.player_region_high
        Region.NATURAL -> R.string.player_region_natural
        Region.LOW -> R.string.player_region_low
        null -> R.string.player_unsynced
    }
)

@Composable
internal fun musicSemitone(enabled: Boolean?): String = stringResource(
    when (enabled) {
        true -> R.string.player_semitone_on
        false -> R.string.player_semitone_off
        null -> R.string.player_semitone_unsynced
    }
)

@Composable
internal fun musicTarget(target: TouchTarget): String = when (target.id) {
    "REGION_HIGH" -> if (target.label == "升调") musicRegion(Region.HIGH) else target.label
    "REGION_NATURAL" -> if (target.label == "自然音") musicRegion(Region.NATURAL) else target.label
    "REGION_LOW" -> if (target.label == "降调") musicRegion(Region.LOW) else target.label
    "SEMITONE_TOGGLE" -> if (target.label == "半音") stringResource(R.string.music_semitone) else target.label
    else -> target.label
}

@Composable
internal fun musicBackendStatus(status: com.huanhren.deltaharmonica.input.BackendStatus?): String =
    status?.let { it.code?.let { code -> messageText(Notice(code)) } ?: it.message }
        ?: stringResource(R.string.music_reading_status)

// Legacy scripts and external tool output can contain arbitrary user-supplied text.
internal fun musicDiagnostic(message: String): String = message
