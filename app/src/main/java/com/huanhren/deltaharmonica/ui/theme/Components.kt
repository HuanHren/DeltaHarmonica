package com.huanhren.deltaharmonica.ui.theme

import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.ui.ProductGlyph
import com.huanhren.deltaharmonica.ui.ProductIcon
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalStudioGutters = androidx.compose.runtime.staticCompositionLocalOf { PaddingValues() }

@Composable
internal fun rememberViewportHeightDp(): Dp =
    with(LocalDeviceDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

@Composable
internal fun rememberViewportWidthDp(): Dp =
    with(LocalDeviceDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }

@Composable
fun Page(
    title: String,
    modifier: Modifier = Modifier,
    maxContentWidth: Dp = Spacing.contentWidth,
    onBack: (() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val gutters = LocalStudioGutters.current
    val canvas = MiuixTheme.colorScheme.background
    val windowHeight = rememberViewportHeightDp()
    val expandable = !LocalAppearance.current.reducedEffects &&
        ValueAnimator.areAnimatorsEnabled() && windowHeight >= 480.dp
    val scrollBehavior = if (expandable) MiuixScrollBehavior() else null
    val barDensity = minimumToolbarDensity(TopAppBarDefaults.CollapsedHeight)
    Box(
        Modifier.fillMaxSize().background(canvas).padding(gutters),
        contentAlignment = Alignment.TopCenter,
    ) {
        Scaffold(
            modifier = Modifier.widthIn(max = maxContentWidth).fillMaxSize(),
            containerColor = canvas,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                CompositionLocalProvider(LocalDensity provides barDensity) {
                    TopAppBar(
                        title = title,
                        modifier = Modifier.testTag("page/top-app-bar"),
                        color = canvas,
                        expandable = expandable,
                        scrollBehavior = scrollBehavior,
                        defaultWindowInsetsPadding = false,
                        navigationIcon = {
                            if (onBack != null) {
                                val label = stringResource(R.string.action_back)
                                IconButton(
                                    onClick = onBack,
                                    modifier = Modifier.semantics { contentDescription = label },
                                    minWidth = Spacing.touchTarget,
                                    minHeight = Spacing.touchTarget,
                                ) {
                                    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                                    ProductGlyph(
                                        ProductIcon.Back,
                                        MiuixTheme.colorScheme.onSurface,
                                        Modifier.size(21.dp).graphicsLayer { scaleX = if (rtl) -1f else 1f },
                                    )
                                }
                            }
                        },
                        actions = { actions?.invoke(this) },
                    )
                }
            },
        ) { padding ->
            val headerScroll = if (scrollBehavior == null) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
            Column(
                modifier.fillMaxSize()
                    .padding(padding)
                    .then(headerScroll)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.page, vertical = if (windowHeight < 440.dp) Spacing.small else Spacing.item),
                verticalArrangement = Arrangement.spacedBy(if (windowHeight < 440.dp) Spacing.small else Spacing.item),
                content = content,
            )
        }
    }
}

@Composable
fun PageTitle(title: String) {
    Text(title, style = StudioTheme.typography.headlineLarge)
}

@Composable
fun SectionTitle(title: String) {
    SmallTitle(
        text = title,
        modifier = Modifier.semantics { heading() },
        textColor = MiuixTheme.colorScheme.onSurface,
        insideMargin = PaddingValues(0.dp),
    )
}

@Composable
fun ProductCard(
    modifier: Modifier = Modifier,
    color: Color = StudioTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    MiuixCard(modifier.fillMaxWidth(), ShapeTokens.cardRadius, PaddingValues(Spacing.card), CardDefaults.defaultColors(color = color)) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.small), content = content)
    }
}

@Composable
fun PrimaryButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    MiuixButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        minWidth = Spacing.touchTarget,
        minHeight = Spacing.touchTarget,
        colors = ButtonDefaults.buttonColorsPrimary(),
    ) {
        Text(label, style = MiuixTheme.textStyles.button)
    }
}

