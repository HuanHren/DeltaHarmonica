package com.huanhren.deltaharmonica.ui.theme

import android.animation.ValueAnimator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.ui.ProductGlyph
import com.huanhren.deltaharmonica.ui.ProductIcon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalStudioGutters = androidx.compose.runtime.staticCompositionLocalOf { PaddingValues() }

@Composable
fun Page(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val gutters = LocalStudioGutters.current
    val canvas = MiuixTheme.colorScheme.background
    val expandable = !LocalAppearance.current.reducedEffects && ValueAnimator.areAnimatorsEnabled()
    val scrollBehavior = if (expandable) MiuixScrollBehavior() else null
    val barDensity = minimumToolbarDensity(TopAppBarDefaults.CollapsedHeight)
    Box(
        Modifier.fillMaxSize().background(canvas).padding(gutters),
        contentAlignment = Alignment.TopCenter,
    ) {
        Scaffold(
            modifier = Modifier.widthIn(max = Spacing.contentWidth).fillMaxSize(),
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
                    .padding(horizontal = Spacing.page, vertical = Spacing.item),
                verticalArrangement = Arrangement.spacedBy(Spacing.item),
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
fun ProductCard(modifier: Modifier = Modifier, color: Color = StudioTheme.colorScheme.surface,
                content: @Composable ColumnScope.() -> Unit) {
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
    Text(text, modifier, style = StudioTheme.typography.bodyMedium, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        color = if (error) StudioTheme.colorScheme.error else StudioTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun StatusCard(title: String, detail: String, loading: Boolean = false, error: Boolean = false,
               action: @Composable ColumnScope.() -> Unit = {}) {
    ProductCard {
        SectionTitle(title)
        SupportingText(detail, error = error)
        if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        action()
    }
}

@Composable
fun <T> Choices(values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit,
                enabled: Boolean = true, modifier: Modifier = Modifier) {
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        values.forEach { value ->
            val active = selected == value
            val colors = StudioTheme.colorScheme
            Box(Modifier.clip(ShapeTokens.pill)
                .background(if (active) colors.primaryContainer else colors.background)
                .selectable(active, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(value) })
                .heightIn(min = Spacing.touchTarget).padding(horizontal = Spacing.item),
                contentAlignment = Alignment.Center) {
                Text(label(value), color = when {
                    !enabled -> colors.onSurfaceVariant.copy(alpha = .65f)
                    active -> colors.onPrimaryContainer
                    else -> colors.onSurfaceVariant
                }, style = StudioTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
fun ProductDialog(title: String, onClose: () -> Unit, confirm: String, onConfirm: () -> Unit,
                  enabled: Boolean = true, text: @Composable () -> Unit) {
    OverlayDialog(show = true, title = title, onDismissRequest = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.item)) {
            text()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                TextAction(onClick = onClose) { Text(stringResource(android.R.string.cancel)) }
                PrimaryButton(confirm, onConfirm, enabled = enabled)
            }
        }
    }
}

@Composable
fun ProductSheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    OverlayBottomSheet(show = true, title = title, onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.page).padding(bottom = Spacing.section),
            verticalArrangement = Arrangement.spacedBy(Spacing.small), content = content)
    }
}
