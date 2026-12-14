package com.huanhren.deltaharmonica.overlay

import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.huanhren.deltaharmonica.ui.StudioAppearance
import com.huanhren.deltaharmonica.ui.theme.ShapeTokens
import com.huanhren.deltaharmonica.ui.theme.nativeThemeColors
import kotlin.math.roundToInt

internal class OverlayStyle(val context: Context, appearance: StudioAppearance) {
    private val dark = appearance.theme.forcedDark
        ?: (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    private val reducedMotion = appearance.reducedEffects
    private val scale = appearance.scale
    private val effects = appearance.effects(
        Build.VERSION.SDK_INT,
        context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true,
        ValueAnimator.areAnimatorsEnabled(),
    )
    private val seed = appearance.seed?.let { Color(it.hex) } ?: if (appearance.theme.monet && Build.VERSION.SDK_INT >= 31) {
        Color(context.getColor(
            if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_700,
        ))
    } else null
    private val palette = nativeThemeColors(dark, seed)
    private val surface = palette.surface
    private val accentColor = palette.primary
    private val ink = palette.onSurface.toArgb()
    private val muted = palette.onSurfaceSecondary.toArgb()
    val foreground get() = ink
    val secondaryForeground get() = muted
    val accent = accentColor.toArgb()
    val divider = lerp(surface, Color(ink), .17f).toArgb()
    val track = lerp(surface, palette.onSurface, if (dark) .22f else .14f).toArgb()
    val error = palette.error.toArgb()
    private val tint = palette.primaryContainer.toArgb()
    private val onAccent = palette.onPrimary.toArgb()
    val accentForeground get() = onAccent
    private val neutral = palette.secondaryContainer.toArgb()
    private val controlRadius = ShapeTokens.controlRadius.value.toInt()
    val touchSize get() = maxOf(dp(48), deviceDp(48))

    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density * scale).roundToInt()

    fun sp(value: Float) = value * scale

    fun deviceDp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    // An opaque panel keeps text contrast independent of the game beneath the window.
    fun panelBackground(capsule: Boolean = false): GradientDrawable {
        val radius = if (capsule) 100 else 16
        return rounded(surface.toArgb(), radius).apply {
            val rim = if (effects.glass) lerp(surface, accentColor, .36f).toArgb() else divider
            setStroke(dp(1).coerceAtLeast(1), rim)
        }
    }

    fun gamePanelRadius(capsule: Boolean = false) = dp(if (capsule) 100 else controlRadius)

    fun gamePanelBackground(capsule: Boolean = false): GradientDrawable = GradientDrawable().apply {
        cornerRadius = gamePanelRadius(capsule).toFloat()
        setColor(surface.toArgb())
        setStroke(1, divider)
    }

    fun gameIcon(icon: GameOverlayIcon, size: Int = 20, tint: Int = ink): Drawable =
        GameOverlayGlyph(icon, dp(size), tint).apply { setBounds(0, 0, intrinsicWidth, intrinsicHeight) }

    fun gameIconButton(
        icon: GameOverlayIcon,
        description: String,
        primary: Boolean = false,
        stop: Boolean = false,
        quiet: Boolean = false,
        action: () -> Unit,
    ): ImageButton = object : ImageButton(context) {
        override fun setEnabled(enabled: Boolean) {
            super.setEnabled(enabled)
            if (!enabled) resetHyperPressScale()
        }
    }.apply {
        contentDescription = description
        minimumWidth = touchSize
        minimumHeight = touchSize
        scaleType = android.widget.ImageView.ScaleType.CENTER
        stateListAnimator = null
        backgroundTintList = null
        setPadding(0, 0, 0, 0)
        val fill = when {
            stop -> neutral
            primary -> accent
            quiet -> Color.Transparent.toArgb()
            else -> neutral
        }
        val disabled = intArrayOf(-android.R.attr.state_enabled)
        background = StateListDrawable().apply {
            addState(disabled, rounded(Color.Transparent.toArgb(), controlRadius))
            addState(intArrayOf(), InsetDrawable(RippleDrawable(
                ColorStateList.valueOf((ink and 0x00ffffff) or 0x26000000),
                rounded(fill, controlRadius), rounded(Color.White.toArgb(), controlRadius),
            ), dp(3)))
        }
        imageTintList = ColorStateList(
            arrayOf(disabled, intArrayOf()),
            intArrayOf(muted, if (primary && !stop) onAccent else ink),
        )
        setImageDrawable(gameIcon(icon))
        applyHyperPressFeedback(0.93f)
        setOnClickListener { action() }
    }

