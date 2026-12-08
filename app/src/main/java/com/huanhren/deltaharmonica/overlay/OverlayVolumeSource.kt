package com.huanhren.deltaharmonica.overlay

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.view.View
import android.widget.TextView
import com.huanhren.deltaharmonica.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class OverlayMediaVolume(val level: Int, val min: Int, val max: Int, val adjustable: Boolean) {
    val percent get() = (level * 100 / max.coerceAtLeast(1)).coerceIn(0, 100)
    val canLower get() = adjustable && level > min
    val canRaise get() = adjustable && level < max
}

internal class OverlayVolumeSource(
    ownerScope: CoroutineScope,
    read: suspend () -> OverlayMediaVolume?,
    private val adjust: (Int) -> Unit,
) {
    private val lifecycle = SupervisorJob(ownerScope.coroutineContext[Job])
    private val scope = CoroutineScope(ownerScope.coroutineContext + lifecycle)
    private val refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    // Public stream queries cover hardware keys and other apps without a private broadcast.
    private val ticks = flow {
        while (true) {
            emit(Unit)
            delay(500)
        }
    }
    val snapshots = merge(ticks, refresh).map { read() }
        .stateIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)

    fun change(step: Int) {
        adjust(step)
        refresh.tryEmit(Unit)
    }

    fun close() = lifecycle.cancel()

    fun bind(label: TextView, lower: View, raise: View) {
        fun apply(level: OverlayMediaVolume?) {
            label.text = if (level == null) label.context.getString(R.string.overlay_volume_unavailable)
                else label.context.getString(R.string.game_music_volume_percent, level.percent)
            lower.isEnabled = level?.canLower == true
            raise.isEnabled = level?.canRaise == true
        }
        apply(snapshots.value)
        val listener = object : View.OnAttachStateChangeListener {
            private var updateJob: Job? = null

            override fun onViewAttachedToWindow(view: View) {
                updateJob = scope.launch { snapshots.collect(::apply) }
            }

            override fun onViewDetachedFromWindow(view: View) {
                updateJob?.cancel()
                updateJob = null
            }
        }
        label.addOnAttachStateChangeListener(listener)
        if (label.isAttachedToWindow) listener.onViewAttachedToWindow(label)
    }
}

internal fun overlayVolumeSource(context: Context, scope: CoroutineScope): OverlayVolumeSource {
    val audio = context.getSystemService(AudioManager::class.java)
    return OverlayVolumeSource(scope, read = {
        withContext(Dispatchers.IO) {
            if (audio == null) return@withContext null
            runCatching {
                OverlayMediaVolume(
                    level = audio.getStreamVolume(AudioManager.STREAM_MUSIC),
                    min = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0,
                    max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                    adjustable = !audio.isVolumeFixed,
                )
            }.getOrNull()
        }
    }, adjust = { step ->
        val direction = if (step > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        try {
            audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
        } catch (_: RuntimeException) {
            // Some routes or system policies refuse volume adjustments.
        }
    })
}
