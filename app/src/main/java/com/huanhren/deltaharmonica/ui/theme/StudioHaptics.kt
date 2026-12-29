package com.huanhren.deltaharmonica.ui.theme

import android.os.Build
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.preference.SwitchPreference

internal object SilentHaptics : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

@Composable
internal fun withTapFeedback(onClick: () -> Unit): () -> Unit {
    val feedback = LocalHapticFeedback.current
    return {
        feedback.performHapticFeedback(HapticFeedbackType.VirtualKey)
        onClick()
    }
}

@Composable
internal fun StudioSwitchPreference(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    insideMargin: PaddingValues = BasicComponentDefaults.InsideMargin,
) {
    val feedback = LocalHapticFeedback.current
    // The row and the thumb share one callback. Suppress the thumb's own pulse.
    CompositionLocalProvider(LocalHapticFeedback provides SilentHaptics) {
        SwitchPreference(checked, { next ->
            if (next != checked && enabled) {
                val type = when {
                    Build.VERSION.SDK_INT < 34 -> HapticFeedbackType.VirtualKey
                    next -> HapticFeedbackType.ToggleOn
                    else -> HapticFeedbackType.ToggleOff
                }
                feedback.performHapticFeedback(type)
                onCheckedChange(next)
            }
        }, title, modifier = modifier, summary = summary, enabled = enabled, insideMargin = insideMargin)
    }
}
