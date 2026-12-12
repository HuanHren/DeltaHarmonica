package com.huanhren.deltaharmonica.overlay

import android.content.res.ColorStateList
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.annotation.StringRes
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.playback.PlaybackProgress
import com.huanhren.deltaharmonica.playback.PlaybackStatus
import com.huanhren.deltaharmonica.ui.sessionFraction
import com.huanhren.deltaharmonica.ui.sessionStatus
import com.huanhren.deltaharmonica.ui.songDuration

/** Compact controls remain visible while the regular player window is detached for input dispatch. */
internal class GameSessionBar(
    private val style: OverlayStyle,
    title: String,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    onToggleDetails: () -> Unit,
    onToggleMusic: (() -> Unit)? = null,
) {
    val compactWidth = (if (onToggleMusic != null) 4 else 3) * style.touchSize
    val compactHeight = style.touchSize
    val expandedWidth = maxOf(compactWidth, style.dp(272))
    val expandedHeight = style.touchSize + style.dp((84 * style.context.resources.configuration.fontScale.coerceAtLeast(1f)).toInt())

    val view = LinearLayout(style.context).apply {
        orientation = LinearLayout.VERTICAL
        background = style.gamePanelBackground()
        clipToOutline = true
        trackRoundedGameTouchRegion { style.gamePanelRadius() }
    }
    private val detailsToggle = style.gameIconButton(GameOverlayIcon.CHEVRON_DOWN, label(R.string.overlay_expand),
        quiet = true, action = onToggleDetails)
    private val music = onToggleMusic?.let { action ->
        style.gameIconButton(GameOverlayIcon.MUSIC, label(R.string.game_music_center), quiet = true, action = action)
    }
    private val pause = style.gameIconButton(GameOverlayIcon.PAUSE, label(R.string.session_pause), primary = true, action = onTogglePause)
    private val stop = style.gameIconButton(GameOverlayIcon.STOP, label(R.string.overlay_stop), stop = true, action = onStop)
    private val info = LinearLayout(style.context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(style.dp(12), 0, style.dp(12), style.dp(6))
        visibility = View.GONE
    }
    private val status = style.text("", 12f).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val timeline = ProgressBar(style.context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(style.accent)
        progressBackgroundTintList = ColorStateList.valueOf(style.track)
        contentDescription = label(R.string.overlay_progress)
    }
    var expanded = false
        private set
    private var showingResume = false

    init {
        val controls = LinearLayout(style.context).apply {
            gravity = Gravity.CENTER_VERTICAL
            listOfNotNull(detailsToggle, music, pause, stop).forEach { addView(it, LinearLayout.LayoutParams(0, style.touchSize, 1f)) }
        }
        view.addView(controls, LinearLayout.LayoutParams(-1, compactHeight))
        val heading = style.text(title, 15f, strong = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        info.addView(heading)
        info.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = style.dp(2) })
        info.addView(timeline, LinearLayout.LayoutParams(-1, style.dp(8)).apply { topMargin = style.dp(4) })
        info.minimumHeight = expandedHeight - compactHeight
        view.addView(info, LinearLayout.LayoutParams(-1, -2))
        setExpanded(false)
    }

    fun setExpanded(value: Boolean) {
        expanded = value
        info.visibility = if (value) View.VISIBLE else View.GONE
        detailsToggle.setImageDrawable(style.gameIcon(if (value) GameOverlayIcon.CHEVRON_UP else GameOverlayIcon.CHEVRON_DOWN))
        detailsToggle.contentDescription = label(if (value) R.string.overlay_minimize else R.string.overlay_expand)
    }

    fun update(progress: PlaybackProgress, canExpand: Boolean, canPause: Boolean, canUseMusic: Boolean = false) {
        val paused = progress.phase == PlaybackStatus.PAUSED
        if (showingResume != paused) {
            showingResume = paused
            pause.setImageDrawable(style.gameIcon(if (paused) GameOverlayIcon.PLAY else GameOverlayIcon.PAUSE))
            pause.contentDescription = label(if (paused) R.string.session_resume else R.string.session_pause)
        }
        if (Build.VERSION.SDK_INT >= 30) detailsToggle.stateDescription = label(sessionStatus(progress))
        pause.isEnabled = canPause && (paused || progress.phase == PlaybackStatus.PLAYING)
        detailsToggle.isEnabled = paused && canExpand
        music?.isEnabled = canUseMusic
        stop.isEnabled = progress.phase != PlaybackStatus.STOPPING
        if (expanded) {
            val phase = label(sessionStatus(progress))
            val time = style.context.getString(R.string.overlay_playback_time,
                songDuration(progress.elapsedMs.coerceAtMost(progress.durationMs)), songDuration(progress.durationMs))
            status.text = style.context.getString(R.string.session_overlay_timing, phase, time)
            timeline.progress = (sessionFraction(progress) * 1000).toInt()
        }
    }

    private fun label(@StringRes id: Int) = style.context.getString(id)
}
