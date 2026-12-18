package com.huanhren.deltaharmonica.overlay

import com.huanhren.deltaharmonica.ui.messageText

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.widget.ImageView
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.annotation.StringRes
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.data.SongLibraryItem
import com.huanhren.deltaharmonica.model.InstrumentLayout
import com.huanhren.deltaharmonica.model.Region
import com.huanhren.deltaharmonica.model.SyncStatus
import com.huanhren.deltaharmonica.playback.PlaybackPreparation
import com.huanhren.deltaharmonica.playback.PlaybackProgress
import com.huanhren.deltaharmonica.playback.PlaybackSpeed
import com.huanhren.deltaharmonica.playback.PlaybackStatus
import com.huanhren.deltaharmonica.ui.AppViewModel
import com.huanhren.deltaharmonica.ui.PlaybackRange
import com.huanhren.deltaharmonica.ui.currentPlaybackControls
import com.huanhren.deltaharmonica.ui.playbackControls
import com.huanhren.deltaharmonica.ui.sessionFraction
import com.huanhren.deltaharmonica.ui.sessionStatus
import com.huanhren.deltaharmonica.ui.songDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The service owns the window and input lifecycle; this panel projects the shared playback state. */
internal class GamePlayerPanel(
    private var style: OverlayStyle,
    private val model: AppViewModel,
    private val layout: () -> InstrumentLayout?,
    private val onResize: () -> Unit,
    private val drag: (View, (() -> Unit)?) -> Unit,
    private val onClose: () -> Unit,
    private val onArm: () -> Unit,
    private val scope: CoroutineScope,
    private val musicPrefs: MusicCenterPreferences,
    private val onKeyboard: (Boolean) -> Unit,
    private var displayHeight: Int,
    private var displayWidth: Int = style.context.resources.displayMetrics.widthPixels,
    private val renderBlocked: () -> Boolean = { false },
) {
    private enum class Page { BUBBLE, PLAYER, MUSIC, SYNC, CONFIRM }

    private val context get() = style.context
    val view = FrameLayout(context)
    private var page = Page.BUBBLE
    val minimized get() = page == Page.BUBBLE
    val collapsedWidth get() = maxOf(style.dp(124), style.touchSize)
    val collapsedHeight get() = style.touchSize
    val preferredWidth get() = if (page == Page.MUSIC) maxOf(style.dp(405), style.touchSize * 4 + style.dp(40))
        else maxOf(style.dp(344), style.touchSize * 5 + style.dp(36))
    val sizingMode get() = page.ordinal
    val screenMargin get() = style.dp(8)
    private val headerHeight get() = maxOf(style.touchSize,
        style.dp((44 * context.resources.configuration.fontScale.coerceAtLeast(1f)).roundToInt()))
    private val compactHeight get() = displayHeight < style.dp(432)

    private val workspace get() = model.midiWorkspace
    private var startAfterSync = false
    private var selectedRegion: Region? = null
    private var selectedSemitone: Boolean? = null
    private var calibrated = false
    private var localError: String? = null
    private var status: TextView? = null
    private var progressBar: ProgressBar? = null
    private var note: TextView? = null
    private var time: TextView? = null
    private var start: View? = null
    private var stop: View? = null
    private var lastBusy = false
    private var warningPage = 0
    private var ownedConfirmation = false
    private var preflightJob: Job? = null
    private var musicCenter: GameMusicCenter? = null
    val mediaVolume = overlayVolumeSource(context, scope)
    private var semitoneSwitch: Switch? = null
    private var bubbleButton: View? = null
    private var bubbleStatus: TextView? = null
    private var bubbleIndicators: List<GradientDrawable> = emptyList()
    private var bubbleReach = -1
    private var bubblePhase: PlaybackStatus? = null
    private var pendingRender = false

    init {
        view.trackRoundedGameTouchRegion { style.gamePanelRadius(minimized) }
        render()
    }

    fun flushPendingRender() {
        if (pendingRender) render()
    }

    fun updateStyle(next: OverlayStyle) {
        style = next
        render()
    }

    fun markBounds(width: Int, height: Int) {
        if (height == displayHeight && width == displayWidth) {
            onResize()
            return
        }
        displayHeight = height
        displayWidth = width
        render()
    }

    fun refresh() {
        if (minimized || page == Page.MUSIC) return
        if (page == Page.CONFIRM && PlaybackPreparation.progress.value.phase != PlaybackStatus.CONFIRMING) {
            ownedConfirmation = false
            page = Page.PLAYER
        }
        render()
    }

    fun applySemitonePreference(checked: Boolean) {
        semitoneSwitch?.let { if (it.isChecked != checked) it.isChecked = checked }
    }

    fun dispose() {
        preflightJob?.cancel()
        mediaVolume.close()
        musicCenter?.dispose()
        musicCenter = null
        cancelOwnedConfirmation()
        syncWorkspaceDialogFlags(Page.BUBBLE)
    }

    private fun syncWorkspaceDialogFlags(target: Page) {
        workspace.stateDialog = target == Page.SYNC
        workspace.confirmPlayback = target == Page.CONFIRM
    }

    private fun cancelOwnedConfirmation() {
        if (ownedConfirmation) model.cancelPreflight()
        ownedConfirmation = false
    }

    fun applyProgress(progress: PlaybackProgress) {
        val controls = playbackControls(progress, PlaybackPreparation.activeRunner != null, PlaybackPreparation.cancelPendingStart != null)
        val busy = !controls.canStart
        val refreshControls = lastBusy != busy
        lastBusy = busy
        if (refreshControls && !minimized && page != Page.MUSIC && !ownedConfirmation) {
            render()
            return
        }
        val phaseLabel = label(sessionStatus(progress))
        val reached = when (progress.phase) {
            PlaybackStatus.COMPLETED -> bubbleIndicators.size
            else -> (sessionFraction(progress) * bubbleIndicators.size).toInt()
        }
        if (bubbleButton != null && (reached != bubbleReach || bubblePhase != progress.phase)) {
            bubbleReach = reached
            bubbleIndicators.forEachIndexed { index, dot ->
                dot.setColor(when {
                    progress.phase == PlaybackStatus.FAILED && index == 0 -> style.error
                    index >= reached -> style.track
                    progress.phase == PlaybackStatus.PLAYING -> style.accent
                    else -> style.secondaryForeground
                })
            }
        }
        if (bubbleButton != null && bubblePhase != progress.phase) {
            bubblePhase = progress.phase
            bubbleStatus?.text = label(when (progress.phase) {
                PlaybackStatus.PLAYING -> R.string.overlay_bubble_playing
                PlaybackStatus.PAUSING, PlaybackStatus.PAUSED -> R.string.overlay_bubble_paused
                PlaybackStatus.FAILED -> R.string.overlay_bubble_failed
                PlaybackStatus.COMPLETED -> R.string.overlay_bubble_finished
                PlaybackStatus.READY -> R.string.overlay_bubble_ready
                else -> R.string.overlay_bubble_waiting
            })
            bubbleButton?.let { bubble ->
                if (Build.VERSION.SDK_INT >= 30) bubble.stateDescription = phaseLabel
                else bubble.contentDescription = "${label(R.string.overlay_expand)} · $phaseLabel"
            }
        }
        status?.text = when (progress.phase) {
            PlaybackStatus.READY -> label(R.string.overlay_ready)
            PlaybackStatus.CHECKING -> label(R.string.overlay_checking)
            PlaybackStatus.CONFIRMING -> label(R.string.overlay_confirm)
            PlaybackStatus.WAITING_FOR_GAME -> label(R.string.overlay_wait_game)
            PlaybackStatus.PLAYING -> label(R.string.overlay_playing)
            PlaybackStatus.PAUSING -> label(R.string.session_pausing)
            PlaybackStatus.PAUSED -> label(R.string.session_paused)
            PlaybackStatus.STOPPING -> label(R.string.overlay_stopping)
            PlaybackStatus.COMPLETED -> phaseLabel
            PlaybackStatus.FAILED -> label(R.string.overlay_failure_detail, progress.state)
        }
        status?.setTextColor(if (progress.phase == PlaybackStatus.FAILED) style.error else style.secondaryForeground)
        note?.text = progress.current?.let {
            val key = if (it.startsWith("NOTE_")) it.removePrefix("NOTE_").toIntOrNull() else null
            val name = key?.let { number -> label(R.string.overlay_key, number) } ?: it
            label(R.string.overlay_progress_note, name, progress.completed, progress.total)
        } ?: label(R.string.overlay_progress_count, progress.completed, progress.total)
        time?.text = label(R.string.overlay_playback_time,
            songDuration(progress.elapsedMs.coerceAtMost(progress.durationMs)), songDuration(progress.durationMs))
        progressBar?.progress = (sessionFraction(progress) * 1000).toInt()
        start?.isEnabled = allowed() && workspace.report != null && layout() != null
        stop?.isEnabled = controls.canStop
    }

    private fun label(@StringRes id: Int, vararg args: Any) =
        if (args.isEmpty()) context.getString(id) else context.getString(id, *args)

    private fun allowed() = currentPlaybackControls().canStart &&
        !model.imports.state.value.active && !model.libraryBusy.value

    private fun open(next: Page) {
        if (page == Page.CONFIRM && next != Page.CONFIRM) cancelOwnedConfirmation()
        if (page == Page.MUSIC && next != Page.MUSIC) musicCenter?.hide()
        if (next == Page.BUBBLE) preflightJob?.cancel()
        page = next
        syncWorkspaceDialogFlags(next)
        localError = null
        render()
    }

    private fun render() {
        if (renderBlocked()) {
            pendingRender = true
            return
        }
        pendingRender = false
        status = null
        progressBar = null
        note = null
        time = null
        start = null
        stop = null
        semitoneSwitch = null
        bubbleButton = null
        bubbleStatus = null
        bubbleIndicators = emptyList()
        bubbleReach = -1
        bubblePhase = null
        view.removeAllViews()
        if (minimized) {
            view.background = null
            val bubble = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                val fill = style.gamePanelBackground(capsule = true)
                val ripple = ColorStateList.valueOf((style.accent and 0x00ffffff) or 0x33000000)
                background = RippleDrawable(ripple, fill, null)
                setPadding(style.dp(10), 0, style.dp(8), 0)
                contentDescription = label(R.string.overlay_expand)
                isFocusable = true
                setOnClickListener { open(Page.PLAYER) }
            }
            val holes = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                bubbleIndicators = List(3) { index ->
                    GradientDrawable().apply { shape = GradientDrawable.OVAL }.also { dot ->
                        addView(View(context).apply { background = dot },
                            LinearLayout.LayoutParams(style.dp(6), style.dp(6)).apply {
                                if (index > 0) marginStart = style.dp(3)
                            })
                    }
                }
            }
            bubble.addView(holes, LinearLayout.LayoutParams(-2, -1))
            bubbleStatus = style.text("", 13f, strong = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }.also {
                bubble.addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginStart = style.dp(5)
                })
            }
            bubbleButton = bubble
            view.addView(bubble, FrameLayout.LayoutParams(-1, -1))
            drag(bubble) { open(Page.PLAYER) }
            applyProgress(PlaybackPreparation.progress.value)
            onResize()
            return
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(style.dp(12), style.dp(8), style.dp(12), style.dp(8))
        }
        view.background = style.gamePanelBackground()
        addHeader(card)
        if (page == Page.MUSIC) {
            val center = music()
            val contentHeight = minOf(style.dp(348),
                (displayHeight - headerHeight - screenMargin * 2 - card.paddingTop - card.paddingBottom).coerceAtLeast(1))
            (center.view.parent as? LinearLayout)?.removeView(center.view)
            card.addView(center.view, LinearLayout.LayoutParams(-1, contentHeight))
            center.show(duringPlayback = false)
            view.addView(card, FrameLayout.LayoutParams(-1, -2))
            onResize()
            return
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, style.dp(6), 0, 0)
        }
        when (page) {
            Page.SYNC -> addSync(body)
            Page.CONFIRM -> addConfirmation(body)
            else -> addPlayer(body)
        }
        val maxHeight = (displayHeight - screenMargin * 2 - card.paddingTop - card.paddingBottom - headerHeight)
            .coerceAtLeast(0)
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) maxHeight
                    else minOf(maxHeight, MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST))
            }
        }
        scroll.addView(body, LinearLayout.LayoutParams(-1, -2))
        card.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        view.addView(card, FrameLayout.LayoutParams(-1, -2))
        lastBusy = !currentPlaybackControls().canStart
        applyProgress(PlaybackPreparation.progress.value)
        onResize()
    }

    private fun addHeader(card: LinearLayout) {
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val handle = ImageView(context).apply {
            setImageDrawable(style.gameIcon(GameOverlayIcon.DRAG, 18, style.secondaryForeground))
            contentDescription = label(R.string.overlay_drag_handle)
            scaleType = ImageView.ScaleType.CENTER
        }
        header.addView(handle, LinearLayout.LayoutParams(style.touchSize, headerHeight))
        drag(handle, null)
        val heading = style.text(when (page) {
            Page.MUSIC -> label(R.string.game_music_center)
            Page.SYNC -> label(R.string.overlay_sync)
            Page.CONFIRM -> label(R.string.overlay_confirm)
            else -> workspace.name.ifBlank { label(R.string.overlay_none) }
        }, 17f, strong = true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(style.dp(3), 0, style.dp(8), 0)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        header.addView(heading, LinearLayout.LayoutParams(0, headerHeight, 1f))
        val navigatingMusic = page == Page.MUSIC
        header.addView(style.gameIconButton(
            if (navigatingMusic) GameOverlayIcon.BACK else GameOverlayIcon.CHEVRON_DOWN,
            label(if (navigatingMusic) R.string.action_back else R.string.overlay_minimize), quiet = true,
        ) {
            open(if (page == Page.MUSIC) Page.PLAYER else Page.BUBBLE)
        }, LinearLayout.LayoutParams(style.touchSize, style.touchSize).apply { marginStart = style.dp(4) })
        header.addView(style.gameIconButton(GameOverlayIcon.CLOSE, label(R.string.overlay_close), quiet = true) {
            dispose()
            onClose()
        }, LinearLayout.LayoutParams(style.touchSize, style.touchSize).apply { marginStart = style.dp(8) })
        card.addView(header)
    }

    private fun addPlayer(body: LinearLayout) {
        if (!compactHeight) addPlaybackStatus(body)
        val canStart = allowed() && workspace.report != null && layout() != null
        val canStop = currentPlaybackControls().canStop
        addRow(body) {
            start = control(label(R.string.overlay_start), primary = true, icon = GameOverlayIcon.PLAY,
                enabled = canStart) { beginFromLoadedTrack() }
            stop = control(label(R.string.overlay_stop), stopAction = true,
                icon = GameOverlayIcon.STOP, enabled = canStop) { PlaybackPreparation.stopPlayback() }
        }
        localError?.let { error ->
            body.addView(style.text(error).apply {
                setTextColor(style.error)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            })
        }
        addRow(body) {
            control(label(R.string.game_music_center), enabled = allowed()) { open(Page.MUSIC) }
            control(label(R.string.overlay_sync_action), enabled = allowed()) { openSync(start = false) }
        }
        addQuickOptions(body)
        if (layout() == null) body.addView(style.text(label(R.string.overlay_needs_layout)))
        if (compactHeight) addPlaybackStatus(body)
        addRule(body)
        addRow(body) {
            PlaybackRange.entries.forEach { value ->
                val name = when (value) {
                    PlaybackRange.FIRST_8 -> R.string.overlay_8_notes
                    PlaybackRange.FIRST_16 -> R.string.overlay_16_notes
                    PlaybackRange.ALL -> R.string.overlay_full
                }
                control(label(name), workspace.range == value, enabled = allowed(), quiet = true) {
                    model.changePlan { range = value }
                    render()
                }
            }
        }
        addSpeedSlider(body)
        addRow(body) {
            iconControl(GameOverlayIcon.BACK, R.string.game_music_previous, enabled = allowed() && adjacentSong(-1) != null) {
                adjacentSong(-1)?.let { selectTrack(it) }
            }
            iconControl(GameOverlayIcon.NEXT, R.string.game_music_next, enabled = allowed() && adjacentSong(1) != null) {
                adjacentSong(1)?.let { selectTrack(it) }
            }
        }
    }

    private fun addSpeedSlider(body: LinearLayout) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val value = style.text(PlaybackSpeed.label(workspace.speed), 14f, strong = true).apply {
            fontFeatureSettings = "'tnum'"
            minEms = 3
            gravity = Gravity.CENTER
        }
        row.addView(value)
        val slider = SeekBar(context).apply {
            max = PlaybackSpeed.MAX - PlaybackSpeed.MIN
            progress = PlaybackSpeed.step(workspace.speed) - PlaybackSpeed.MIN
            isEnabled = allowed()
            contentDescription = label(R.string.player_speed_title)
            progressTintList = ColorStateList.valueOf(style.accent)
            progressBackgroundTintList = ColorStateList.valueOf(style.track)
            thumbTintList = ColorStateList.valueOf(style.accent)
            if (Build.VERSION.SDK_INT >= 30) stateDescription = value.text
            // ScrollView can intercept a horizontal drag. SeekBar also calls onStop on CANCEL.
            var cancelled = false
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> cancelled = false
                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelled = true
                }
                false
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                // Committing the shared speed rebuilds the panel, so wait for the end of a drag.
                private var dragging = false
                override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
                override fun onProgressChanged(bar: SeekBar, position: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val next = PlaybackSpeed.value(position + PlaybackSpeed.MIN)
                    value.text = PlaybackSpeed.label(next)
                    if (Build.VERSION.SDK_INT >= 30) bar.stateDescription = value.text
                    if (!dragging && allowed()) model.changePlan { speed = next }
                }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    dragging = false
                    if (cancelled || !allowed()) {
                        bar.progress = PlaybackSpeed.step(workspace.speed) - PlaybackSpeed.MIN
                        value.text = PlaybackSpeed.label(workspace.speed)
                        if (Build.VERSION.SDK_INT >= 30) bar.stateDescription = value.text
                        return
                    }
                    val next = PlaybackSpeed.value(bar.progress + PlaybackSpeed.MIN)
                    if (next != workspace.speed && allowed()) model.changePlan { speed = next }
                }
            })
        }
        row.addView(slider, LinearLayout.LayoutParams(0, style.touchSize, 1f))
        row.addView(style.button(label(R.string.reset_speed), quiet = true) {
            if (allowed()) model.changePlan { speed = 1.0 }
        }.apply { isEnabled = allowed() && workspace.speed != 1.0 })
        body.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun addQuickOptions(body: LinearLayout) {
        val usable = minOf(preferredWidth, displayWidth - screenMargin * 2) - style.dp(24)
        val twoColumns = usable >= style.touchSize * 5 + style.dp(12)
        val options = LinearLayout(context).apply {
            orientation = if (twoColumns) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            setPadding(0, style.dp(4), 0, style.dp(4))
        }
        val volume = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val volumeLabel = style.text("", 13f, strong = true).apply {
            setPadding(style.dp(4), 0, 0, 0)
            fontFeatureSettings = "'tnum'"
        }
        if (twoColumns) volume.addView(volumeLabel)
        addRow(volume) {
            if (!twoColumns) addLabel(volumeLabel)
            val lower = iconControl(GameOverlayIcon.VOL_DOWN, R.string.game_music_volume_down) { mediaVolume.change(-1) }
            val raise = iconControl(GameOverlayIcon.VOL_UP, R.string.game_music_volume_up) { mediaVolume.change(1) }
            mediaVolume.bind(volumeLabel, lower, raise)
        }
        options.addView(createSemitoneSwitch(), if (twoColumns) LinearLayout.LayoutParams(0, -2, 1f)
            else LinearLayout.LayoutParams(-1, -2))
        options.addView(volume, if (twoColumns) LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = style.dp(8) }
            else LinearLayout.LayoutParams(-1, -2))
        body.addView(options, LinearLayout.LayoutParams(-1, -2))
    }

    private fun addRule(body: LinearLayout) {
        body.addView(View(context).apply { setBackgroundColor(style.divider) },
            LinearLayout.LayoutParams(-1, 1).apply {
                topMargin = style.dp(6)
                bottomMargin = style.dp(2)
            })
    }

    private fun createSemitoneSwitch(): Switch {
        val states = arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_checked), intArrayOf())
        val toggle = Switch(context).apply {
            text = label(R.string.player_skip_semitone)
            textSize = style.sp(14f)
            maxLines = 2
            setTextColor(ColorStateList(arrayOf(states[0], states[2]), intArrayOf(style.secondaryForeground, style.foreground)))
            trackTintList = ColorStateList(states, intArrayOf(style.track, style.accent, style.track))
            thumbTintList = ColorStateList(states, intArrayOf(style.secondaryForeground, style.accent, style.foreground))
            minimumHeight = style.touchSize
            switchMinWidth = style.dp(44)
            switchPadding = style.dp(8)
            setPadding(style.dp(3), 0, style.dp(4), 0)
            isEnabled = allowed()
            isChecked = workspace.skipSemitone
            setOnCheckedChangeListener { _, checked ->
                if (checked != workspace.skipSemitone) model.setSkipSemitone(checked)
            }
        }
        semitoneSwitch = toggle
        return toggle
    }

    private fun addPlaybackStatus(body: LinearLayout) {
        val stateLine = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(style.dp(3), 0, style.dp(3), style.dp(4))
        }
        note = style.text("", 14f, strong = true).apply {
            fontFeatureSettings = "'tnum'"
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }.also { stateLine.addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = style.dp(8) }) }
        status = style.text("", 12f).apply {
            gravity = Gravity.END
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }.also { stateLine.addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        body.addView(stateLine)
        progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(style.accent)
            progressBackgroundTintList = ColorStateList.valueOf(style.track)
            contentDescription = label(R.string.overlay_progress)
        }.also { body.addView(it, LinearLayout.LayoutParams(-1, style.dp(8))) }
        time = style.text("", 12f).apply {
            fontFeatureSettings = "'tnum'"
            gravity = Gravity.END
            setPadding(style.dp(3), 0, style.dp(3), 0)
        }.also { body.addView(it) }
    }

    private fun openSync(start: Boolean) {
        val runtime = PlaybackPreparation.runtimeState.value
        selectedRegion = runtime.pitchRegion
        selectedSemitone = runtime.semitoneEnabled
        startAfterSync = start
        open(Page.SYNC)
    }

    fun music(): GameMusicCenter = musicCenter ?: GameMusicCenter(style, model, scope, musicPrefs, layout, onKeyboard) {
        open(Page.PLAYER)
        beginFromLoadedTrack()
    }.also { musicCenter = it }

    fun prepareForPlayback() {
        releaseMusicKeyboard()
        if (page == Page.MUSIC) open(Page.PLAYER)
    }

    fun releaseMusicKeyboard() {
        musicCenter?.releaseKeyboard()
    }

    fun adjacentSong(step: Int): String? {
        val ids = model.songs.items.value.filterNot { it.id in model.songs.problems.value }.map(SongLibraryItem::id)
        return adjacentTrack(ids, workspace.songId, step)
    }

    fun selectTrack(id: String, play: Boolean = false) {
        if (!allowed()) return
        model.activateSong(id) { error ->
            if (!view.isAttachedToWindow) return@activateSong
            if (error == null) {
                open(Page.PLAYER)
                if (play) beginFromLoadedTrack()
            } else {
                localError = view.resources.messageText(error)
                render()
            }
        }
    }

    private fun beginFromLoadedTrack() {
        val unmapped = workspace.report?.compatibility?.unmappedCount ?: 0
        if (unmapped > 0) {
            localError = label(R.string.overlay_unmapped_next, unmapped)
            render()
            return
        }
        if (PlaybackPreparation.runtimeState.value.syncStatus == SyncStatus.USER_CONFIRMED) preflight()
        else openSync(start = true)
    }

    private fun addSync(body: LinearLayout) {
        body.addView(style.text(label(R.string.overlay_sync_hint)))
        addRow(body) {
            Region.entries.forEach { value ->
                val name = when (value) {
                    Region.LOW -> R.string.overlay_low
                    Region.NATURAL -> R.string.overlay_natural
                    Region.HIGH -> R.string.overlay_high
                }
                control(label(name), selectedRegion == value) {
                    selectedRegion = value
                    render()
                }
            }
        }
        addRow(body) {
            control(label(R.string.overlay_semitone_off), selectedSemitone == false) { selectedSemitone = false; render() }
            control(label(R.string.overlay_semitone_on), selectedSemitone == true) { selectedSemitone = true; render() }
        }
        addRow(body) {
            control(label(R.string.action_back)) { open(Page.PLAYER) }
            control(label(R.string.action_confirm), primary = true, enabled = allowed() && selectedRegion != null && selectedSemitone != null) {
                if (!allowed()) return@control
                PlaybackPreparation.runtimeState.value = PlaybackPreparation.runtimeState.value
                    .confirmRegion(requireNotNull(selectedRegion)).confirmSemitone(requireNotNull(selectedSemitone))
                open(Page.PLAYER)
                if (startAfterSync) preflight()
            }
        }
    }

    private fun preflight() {
        if (preflightJob?.isActive == true) return
        preflightJob = scope.launch {
            if (model.startPreflight(layout(), Settings.canDrawOverlays(context))) {
                calibrated = PlaybackPreparation.controlsConfirmed
                warningPage = 0
                ownedConfirmation = true
                open(Page.CONFIRM)
            }
        }
    }

    private fun addConfirmation(body: LinearLayout) {
        val plan = workspace.dryRun ?: return
        body.addView(style.text(context.resources.getQuantityString(
            R.plurals.overlay_estimate, plan.events.size, plan.events.size, songDuration(plan.estimatedTotalMs),
        )))
        if (plan.adjustedSemitoneNotes > 0) {
            body.addView(style.text(label(R.string.player_skip_semitone_count, plan.adjustedSemitoneNotes)))
        }
        val pageSize = 12
        val last = (plan.warnings.size - 1) / pageSize
        warningPage = warningPage.coerceIn(0, last)
        if (last > 0) {
            body.addView(style.text(label(R.string.player_page_count, warningPage + 1, last + 1)))
            addRow(body) {
                control(label(R.string.player_prev_page), enabled = warningPage > 0) { warningPage--; render() }
                control(label(R.string.player_next_page), enabled = warningPage < last) { warningPage++; render() }
            }
        }
        val first = warningPage * pageSize
        plan.warnings.subList(first, minOf(first + pageSize, plan.warnings.size)).forEach {
            body.addView(style.text(it))
        }
        addRow(body) {
            control(label(if (calibrated) R.string.overlay_calibrated else R.string.overlay_confirm_calibration), calibrated) {
                calibrated = !calibrated
                render()
            }
        }
        addRow(body) {
            control(label(R.string.action_cancel)) { open(Page.PLAYER) }
            control(label(R.string.overlay_confirm_start), primary = true, enabled = calibrated) {
                ownedConfirmation = false
                page = Page.PLAYER
                syncWorkspaceDialogFlags(Page.PLAYER)
                model.confirmPreflight(onArm)
                render()
            }
        }
    }

    private fun addRow(body: LinearLayout, content: ControlRow.() -> Unit) {
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, style.dp(4), 0, style.dp(2))
        }
        ControlRow(row).content()
        body.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private inner class ControlRow(private val row: LinearLayout) {
        fun control(
            label: String,
            selected: Boolean = false,
            primary: Boolean = false,
            stopAction: Boolean = false,
            enabled: Boolean = true,
            icon: GameOverlayIcon? = null,
            quiet: Boolean = false,
            action: () -> Unit,
        ): View {
            val button = style.button(label, selected, primary, stop = stopAction, quiet = quiet, icon = icon, action = action).apply {
                isEnabled = enabled
            }
            row.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (row.childCount > 0) marginStart = style.dp(4)
            })
            return button
        }

        fun iconControl(icon: GameOverlayIcon, @StringRes name: Int, enabled: Boolean = true, action: () -> Unit): View {
            val button = style.gameIconButton(icon, label(name), action = action).apply { isEnabled = enabled }
            row.addView(button, LinearLayout.LayoutParams(style.touchSize, style.touchSize).apply { marginStart = style.dp(4) })
            return button
        }

        fun addLabel(text: TextView) {
            row.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }
}
