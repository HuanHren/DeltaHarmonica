package com.huanhren.deltaharmonica.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.ui.theme.StudioTheme
import top.yukonga.miuix.kmp.blur.*
import top.yukonga.miuix.kmp.material.internal.InternalGraphicsResourceApi

// The app background and the icon mask are separate inputs. Distort the mask before
// tinting so the colour boundary always coincides with the actual moving capsule.
private const val LENS = """
uniform shader source;
uniform float2 extent;
uniform float2 origin;
uniform float4 optics;
uniform float4 ink;

half4 sampleAt(float2 p) {
    half4 c = source.eval(p);
    if (ink.a > 0.0) return half4(ink.rgb * c.a, c.a);
    return c;
}

half4 main(float2 pixel) {
    float2 halfExtent = extent * 0.5;
    float2 v = pixel - origin - halfExtent;
    float2 p = pixel + v * (1.0 / optics.w - 1.0);
    float radius = min(halfExtent.x, halfExtent.y);
    float2 axis = halfExtent - radius;
    float2 n = v - clamp(v, -axis, axis);
    float inside = radius - length(n);
    if (inside >= optics.x || optics.x < 0.01) return sampleAt(p);
    float t = clamp(1.0 - inside / optics.x, 0.0, 1.0);
    float bend = (sqrt(max(0.0, 1.0 - t*t)) - 1.0) * optics.y;
    float2 normal = n / max(0.001, length(n));
    if (optics.z > 0.0) normal = normalize(normal + v / max(0.001, length(v)));
    float2 shift = normal * bend;
    p += shift;
    if (optics.z <= 0.0) return sampleAt(p);
    float2 stepVec = shift * (optics.z / 3.0) * (v.x * v.y) / (halfExtent.x * halfExtent.y);
    half4 a = sampleAt(p + 3.0 * stepVec);
    half4 b = sampleAt(p + 2.0 * stepVec);
    half4 c = sampleAt(p + stepVec);
    half4 d = sampleAt(p);
    half4 e = sampleAt(p - stepVec);
    half4 f = sampleAt(p - 2.0 * stepVec);
    half4 g = sampleAt(p - 3.0 * stepVec);
    float alpha = (a.a+b.a+c.a+d.a+e.a+f.a+g.a)/7.0;
    float3 rgb = float3((2.0*(a.r+b.r+c.r)+g.r)/7.0,
                        (b.g+2.0*(c.g+d.g+e.g))/7.0, (e.b+f.b+g.b)/3.0);
    return half4(min(rgb, float3(alpha)), alpha);
}
"""

@OptIn(InternalGraphicsResourceApi::class)
private fun BackdropEffectScope.refract(press: Float?, tint: Color = Color.Transparent) {
    val factor = downscaleFactor.coerceAtLeast(1f)
    val px = density / factor
    val rim = if (press == null) 24f else 10f * press
    val amount = if (press == null) 24f else 14f * press
    val zoom = if (press == null) 1f else 1f + 16.dp.toPx() * press / size.height.coerceAtLeast(1f)
    val dimensions = size / factor
    val offset = backdropTextureOrigin
    runtimeShaderEffect("studio-nav-optics", LENS, "source") {
        setFloatUniform("extent", dimensions.width, dimensions.height)
        setFloatUniform("origin", offset.x, offset.y)
        setFloatUniform("optics", rim * px, amount * px, if (press == null) 0f else .5f, zoom)
        setFloatUniform("ink", tint.red, tint.green, tint.blue, tint.alpha)
    }
}

@Composable
internal fun Modifier.liquidBarBackground(page: Backdrop, blurEnabled: Boolean): Modifier {
    val surface = StudioTheme.colorScheme.surface
    return shadow(5.dp, CircleShape, clip = false, ambientColor = Color.Black.copy(alpha = .18f),
        spotColor = Color.Black.copy(alpha = .14f))
        .clip(CircleShape)
        .drawBackdrop(page, { CircleShape }, effects = {
            padding = 40.dp.toPx()
            colorControls(saturation = 1.5f)
            if (blurEnabled) blur(4.dp.toPx())
            refract(null)
        }, onDrawSurface = { drawRect(surface.copy(alpha = .61f)) })
        .gravityRim(true, 32.dp)
}

// Cut only the displayed copy. The layer inside this modifier records the complete row.
internal fun Modifier.outsideLens(width: Dp, height: Dp, centerFraction: () -> Float) = drawWithContent {
    val x = size.width * centerFraction()
    val w = width.toPx() / 2
    val h = height.toPx() / 2
    val path = Path().apply {
        addRoundRect(RoundRect(x - w, center.y - h, x + w, center.y + h, CornerRadius(minOf(w, h))))
    }
    clipPath(path, ClipOp.Difference) { this@drawWithContent.drawContent() }
}

@Composable
internal fun NavigationLens(
    page: Backdrop,
    icons: Backdrop,
    width: Dp,
    height: Dp,
    press: Float,
    light: () -> Offset,
) {
    val palette = StudioTheme.colorScheme
    val dark = palette.background.luminance() < .2f
    val rest = if (dark) Color.White else Color.Black
    val strength = press.coerceIn(0f, 1f)
    val glass = if (strength <= .001f) Modifier else Modifier.drawBackdrop(
        page, { CircleShape }, effects = { refract(strength) },
        onDrawSurface = {
            // Preserve the refraction at the edge while keeping labels legible over track titles.
            drawRect(Brush.radialGradient(
                0f to palette.surface.copy(alpha = .96f),
                .60f to palette.surface.copy(alpha = .89f),
                1f to palette.surface.copy(alpha = .35f),
                radius = size.minDimension * .55f,
            ))
            drawRect(Brush.radialGradient(
                listOf(Color.White.copy(alpha = .18f * strength), Color.Transparent),
                center = highlightCenter(light(), size), radius = size.minDimension * 1.2f,
            ))
        },
    )
    Box(Modifier.requiredSize(width, height)
        .shadow(8.dp * strength, CircleShape, clip = false,
            ambientColor = Color.Black.copy(alpha = .15f), spotColor = Color.Black.copy(alpha = .15f))
        .clip(CircleShape)
        .then(glass)
        .background(rest.copy(alpha = (if (dark) .18f else .10f) * (1f - strength)))
        .gravityRim(strength > .01f, height / 2)) {
        Box(Modifier.fillMaxSize().drawBackdrop(
            icons, { CircleShape }, effects = { refract(strength, palette.primary) },
        ))
    }
}