    fun text(value: String, size: Float = 13f, strong: Boolean = false) = TextView(context).apply {
        text = value
        textSize = sp(size)
        setTextColor(if (strong) ink else muted)
        if (strong) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun button(
        label: String,
        selected: Boolean = false,
        primary: Boolean = false,
        stop: Boolean = false,
        capsule: Boolean = false,
        size: Float = 13f,
        quiet: Boolean = capsule,
        icon: GameOverlayIcon? = null,
        action: () -> Unit,
    ): Button = object : Button(context) {
        override fun setEnabled(enabled: Boolean) {
            super.setEnabled(enabled)
            if (!enabled) resetHyperPressScale()
        }
    }.apply {
        text = label
        textSize = sp(size)
        isAllCaps = false
        isSelected = selected
        gravity = Gravity.CENTER
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        stateListAnimator = null
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minHeight = 0
        minWidth = 0
        minimumHeight = touchSize
        minimumWidth = 0

        val fill = when {
            stop -> neutral
            primary -> accent
            selected -> tint
            quiet -> Color.Transparent.toArgb()
            else -> neutral
        }
        val radius = if (capsule) 100 else controlRadius
        val drawSelection = quiet && selected && !primary
        val selectedBackground = if (drawSelection) {
            LayerDrawable(arrayOf(rounded(fill, radius), rounded(accent, 2))).apply {
                setLayerGravity(1, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                setLayerSize(1, dp(14), deviceDp(2))
                setLayerInsetBottom(1, dp(3))
            }
        } else rounded(fill, radius)
        val disabled = intArrayOf(-android.R.attr.state_enabled)
        setTextColor(ColorStateList(arrayOf(disabled, intArrayOf()), intArrayOf(muted, if (primary && !stop) onAccent else ink)))
        if (icon != null) {
            setCompoundDrawablesRelative(gameIcon(icon, 17), null, null, null)
            compoundDrawableTintList = textColors
            compoundDrawablePadding = dp(5)
        }
        backgroundTintList = null
        background = StateListDrawable().apply {
            addState(disabled, rounded(if (selected) tint else Color.Transparent.toArgb(), radius))
            addState(intArrayOf(), RippleDrawable(
                ColorStateList.valueOf((accent and 0x00ffffff) or 0x33000000),
                selectedBackground, rounded(Color.White.toArgb(), radius),
            ))
        }
        setPadding(dp(5), dp(2), dp(5), dp(if (drawSelection) 6 else 2))
        applyHyperPressFeedback(0.96f)
        setOnClickListener { action() }
    }

    private fun View.resetHyperPressScale() {
        animate().cancel()
        if (scaleX != 1f) scaleX = 1f
        if (scaleY != 1f) scaleY = 1f
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun View.applyHyperPressFeedback(pressedScale: Float) {
        if (reducedMotion || !ValueAnimator.areAnimatorsEnabled()) return
        val pressInterpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                view.resetHyperPressScale()
            }
        })
        setOnTouchListener { target, event ->
            if (!target.isEnabled || reducedMotion || !ValueAnimator.areAnimatorsEnabled()) {
                target.resetHyperPressScale()
                return@setOnTouchListener false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target.animate().cancel()
                    target.animate().scaleX(pressedScale).scaleY(pressedScale)
                        .setDuration(105L).setInterpolator(pressInterpolator).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    target.animate().cancel()
                    target.animate().scaleX(1f).scaleY(1f)
                        .setDuration(190L).setInterpolator(pressInterpolator).start()
                }
            }
            false
        }
    }
}

internal enum class GameOverlayIcon { PLAY, PAUSE, STOP, VOL_DOWN, VOL_UP, CHEVRON_DOWN, CHEVRON_UP, BACK, NEXT, CLOSE, MUSIC, DRAG }

private class GameOverlayGlyph(private val icon: GameOverlayIcon, private val size: Int, color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private var tint: ColorStateList? = null

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        paint.style = Paint.Style.STROKE
        when (icon) {
            GameOverlayIcon.PLAY -> {
                paint.style = Paint.Style.FILL
                line(canvas, 8f, 5f, 19f, 12f, 8f, 19f, 8f, 5f)
            }
            GameOverlayIcon.PAUSE -> {
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(7f, 5f, 10f, 19f, 1f, 1f, paint)
                canvas.drawRoundRect(14f, 5f, 17f, 19f, 1f, 1f, paint)
            }
            GameOverlayIcon.STOP -> {
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(6f, 6f, 18f, 18f, 2f, 2f, paint)
            }
            GameOverlayIcon.VOL_DOWN, GameOverlayIcon.VOL_UP -> {
                line(canvas, 3f, 9f, 7f, 9f, 12f, 5f, 12f, 19f, 7f, 15f, 3f, 15f, 3f, 9f)
                canvas.drawLine(16f, 12f, 22f, 12f, paint)
                if (icon == GameOverlayIcon.VOL_UP) canvas.drawLine(19f, 9f, 19f, 15f, paint)
            }
            GameOverlayIcon.CHEVRON_DOWN -> line(canvas, 6f, 9f, 12f, 15f, 18f, 9f)
            GameOverlayIcon.CHEVRON_UP -> line(canvas, 6f, 15f, 12f, 9f, 18f, 15f)
            GameOverlayIcon.BACK -> line(canvas, 15f, 6f, 9f, 12f, 15f, 18f)
            GameOverlayIcon.NEXT -> line(canvas, 9f, 6f, 15f, 12f, 9f, 18f)
            GameOverlayIcon.CLOSE -> {
                canvas.drawLine(6f, 6f, 18f, 18f, paint)
                canvas.drawLine(18f, 6f, 6f, 18f, paint)
            }
            GameOverlayIcon.MUSIC -> {
                line(canvas, 10f, 17f, 10f, 6f, 19f, 4f, 19f, 15f)
                canvas.drawOval(5f, 15f, 10f, 19f, paint)
                canvas.drawOval(14f, 13f, 19f, 17f, paint)
            }
            GameOverlayIcon.DRAG -> {
                paint.style = Paint.Style.FILL
                for (y in 7..17 step 5) {
                    canvas.drawCircle(10f, y.toFloat(), 1.1f, paint)
                    canvas.drawCircle(14f, y.toFloat(), 1.1f, paint)
                }
            }
        }
        canvas.restoreToCount(save)
    }

    private fun line(canvas: Canvas, vararg points: Float) {
        path.rewind()
        path.moveTo(points[0], points[1])
        for (index in 2 until points.size step 2) path.lineTo(points[index], points[index + 1])
        canvas.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    override fun setTintList(tint: ColorStateList?) {
        this.tint = tint
        onStateChange(state)
    }

    override fun isStateful() = tint?.isStateful == true

    override fun onStateChange(state: IntArray): Boolean {
        setColorFilter(tint?.let { PorterDuffColorFilter(it.getColorForState(state, it.defaultColor), PorterDuff.Mode.SRC_IN) })
        return tint != null
    }

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
