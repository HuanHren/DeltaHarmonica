package com.huanhren.deltaharmonica.ui.theme

import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.ui.LocalNavigationBarSpace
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
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.layout.BottomSheetDefaults
import top.yukonga.miuix.kmp.layout.DialogDefaults
import top.yukonga.miuix.kmp.layout.DialogMotion
import top.yukonga.miuix.kmp.layout.SheetMotion
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils

internal val LocalStudioGutters = staticCompositionLocalOf { PaddingValues() }

internal class ModalPresenceRegistry {
    private val activeTokens = mutableStateListOf<Any>()
    val hasActiveModal: Boolean get() = activeTokens.isNotEmpty()

    fun setPresent(token: Any, present: Boolean) {
        if (present) {
            if (token !in activeTokens) activeTokens.add(token)
        } else {
            activeTokens.remove(token)
        }
    }
}

internal val LocalModalPresence = staticCompositionLocalOf<ModalPresenceRegistry?> { null }
internal val LocalModalViewportIsolated = staticCompositionLocalOf { false }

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
    val expandable = studioMotionEnabled() && windowHeight >= 480.dp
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
            val navigation = LocalNavigationBarSpace.current
            val headerScroll = if (scrollBehavior == null) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
            Column(
                modifier.fillMaxSize()
                    .padding(padding)
                    .padding(navigation.viewport)
                    .then(headerScroll)
                    .verticalScroll(rememberScrollState())
                    .padding(navigation.hidden)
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
        onClick = withTapFeedback(onClick),
        modifier = modifier,
        enabled = enabled,
        minWidth = Spacing.touchTarget,
        minHeight = Spacing.touchTarget,
        colors = ButtonDefaults.buttonColorsPrimary(),
        indication = studioPressIndication(StudioTheme.colorScheme.onPrimary),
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
    val interaction = remember { MutableInteractionSource() }
    val animate = studioMotionEnabled()
    val fill = if (selected) colors.primaryContainer else colors.surface
    val border = if (selected) colors.primary.copy(alpha = 0.45f) else colors.outline.copy(alpha = 0.26f)
    val ink = when {
        !enabled -> colors.disabledOnSurface
        selected -> colors.primary
        else -> colors.onSurfaceSecondary
    }
    Box(
        modifier.sizeIn(minWidth = Spacing.touchTarget, minHeight = Spacing.touchTarget)
            .hyperPress(interaction, enabled = enabled, pressedScale = 0.95f)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = if (animate) null else LocalIndication.current,
                enabled = enabled,
                role = Role.Tab,
                onClick = onClick,
            )
            .semantics { this.selected = selected }
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 36.dp)
                .clip(shape)
                .background(fill, shape)
                .border(1.dp, border, shape)
                .padding(horizontal = 14.dp, vertical = 6.dp),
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
}

