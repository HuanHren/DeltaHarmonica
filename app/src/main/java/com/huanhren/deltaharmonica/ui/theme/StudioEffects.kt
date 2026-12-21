package com.huanhren.deltaharmonica.ui.theme

import android.animation.ValueAnimator
import android.app.ActivityManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.ui.SurfaceEffects
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbarDefaults
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.material.GlassColorBlendMode
import top.yukonga.miuix.kmp.material.GlassColorLayer
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassMaterial
import top.yukonga.miuix.kmp.material.GlassShape

internal val LocalStudioBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
internal fun studioMotionEnabled(): Boolean =
    !LocalAppearance.current.reducedEffects && ValueAnimator.areAnimatorsEnabled()

@Composable
internal fun effectiveSurfaceEffects(): SurfaceEffects {
    val context = LocalContext.current
    val lowRam = remember(context) { context.getSystemService(ActivityManager::class.java).isLowRamDevice }
    return LocalAppearance.current.effects(Build.VERSION.SDK_INT, lowRam, ValueAnimator.areAnimatorsEnabled())
}

@Composable
internal fun Modifier.studioSurface(
    shape: RoundedCornerShape,
    backdrop: Backdrop? = LocalStudioBackdrop.current,
    fill: Color = StudioTheme.colorScheme.surface,
): Modifier {
    val effects = effectiveSurfaceEffects()
    val palette = StudioTheme.colorScheme
    val dark = palette.background.luminance() < .2f
    val solid = Modifier.background(fill, shape)
        .border(1.dp, palette.onSurface.copy(alpha = .12f), shape)
    if (backdrop == null || (!effects.blur && !effects.glass)) return then(solid)

    if (effects.glass) {
        val glassShape = remember(shape) {
            GlassShape(shape.topStart, shape.topEnd, shape.bottomEnd, shape.bottomStart)
        }
        val tint = fill.copy(alpha = if (dark) .86f else .82f)
        val blurRadius = if (effects.blur) 14.dp else 0.dp
        val material = remember(blurRadius, tint) {
            GlassMaterial(blurRadius, GlassColorLayer(tint, GlassColorBlendMode.SrcOver))
        }
        return glassPanel(
            backdrop = backdrop,
            shape = glassShape,
            style = GlassDefaults.style(dark),
            material = material,
            stroke = GlassFloatingToolbarDefaults.stroke(),
            shadow = null,
            shading = true,
            fallback = solid,
        )
    }
    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = { blur(14.dp.toPx()) },
        onDrawSurface = { drawRect(fill.copy(alpha = .90f)) },
    ).border(1.dp, palette.onSurface.copy(alpha = .12f), shape)
}

@Composable
internal fun StudioDetailScaffold(
    title: String,
    scrolled: Boolean,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    val effects = effectiveSurfaceEffects()
    val canvas = StudioTheme.colorScheme.background
    // Keep the toolbar outside the one captured scrolling layer.
    val backdrop = if (effects.glass && effects.blur && scrolled) {
        rememberLayerBackdrop(backgroundColor = canvas)
    } else null
    Scaffold(
        modifier = modifier,
        containerColor = canvas,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            if (effects.glass) {
                GlassTopAppBar(
                    title = title,
                    isContentScrolled = scrolled,
                    expandable = false,
                    progressiveBlur = backdrop != null,
                    backdrop = backdrop,
                    bandBrush = GlassTopAppBarDefaults.bandBrush(canvas),
                    defaultWindowInsetsPadding = false,
                    navigationIcon = navigationIcon,
                )
            } else {
                SmallTopAppBar(title, color = canvas, defaultWindowInsetsPadding = false, navigationIcon = navigationIcon)
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize()
            .then(if (backdrop == null) Modifier else Modifier.layerBackdrop(backdrop))
            .background(canvas)) {
            content(padding)
        }
    }
}
