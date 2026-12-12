package com.huanhren.deltaharmonica.overlay

import android.content.Context
import android.media.AudioManager
import android.view.View
import android.widget.TextView
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.playback.MediaVolumeState
import com.huanhren.deltaharmonica.playback.adjustMediaVolumeStep
import com.huanhren.deltaharmonica.playback.readMediaVolumeState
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
    private val state = MediaVolumeState(level = level, minimum = min, maximum = max, fixed = !adjustable)
    val percent get() = state.percent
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
            audio?.readMediaVolumeState()?.let {
                OverlayMediaVolume(
                    level = it.level,
                    min = it.minimum,
                    max = it.maximum,
                    adjustable = it.adjustable,
                )
            }
        }
    }, adjust = { step ->
        audio?.adjustMediaVolumeStep(step)
    })
}