@Composable
internal fun StudioActionTile(
    icon: ProductIcon,
    title: String,
    subtitle: String? = null,
    badge: String? = null,
    badgeError: Boolean = false,
    accent: Boolean = false,
    compact: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = StudioTheme.colorScheme
    val shape = ShapeTokens.card
    val interaction = remember { MutableInteractionSource() }
    val fill = if (accent) lerp(colors.surface, colors.primaryContainer, 0.40f) else colors.surface
    val border = if (accent) colors.primary.copy(alpha = 0.28f) else colors.outline.copy(alpha = 0.20f)
    val iconBox: @Composable () -> Unit = {
        Box(
            Modifier.size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (accent) colors.primary.copy(alpha = 0.15f) else colors.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            ProductGlyph(icon, if (accent) colors.primary else colors.onSurface, Modifier.size(20.dp))
        }
    }
    BoxWithConstraints(
        modifier.fillMaxWidth()
            .heightIn(min = maxOf(56.dp, Spacing.touchTarget))
            .hyperPress(interaction, enabled = enabled, pressedScale = 0.975f)
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, border, shape)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = Spacing.card, vertical = 11.dp),
    ) {
        val stacked = compact || maxWidth < 216.dp
        if (stacked) {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    iconBox()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.fine),
                    ) {
                        if (badge != null) {
                            StudioBadge(badge, accent = !badgeError, error = badgeError)
                        }
                        ProductGlyph(ProductIcon.Chevron, colors.onSurfaceSecondary, Modifier.size(16.dp))
                    }
                }
                Text(
                    title,
                    style = StudioTypography.titleMedium,
                    color = if (enabled) colors.onSurface else colors.disabledOnSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    SupportingText(subtitle, maxLines = 2)
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.item),
            ) {
                iconBox()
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
            val interaction = remember { MutableInteractionSource() }
            val border = if (active) colors.primary.copy(alpha = 0.45f) else colors.outline.copy(alpha = 0.25f)
            Box(
                Modifier.hyperPress(interaction, enabled = enabled, pressedScale = 0.95f)
                    .clip(ShapeTokens.pill)
                    .background(if (active) colors.primaryContainer else colors.surface)
                    .border(1.dp, border, ShapeTokens.pill)
                    .selectable(
                        active,
                        interactionSource = interaction,
                        indication = LocalIndication.current,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(value) },
                    )
                    .sizeIn(minWidth = Spacing.touchTarget, minHeight = Spacing.touchTarget)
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

internal fun Modifier.modalExitGuard(active: Boolean): Modifier =
    if (active) {
        this
    } else {
        clearAndSetSemantics {}
            .focusProperties { canFocus = false }
            .onPreviewKeyEvent { true }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
    }

@Composable
private fun rememberModalMounted(
    show: Boolean,
    animate: Boolean,
    onDismissFinished: () -> Unit,
): Pair<Boolean, () -> Unit> {
    val latestDismissFinished by rememberUpdatedState(onDismissFinished)
    var mounted by remember { mutableStateOf(show) }
    var wasOpen by remember { mutableStateOf(show) }
    if (show) {
        wasOpen = true
        mounted = true
    } else if (!animate && mounted) {
        mounted = false
    }
    LaunchedEffect(animate, show, mounted, wasOpen) {
        if (!animate && !show && !mounted && wasOpen) {
            wasOpen = false
            latestDismissFinished()
        }
    }
    val registry = LocalModalPresence.current
    val token = remember { Any() }
    if (registry != null) {
        DisposableEffect(registry, token, mounted) {
            registry.setPresent(token, mounted)
            onDispose { registry.setPresent(token, false) }
        }
    }
    val finishDismiss = {
        if (!show) {
            wasOpen = false
            mounted = false
            registry?.setPresent(token, false)
            latestDismissFinished()
        }
    }
    return mounted to finishDismiss
}

@Composable
private fun StaticModalOverlay(
    title: String,
    bottomSheet: Boolean,
    onClose: () -> Unit,
    onDismissFinished: () -> Unit,
    body: @Composable ColumnScope.() -> Unit,
) {
    val visibleState = remember { mutableStateOf(true) }
    visibleState.value = true
    val maxModalHeight = (rememberViewportHeightDp() * 0.90f).coerceAtLeast(180.dp)
    MiuixPopupUtils.DialogLayout(
        visible = visibleState,
        enterTransition = EnterTransition.None,
        exitTransition = ExitTransition.None,
        enableWindowDim = true,
        enableAutoLargeScreen = false,
        dimEnterTransition = EnterTransition.None,
        dimExitTransition = ExitTransition.None,
        dimAlpha = null,
        onDismissFinished = onDismissFinished,
        renderInRootScaffold = true,
    ) {
        BackHandler { onClose() }
        val maxWidth = if (bottomSheet) BottomSheetDefaults.maxWidth else DialogDefaults.MaxWidth
        val cornerRadius = if (bottomSheet) BottomSheetDefaults.cornerRadius else DialogDefaults.CornerRadius
        val containerColor = if (bottomSheet) BottomSheetDefaults.backgroundColor() else DialogDefaults.backgroundColor()
        val shape = if (bottomSheet) {
            RoundedCornerShape(topStart = cornerRadius, topEnd = cornerRadius)
        } else {
            RoundedCornerShape(cornerRadius)
        }
        Box(
            Modifier.fillMaxSize().safeDrawingPadding(),
            contentAlignment = if (bottomSheet) Alignment.BottomCenter else Alignment.Center,
        ) {
            Box(
                Modifier.matchParentSize()
                    .pointerInput(onClose) {
                        detectTapGestures { onClose() }
                    },
            )
            Surface(
                modifier = Modifier
                    .then(
                        if (bottomSheet) Modifier
                        else Modifier.padding(horizontal = Spacing.page, vertical = Spacing.item),
                    )
                    .widthIn(max = maxWidth)
                    .heightIn(max = maxModalHeight)
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTapGestures { }
                    },
                shape = shape,
                color = containerColor,
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .padding(
                            top = Spacing.section,
                            start = if (bottomSheet) 0.dp else Spacing.page,
                            end = if (bottomSheet) 0.dp else Spacing.page,
                            bottom = if (bottomSheet) 0.dp else Spacing.section,
                        ),
                    verticalArrangement = Arrangement.spacedBy(Spacing.item),
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.fillMaxWidth()
                            .then(if (bottomSheet) Modifier.padding(horizontal = Spacing.page) else Modifier),
                        color = StudioTheme.colorScheme.onSurface,
                        style = StudioTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                    )
                    body()
                }
            }
        }
    }
}