@Composable
fun SupportingText(text: String, modifier: Modifier = Modifier, error: Boolean = false, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text,
        modifier,
        style = StudioTheme.typography.bodyMedium,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        color = if (error) StudioTheme.colorScheme.error else StudioTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun StatusCard(
    title: String,
    detail: String,
    loading: Boolean = false,
    error: Boolean = false,
    action: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = StudioTheme.colorScheme
    val fill = if (error) lerp(colors.surface, colors.error, 0.08f) else colors.surface
    ProductCard(color = fill) {
        SectionTitle(title)
        SupportingText(detail, error = error)
        if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        action()
    }
}

@Composable
internal fun StudioBadge(
    text: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    error: Boolean = false,
) {
    val colors = StudioTheme.colorScheme
    val background = when {
        error -> lerp(colors.surface, colors.error, 0.16f)
        accent -> colors.primaryContainer
        else -> colors.surfaceVariant
    }
    val contentColor = when {
        error -> colors.error
        accent -> colors.primary
        else -> colors.onSurfaceSecondary
    }
    Box(
        modifier.clip(ShapeTokens.pill)
            .background(background)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = contentColor,
            style = StudioTypography.bodySmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun StudioFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = StudioTheme.colorScheme
    val shape = ShapeTokens.pill
    val fill = if (selected) colors.primaryContainer else colors.surface
    val border = if (selected) colors.primary.copy(alpha = 0.45f) else colors.outline.copy(alpha = 0.28f)
    val ink = when {
        !enabled -> colors.disabledOnSurface
        selected -> colors.primary
        else -> colors.onSurfaceSecondary
    }
    Box(
        modifier.heightIn(min = maxOf(38.dp, Spacing.touchTarget * 0.85f))
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, border, shape)
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = ink,
            style = StudioTypography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun StudioActionTile(
    icon: ProductIcon,
    title: String,
    subtitle: String? = null,
    badge: String? = null,
    badgeError: Boolean = false,
    accent: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = StudioTheme.colorScheme
    val shape = ShapeTokens.card
    val fill = if (accent) lerp(colors.surface, colors.primaryContainer, 0.42f) else colors.surface
    val border = if (accent) colors.primary.copy(alpha = 0.28f) else colors.outline.copy(alpha = 0.20f)
    Row(
        modifier.fillMaxWidth()
            .heightIn(min = maxOf(56.dp, Spacing.touchTarget))
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, border, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.card, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.item),
    ) {
        Box(
            Modifier.size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (accent) colors.primary.copy(alpha = 0.15f) else colors.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            ProductGlyph(icon, if (accent) colors.primary else colors.onSurface, Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Text(
                    title,
                    Modifier.weight(1f, fill = false),
                    style = StudioTypography.titleMedium,
                    color = if (enabled) colors.onSurface else colors.disabledOnSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badge != null) {
                    StudioBadge(badge, accent = !badgeError, error = badgeError)
                }
            }
            if (!subtitle.isNullOrBlank()) {
                SupportingText(subtitle, maxLines = 2)
            }
        }
        ProductGlyph(ProductIcon.Chevron, colors.onSurfaceSecondary, Modifier.size(18.dp))
    }
}

@Composable
fun <T> Choices(
    values: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        values.forEach { value ->
            val active = selected == value
            val colors = StudioTheme.colorScheme
            val border = if (active) colors.primary.copy(alpha = 0.45f) else colors.outline.copy(alpha = 0.25f)
            Box(
                Modifier.clip(ShapeTokens.pill)
                    .background(if (active) colors.primaryContainer else colors.surface)
                    .border(1.dp, border, ShapeTokens.pill)
                    .selectable(active, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(value) })
                    .heightIn(min = Spacing.touchTarget)
                    .padding(horizontal = Spacing.item, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(value),
                    color = when {
                        !enabled -> colors.onSurfaceVariant.copy(alpha = .65f)
                        active -> colors.primary
                        else -> colors.onSurfaceVariant
                    },
                    style = StudioTheme.typography.labelLarge.copy(
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                )
            }
        }
    }
}

@Composable
fun ProductDialog(
    title: String,
    onClose: () -> Unit,
    confirm: String,
    onConfirm: () -> Unit,
    enabled: Boolean = true,
    text: @Composable () -> Unit,
) {
    val windowHeight = rememberViewportHeightDp()
    val maxBodyHeight = (windowHeight * 0.56f).coerceAtLeast(136.dp)
    OverlayDialog(show = true, title = title, onDismissRequest = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.item)) {
            Box(Modifier.fillMaxWidth().heightIn(max = maxBodyHeight).verticalScroll(rememberScrollState())) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    text()
                }
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.small, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                TextAction(onClick = onClose) { Text(stringResource(android.R.string.cancel)) }
                PrimaryButton(confirm, onConfirm, enabled = enabled)
            }
        }
    }
}

@Composable
fun ProductSheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    OverlayBottomSheet(show = true, title = title, onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = Spacing.page)
                .padding(bottom = Spacing.section),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
            content = content,
        )
    }
}