@Composable
internal fun <T : Any> ModalSlot(
    value: T?,
    content: @Composable (item: T, show: Boolean, onDismissFinished: () -> Unit) -> Unit,
) {
    var retained by remember { mutableStateOf(value) }
    if (value != null) {
        retained = value
    }
    val active = value ?: retained ?: return
    content(active, value != null) {
        if (value == null) retained = null
    }
}

@Composable
internal fun ProductCustomDialog(
    title: String,
    onClose: () -> Unit,
    show: Boolean = true,
    onDismissFinished: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val animate = studioMotionEnabled()
    val focusManager = LocalFocusManager.current
    var previousShow by remember { mutableStateOf(show) }
    LaunchedEffect(show) {
        if (previousShow && !show) focusManager.clearFocus()
        previousShow = show
    }
    val (mounted, finishDismiss) = rememberModalMounted(show, animate, onDismissFinished)
    if (!mounted) return
    val body: @Composable ColumnScope.() -> Unit = {
        Column(
            Modifier.weight(1f, fill = false).modalExitGuard(show),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
            content = content,
        )
    }
    if (!animate) {
        StaticModalOverlay(
            title = title,
            bottomSheet = false,
            onClose = { if (show) onClose() },
            onDismissFinished = finishDismiss,
            body = body,
        )
        return
    }
    val effects = effectiveSurfaceEffects()
    OverlayDialog(
        show = show,
        title = title,
        onDismissRequest = { if (show) onClose() },
        onDismissFinished = finishDismiss,
        motion = if (effects.glass) DialogMotion.Glass else DialogMotion.Default,
    ) {
        Column(
            Modifier.modalExitGuard(show),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
            content = content,
        )
    }
}

@Composable
fun ProductDialog(
    title: String,
    onClose: () -> Unit,
    confirm: String,
    onConfirm: () -> Unit,
    enabled: Boolean = true,
    show: Boolean = true,
    onDismissFinished: () -> Unit = {},
    text: @Composable () -> Unit,
) {
    val windowHeight = rememberViewportHeightDp()
    val maxBodyHeight = (windowHeight * 0.56f).coerceAtLeast(108.dp)
    ProductCustomDialog(
        title = title,
        onClose = onClose,
        show = show,
        onDismissFinished = onDismissFinished,
    ) {
        Box(
            Modifier.fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = maxBodyHeight)
                .verticalScroll(rememberScrollState()),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                text()
            }
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            SecondaryAction(
                onClick = { if (show) onClose() },
                enabled = show,
            ) { Text(stringResource(android.R.string.cancel)) }
            PrimaryButton(
                confirm,
                { if (show && enabled) onConfirm() },
                enabled = show && enabled,
            )
        }
    }
}

@Composable
fun ProductSheet(
    title: String,
    onClose: () -> Unit,
    show: Boolean = true,
    onDismissFinished: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val animate = studioMotionEnabled()
    val focusManager = LocalFocusManager.current
    var previousShow by remember { mutableStateOf(show) }
    LaunchedEffect(show) {
        if (previousShow && !show) focusManager.clearFocus()
        previousShow = show
    }
    val (mounted, finishDismiss) = rememberModalMounted(show, animate, onDismissFinished)
    if (!mounted) return
    val body: @Composable ColumnScope.() -> Unit = {
        Column(
            Modifier.fillMaxWidth()
                .weight(1f, fill = false)
                .modalExitGuard(show)
                .padding(horizontal = Spacing.page)
                .padding(bottom = Spacing.section),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
            content = content,
        )
    }
    if (!animate) {
        StaticModalOverlay(
            title = title,
            bottomSheet = true,
            onClose = { if (show) onClose() },
            onDismissFinished = finishDismiss,
            body = body,
        )
        return
    }
    val effects = effectiveSurfaceEffects()
    OverlayBottomSheet(
        show = show,
        title = title,
        onDismissRequest = { if (show) onClose() },
        onDismissFinished = finishDismiss,
        motion = if (effects.glass) SheetMotion.Glass else SheetMotion.Default,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .modalExitGuard(show)
                .padding(horizontal = Spacing.page)
                .padding(bottom = Spacing.section),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
            content = content,
        )
    }
}
