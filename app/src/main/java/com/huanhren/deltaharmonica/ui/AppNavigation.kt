package com.huanhren.deltaharmonica.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.model.SyncStatus
import com.huanhren.deltaharmonica.playback.PlaybackPreparation
import com.huanhren.deltaharmonica.update.releaseUpdates
import com.huanhren.deltaharmonica.overlay.CalibrationOverlayService
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import top.yukonga.miuix.kmp.basic.Scaffold

internal fun Activity.openOverlayPermission() {
    try {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, getString(R.string.permission_overlay_hint), Toast.LENGTH_LONG).show()
    }
}

private fun Activity.openOverlay(action: String) {
    if (!Settings.canDrawOverlays(this)) openOverlayPermission()
    else startService(Intent(this, CalibrationOverlayService::class.java).setAction(action))
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AppNavigation(model: AppViewModel, activity: Activity) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: StudioTab.HOME.route
    val state by model.state.collectAsStateWithLifecycle()
    val appearance = LocalAppearance.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(activity)) }
    // Explicit play requests belong to one live navigation entry.
    var startRequestEntry by remember { mutableStateOf<String?>(null) }
    val capsuleScroll = remember(route, appearance.hideOnScroll) { Channel<Unit>(Channel.CONFLATED) }
    var capsuleVisible by remember(capsuleScroll) { mutableStateOf(true) }
    val effects = effectiveSurfaceEffects()
    var materialReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // Let the first solid frame reach the screen before starting backdrop capture.
        repeat(2) { withFrameNanos {} }
        materialReady = true
    }
    val primary = StudioTab.entries.firstOrNull { it.route == route }
    val immersive = route == "calibration" || route == "test"
    val updates = remember(activity) { activity.releaseUpdates }
    val updateOffer by updates.offer.collectAsStateWithLifecycle()
    LaunchedEffect(route, updateOffer?.tag) {
        if (route == SettingsPage.UPDATES.route) updates.dismissOffer()
    }
    val density = LocalDensity.current
    val gesture = remember(capsuleScroll, density) { NavigationScrollGesture(with(density) { 18.dp.toPx() }) }
    val scroll = remember(capsuleScroll, gesture) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // Dragging against an edge should not make the navigation bar disappear.
                if (consumed.y != 0f) {
                    if (source == NestedScrollSource.UserInput) {
                        capsuleVisible = gesture.visibleAfterScroll(capsuleVisible, consumed.y)
                    }
                    if (!capsuleVisible) capsuleScroll.trySend(Unit)
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(capsuleScroll, gesture) {
        capsuleScroll.receiveAsFlow().collectLatest {
            delay(MusicMotion.navigationReturn)
            if (!gesture.pointerDown) {
                gesture.reset()
                capsuleVisible = true
            }
        }
    }
    LaunchedEffect(lifecycle, activity, model) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // The model has loaded its initial state. Refresh external settings after drawing.
            repeat(2) { withFrameNanos {} }
            overlayGranted = Settings.canDrawOverlays(activity)
            model.refreshBackends()
            model.load()
        }
    }
    DisposableEffect(lifecycle, model) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) model.cancelTest()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); model.cancelTest() }
    }
    val sheetHandoff = remember { PlayerSheetHandoff() }
    fun applyTabMetadata(next: StudioTab) {
        when (next) {
            StudioTab.PLAYER -> nav.currentBackStackEntry?.savedStateHandle?.set("player-cover-origin", "tab")
            StudioTab.SETTINGS -> nav.currentBackStackEntry?.savedStateHandle?.set("settings-shortcut", false)
            else -> Unit
        }
    }
    fun tab(next: StudioTab) {
        if (nav.currentDestination?.route == next.route) return
        startRequestEntry = null
        sheetHandoff.clearExpand()
        sheetHandoff.clearCollapse()
        if (next == StudioTab.HOME) {
            if (!nav.popBackStack(StudioTab.HOME.route, inclusive = false, saveState = true)) {
                nav.navigate(StudioTab.HOME.route) { launchSingleTop = true }
            }
            applyTabMetadata(next)
            return
        }
        if (nav.popBackStack(next.route, inclusive = false)) {
            applyTabMetadata(next)
            return
        }
        nav.navigate(next.route) {
            popUpTo(StudioTab.HOME.route) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        if (nav.currentDestination?.route != next.route) {
            nav.popBackStack(next.route, inclusive = false)
        }
        applyTabMetadata(next)
    }
    val tabHaptics by rememberUpdatedState(LocalHapticFeedback.current)
    fun selectTab(next: StudioTab) {
        if (nav.currentDestination?.route == next.route) return
        tabHaptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
        tab(next)
    }
    fun openSettingsFromSource() {
        if (nav.currentDestination?.route == StudioTab.SETTINGS.route) return
        nav.navigate(StudioTab.SETTINGS.route) { launchSingleTop = true }
        nav.currentBackStackEntry?.savedStateHandle?.set("settings-shortcut", true)
    }
    fun openPlayer(origin: String, start: Boolean = false) {
        if (nav.currentDestination?.route == StudioTab.PLAYER.route) return
        sheetHandoff.clearCollapse()
        if (origin != "mini") sheetHandoff.clearExpand()
        nav.navigate(StudioTab.PLAYER.route) { launchSingleTop = true }
        val player = nav.currentBackStackEntry?.takeIf { it.destination.route == StudioTab.PLAYER.route }
        player?.savedStateHandle?.set("player-cover-origin", origin)
        startRequestEntry = if (start) player?.id else null
    }
    fun collapsePlayer() {
        if (nav.currentDestination?.route != StudioTab.PLAYER.route) return
        startRequestEntry = null
        sheetHandoff.clearExpand()
        if (!nav.popBackStack()) tab(StudioTab.HOME)
    }
    fun calibrate() {
        model.beginCalibration()
        nav.navigate("calibration") { launchSingleTop = true }
    }
    val landscapePlayer = route == StudioTab.PLAYER.route &&
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val showNavigation = primary != null && !landscapePlayer && WindowInsets.ime.getBottom(density) == 0
    val wide = useStudioRail(rememberViewportWidthDp(), rememberViewportHeightDp())
    val showBottomBar = showNavigation && !wide
    val animate = studioMotionEnabled()
    val settingsDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val floating = appearance.navigationStyle == NavigationStyle.FLOATING
    val labelHeight = if (floating) 16.dp else 18.dp
    val navLabelSpace = if (appearance.showLabels) labelHeight * density.fontScale.coerceAtLeast(1f) else 4.dp
    val barHeight = Spacing.touchTarget + navLabelSpace
    val canvas = StudioTheme.colorScheme.background
    val hiddenFraction = key(capsuleScroll) {
        animateFloatAsState(
            targetValue = if (capsuleVisible) 0f else 1f,
            animationSpec = if (animate) tween(MusicMotion.navigationSlide) else snap(),
            label = "bottom navigation slide",
        )
    }
    val barOnScreen by remember(hiddenFraction) { derivedStateOf { hiddenFraction.value < 1f } }
    val captureNavigation = floating && materialReady && showBottomBar && barOnScreen
    val backdrop = if (captureNavigation && (effects.blur || effects.glass)) {
        rememberLayerBackdrop(backgroundColor = canvas)
    } else null
    fun NavBackStackEntry.playerOrigin(): String? = if (destination.route == StudioTab.PLAYER.route) {
        savedStateHandle.get<String>("player-cover-origin") ?: "tab"
    } else null
    fun AnimatedContentTransitionScope<NavBackStackEntry>.closingSheet(): Boolean =
        initialState.playerOrigin() == "mini" ||
            (initialState.destination.route == StudioTab.PLAYER.route && sheetHandoff.collapseOffsetPx > 0f)

    fun NavBackStackEntry.openedFromSong(): Boolean =
        playerOrigin()?.let { it != "tab" && it != "mini" } == true

    // The old row fades away before the new title appears. Only the dock expands as a sheet.
    val songExit = fadeOut(tween(76, easing = FastOutLinearInEasing))
    fun songEnter(direction: Int) = fadeIn(tween(150, delayMillis = 76, easing = LinearOutSlowInEasing)) +
        slideInVertically(tween(210)) { direction * it / 18 }
    fun AnimatedContentTransitionScope<NavBackStackEntry>.tabDirection(): Int {
        val from = StudioTab.entries.firstOrNull { it.route == initialState.destination.route }?.ordinal ?: return 0
        val to = StudioTab.entries.firstOrNull { it.route == targetState.destination.route }?.ordinal ?: return 0
        return if (from == to) 0 else (if (to > from) 1 else -1) * settingsDirection
    }
    val enterPage: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        when {
            !animate -> EnterTransition.None
            targetState.openedFromSong() -> songEnter(1)
            targetState.playerOrigin() == "mini" -> {
                val lift = sheetHandoff.expandLiftPx.roundToInt()
                slideInVertically(MusicMotion.playerSlideSpring()) { fullHeight ->
                    (fullHeight + lift).coerceAtLeast(1)
                }
            }
            tabDirection() != 0 -> {
                val dir = tabDirection()
                slideInHorizontally(MusicMotion.tabOffsetSpring()) { dir * it }
            }
            else -> fadeIn(MusicMotion.tabFadeSpring())
        }
    }
    val exitPage: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        when {
            !animate -> ExitTransition.None
            // The opaque player surface travels over the outgoing route without mixing their text.
            targetState.playerOrigin() == "mini" -> ExitTransition.KeepUntilTransitionsFinished
            targetState.openedFromSong() -> songExit
            tabDirection() != 0 -> {
                val dir = tabDirection()
                slideOutHorizontally(MusicMotion.tabOffsetSpring()) { -dir * it }
            }
            else -> fadeOut(MusicMotion.tabFadeSpring())
        }
    }
    val popEnterPage: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        when {
            !animate || closingSheet() -> EnterTransition.None
            initialState.openedFromSong() -> songEnter(-1)
            else -> enterPage()
        }
    }
    val popExitPage: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        when {
            !animate -> ExitTransition.None
            closingSheet() -> {
                val pulled = sheetHandoff.collapseOffsetPx.roundToInt()
                slideOutVertically(MusicMotion.playerSlideSpring()) { fullHeight ->
                    (fullHeight - pulled).coerceAtLeast(1)
                }
            }
            initialState.openedFromSong() -> songExit
            initialState.destination.route == StudioTab.PLAYER.route ->
                fadeOut(MusicMotion.tabFadeSpring()) +
                    slideOutVertically(MusicMotion.tabOffsetSpring()) { it / 14 }
            else -> exitPage()
        }
    }
    val bottomBar: @Composable () -> Unit = {
        if (showBottomBar) {
            CompositionLocalProvider(LocalStudioBackdrop provides backdrop) {
                StudioBottomBar(appearance.tabs, primary, appearance.showLabels, barHeight,
                    appearance.navigationStyle, onSelect = ::selectTab)
            }
        }
    }
    val modalIsolated = LocalModalPresence.current?.hasActiveModal == true
    val feedback = remember(entry?.id) { StudioFeedback() }
    Scaffold(containerColor = StudioTheme.colorScheme.background, contentWindowInsets = WindowInsets(0, 0, 0, 0)) {
        CompositionLocalProvider(
            LocalModalViewportIsolated provides true,
            LocalPlayerSheetHandoff provides sheetHandoff,
            LocalStudioFeedback provides feedback,
        ) {
        Row(Modifier.fillMaxSize().background(canvas)
            .then(if (immersive) Modifier else Modifier.safeDrawingPadding())
            .then(if (modalIsolated) Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false } else Modifier)) {
            AnimatedVisibility(
                visible = wide && showNavigation,
                enter = if (animate) expandHorizontally(tween(300), expandFrom = Alignment.Start) +
                    fadeIn(MusicMotion.tabFadeSpring()) else EnterTransition.None,
                exit = ExitTransition.None,
            ) {
                StudioRail(primary, appearance.showLabels, ::selectTab)
            }
            NavigationViewport(bottomBar, hiddenFraction, floating && effects.glass, feedback.takeUnless { modalIsolated || immersive }) {
                Box(Modifier.fillMaxSize()
                    .then(if (backdrop == null) Modifier else Modifier.layerBackdrop(backdrop))
                    .then(if (showBottomBar && appearance.hideOnScroll) Modifier.nestedScroll(scroll)
                        .pointerInput(gesture) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                gesture.beginDrag()
                                try {
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Final)
                                    } while (event.changes.any { it.pressed })
                                } finally {
                                    gesture.endDrag()
                                    capsuleScroll.trySend(Unit)
                                }
                            }
                        } else Modifier)) {
                    SharedTransitionLayout(Modifier.fillMaxSize()) {
                        NavHost(navController = nav, startDestination = StudioTab.HOME.route, modifier = Modifier.fillMaxSize(),
                            enterTransition = enterPage, exitTransition = exitPage,
                            popEnterTransition = popEnterPage, popExitTransition = popExitPage) {
                            composable(StudioTab.HOME.route) { homeEntry ->
                                HomeScreen(
                                    state = state,
                                    model = model,
                                    onCalibrate = ::calibrate,
                                    onLibrary = { tab(StudioTab.LIBRARY) },
                                    onPlayer = {
                                        if (nav.currentBackStackEntry?.id == homeEntry.id) openPlayer("home")
                                    },
                                    onSettings = ::openSettingsFromSource,
                                    onImport = { nav.navigate("import") { launchSingleTop = true } },
                                    onOverlay = { activity.openOverlay(CalibrationOverlayService.ACTION_SHOW_PLAYER) },
                                    onOnline = { nav.navigate("online-library") { launchSingleTop = true } },
                                )
                            }
                            composable(StudioTab.LIBRARY.route) { libraryEntry ->
                                BackHandler(enabled = !appearance.predictiveBack && entry?.id == libraryEntry.id) {
                                    nav.popBackStack()
                                }
                                CompositionLocalProvider(LocalCoverTransition provides
                                    if (animate) CoverTransition(this@SharedTransitionLayout, this@composable, "none") else null) {
                                    WithPlayerDock(model, state, overlayGranted, entry?.id == libraryEntry.id, {
                                        if (nav.currentBackStackEntry?.id == libraryEntry.id) openPlayer("mini", it)
                                    }) {
                                        LibraryScreen(model, onImport = { nav.navigate("import") { launchSingleTop = true } },
                                            onPlayer = { origin -> if (nav.currentBackStackEntry?.id == libraryEntry.id) openPlayer(origin) },
                                            onOnline = { nav.navigate("online-library") { launchSingleTop = true } },
                                            isCurrentEntry = entry?.id == libraryEntry.id)
                                    }
                                }
                            }
                            composable(StudioTab.PLAYER.route) { playerEntry ->
                                BackHandler(enabled = !appearance.predictiveBack && entry?.id == playerEntry.id) {
                                    collapsePlayer()
                                }
                                val origin = playerEntry.savedStateHandle.get<String>("player-cover-origin") ?: "tab"
                                CompositionLocalProvider(LocalCoverTransition provides
                                    if (animate && origin == "mini") CoverTransition(this@SharedTransitionLayout, this@composable, origin) else null) {
                                    PlayerScreen(
                                        activity, state, model, onLibrary = { tab(StudioTab.LIBRARY) },
                                        onCalibrate = ::calibrate,
                                        onOverlay = { activity.openOverlay(CalibrationOverlayService.ACTION_SHOW_PLAYER) },
                                        onCollapse = { if (nav.currentBackStackEntry?.id == playerEntry.id) collapsePlayer() },
                                        onImport = {
                                            if (nav.currentBackStackEntry?.id == playerEntry.id) {
                                                nav.navigate("import") { launchSingleTop = true }
                                            }
                                        },
                                        onOnline = {
                                            if (nav.currentBackStackEntry?.id == playerEntry.id) {
                                                nav.navigate("online-library") { launchSingleTop = true }
                                            }
                                        },
                                        startRequested = startRequestEntry == playerEntry.id && entry?.id == playerEntry.id,
                                        consumeStartRequest = {
                                            val current = startRequestEntry == playerEntry.id &&
                                                nav.currentBackStackEntry?.id == playerEntry.id
                                            if (current) startRequestEntry = null
                                            current
                                        },
                                        overlayGranted = overlayGranted,
                                        isCurrentEntry = { nav.currentBackStackEntry?.id == playerEntry.id },
                                        onInputSettings = {
                                            if (nav.currentBackStackEntry?.id == playerEntry.id) {
                                                nav.navigate(SettingsPage.SYSTEM.route) { launchSingleTop = true }
                                            }
                                        },
                                    )
                                }
                            }
                            composable("online-library") { onlineEntry ->
                                BackHandler(enabled = !appearance.predictiveBack && entry?.id == onlineEntry.id) {
                                    if (nav.currentDestination?.route == "online-library") nav.popBackStack()
                                }
                                CompositionLocalProvider(LocalCoverTransition provides
                                    if (animate) CoverTransition(this@SharedTransitionLayout, this@composable, "none") else null) {
                                    WithPlayerDock(model, state, overlayGranted, entry?.id == onlineEntry.id, {
                                        if (nav.currentBackStackEntry?.id == onlineEntry.id) openPlayer("mini", it)
                                    }) {
                                        OnlineLibraryScreen(model, state.saved,
                                            onBack = { if (nav.currentDestination?.route == "online-library") nav.popBackStack() },
                                            onPlay = { if (nav.currentBackStackEntry?.id == onlineEntry.id) openPlayer("online", true) },
                                            isCurrentEntry = entry?.id == onlineEntry.id)
                                    }
                                }
                            }
                            composable(PRECISION_MIDI_ROUTE) { sourceEntry ->
                                PrecisionMidiScreen(
                                    onBack = {
                                        if (nav.currentBackStackEntry?.id == sourceEntry.id) nav.popBackStack()
                                    },
                                    onImport = {
                                        if (nav.currentBackStackEntry?.id == sourceEntry.id) {
                                            nav.navigate("import") { launchSingleTop = true }
                                        }
                                    },
                                )
                            }
                            composable("import") { importEntry ->
                                BackHandler(enabled = !appearance.predictiveBack && entry?.id == importEntry.id) {
                                    nav.popBackStack()
                                }
                                ImportScreen(activity, state.saved, model, onBack = { nav.popBackStack() },
                                    onPlayer = { tab(StudioTab.PLAYER) }, onLibrary = { tab(StudioTab.LIBRARY) })
                            }
                            composable("calibration") { calibrationEntry ->
                                BackHandler(
                                    enabled = entry?.id == calibrationEntry.id && (state.saving || !appearance.predictiveBack),
                                ) {
                                    if (!state.saving && nav.currentDestination?.route == "calibration") {
                                        nav.popBackStack()
                                    }
                                }
                                UnscaledCanvas {
                                    CalibrationScreen(state, activity, model::select, model::move, model::nudge,
                                        model::reset, model::save, onBack = { if (!state.saving) nav.popBackStack() })
                                }
                            }
                            composable(StudioTab.SETTINGS.route) { settingsEntry ->
                                BackHandler(
                                    enabled = !appearance.predictiveBack &&
                                        entry?.id == settingsEntry.id &&
                                        nav.previousBackStackEntry != null,
                                ) {
                                    nav.popBackStack()
                                }
                                val fromShortcut by settingsEntry.savedStateHandle.getStateFlow("settings-shortcut", false)
                                    .collectAsStateWithLifecycle()
                                SettingsScreen(
                                    state, model, overlayGranted, updatesEnabled = updates.enabled,
                                    isCurrentEntry = entry?.id == settingsEntry.id,
                                    showBack = fromShortcut, onBack = { nav.popBackStack() },
                                    onCategory = { page, target ->
                                        if (nav.currentBackStackEntry?.id == settingsEntry.id) {
                                            nav.navigate(page.route)
                                            nav.currentBackStackEntry?.savedStateHandle?.set("settings-target", target?.name)
                                        }
                                    },
                                )
                            }
                            SettingsPage.entries.forEach { page ->
                                composable(
                                    page.route,
                                    enterTransition = {
                                        if (animate) fadeIn(MusicMotion.tabFadeSpring()) +
                                            slideInHorizontally(MusicMotion.tabOffsetSpring()) { settingsDirection * it / 7 }
                                        else EnterTransition.None
                                    },
                                    exitTransition = {
                                        if (animate) fadeOut(MusicMotion.tabFadeSpring()) +
                                            slideOutHorizontally(MusicMotion.tabOffsetSpring()) { -settingsDirection * it / 14 }
                                        else ExitTransition.None
                                    },
                                    popEnterTransition = {
                                        if (animate) fadeIn(MusicMotion.tabFadeSpring()) +
                                            slideInHorizontally(MusicMotion.tabOffsetSpring()) { -settingsDirection * it / 14 }
                                        else EnterTransition.None
                                    },
                                    popExitTransition = {
                                        if (animate) fadeOut(MusicMotion.tabFadeSpring()) +
                                            slideOutHorizontally(MusicMotion.tabOffsetSpring()) { settingsDirection * it / 7 }
                                        else ExitTransition.None
                                    },
                                ) { detailEntry ->
                                    BackHandler(enabled = !appearance.predictiveBack && entry?.id == detailEntry.id) {
                                        if (nav.currentDestination?.route == page.route) nav.popBackStack()
                                    }
                                    val targetName by detailEntry.savedStateHandle.getStateFlow<String?>("settings-target", null)
                                        .collectAsStateWithLifecycle()
                                    val highlight = SettingsEntry.entries.firstOrNull { it.page == page && it.name == targetName }
                                        ?.let { target -> SettingsHighlight(target) {
                                            detailEntry.savedStateHandle["settings-target"] = null
                                        } }
                                    SettingsDetailPage(page, highlight, onBack = {
                                        if (nav.currentDestination?.route == page.route) nav.popBackStack()
                                    }) {
                                        when (page) {
                                            SettingsPage.PLAYBACK -> PlaybackPreferences(state, model)
                                            SettingsPage.ADVANCED -> AdvancedPlaybackPreferences(state, model)
                                            SettingsPage.OVERLAY -> OverlayPreferences(model.rootUiAllowed, overlayGranted,
                                                onControls = { activity.openOverlay(CalibrationOverlayService.ACTION_SHOW_PLAYER) },
                                                onPermission = activity::openOverlayPermission)
                                            SettingsPage.CALIBRATION -> CalibrationPreferences(state, model, onCalibrate = ::calibrate,
                                                onCalibrationOverlay = { activity.openOverlay(CalibrationOverlayService.ACTION_SHOW_CALIBRATION) },
                                                onTest = { nav.navigate("test") { launchSingleTop = true } })
                                            SettingsPage.LIBRARY -> LibraryPreferences(model, onLibrary = {
                                                if (nav.currentDestination?.route == page.route) {
                                                    nav.popBackStack(StudioTab.SETTINGS.route, inclusive = false)
                                                    tab(StudioTab.LIBRARY)
                                                }
                                            }, onImport = { nav.navigate("import") { launchSingleTop = true } })
                                            SettingsPage.SYSTEM -> SystemPreferences(state, model, overlayGranted,
                                                onOverlayPermission = activity::openOverlayPermission)
                                            SettingsPage.UPDATES -> UpdatePreferences(activity, updates)
                                            SettingsPage.ABOUT -> AboutPreferences(state, model)
                                            SettingsPage.APPEARANCE -> AppearancePreferences(model.preferences)
                                        }
                                    }
                                }
                            }
                            composable("test") {
                                UnscaledCanvas {
                                    TestScreen(state, activity, model::test, model::recordHit, model::cancelTest) { nav.popBackStack() }
                                }
                            }
                        }
                    }
                }
            }
            val visibleOffer = updateOffer?.takeIf {
                !immersive && route != StudioTab.PLAYER.route && route != SettingsPage.UPDATES.route
            }
            ModalSlot(visibleOffer) { release, show, onDismissFinished ->
                ProductDialog(
                    title = stringResource(R.string.update_available),
                    onClose = updates::dismissOffer,
                    confirm = stringResource(R.string.update_show),
                    onConfirm = {
                        updates.dismissOffer()
                        nav.navigate(SettingsPage.UPDATES.route) { launchSingleTop = true }
                    },
                    show = show,
                    onDismissFinished = onDismissFinished,
                ) {
                    SupportingText(stringResource(R.string.update_latest, release.tag))
                    SupportingText(versionSummary())
                }
            }
        }
        }
    }
}

@Composable
private fun NavigationViewport(
    bottomBar: @Composable () -> Unit,
    hiddenFraction: State<Float>,
    overlay: Boolean,
    feedback: StudioFeedback?,
    content: @Composable () -> Unit,
) {
    // Keep the host and the bar measured at their resting sizes throughout the slide.
    SubcomposeLayout(Modifier.fillMaxSize().clipToBounds()) { bounds ->
        val bar = subcompose("bottom-bar") { Box(Modifier.fillMaxWidth()) { bottomBar() } }
            .single().measure(bounds.copy(minHeight = 0))
        val screen = subcompose("content") {
            val density = LocalDensity.current
            val space = remember(bar.height, density, hiddenFraction, overlay) {
                NavigationBarSpace(bar.height, density, hiddenFraction, overlay)
            }
            CompositionLocalProvider(LocalNavigationBarSpace provides space) {
                Box(Modifier.fillMaxSize()) {
                    content()
                    if (feedback != null) {
                        StudioSnackbarHost(feedback, Modifier.align(Alignment.BottomCenter).padding(space.visible))
                    }
                }
            }
        }.single().measure(bounds)
        layout(screen.width, screen.height) {
            screen.placeRelative(0, 0)
            val visible = visibleNavigationPixels(bar.height, hiddenFraction.value)
            if (visible > 0) bar.placeRelativeWithLayer(0, screen.height - visible)
        }
    }
}

@Composable
private fun WithPlayerDock(
    model: AppViewModel,
    state: AppUiState,
    overlayGranted: Boolean,
    isActiveRoute: Boolean,
    onOpen: (Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    val gutters = LocalStudioGutters.current
    val workspace = model.midiWorkspace
    val animate = studioMotionEnabled()
    val visible = workspace.songId != null && workspace.report != null
    val glass = effectiveSurfaceEffects().glass
    val canvas = StudioTheme.colorScheme.background
    var dockHeight by remember { mutableIntStateOf(0) }
    val underlay = if (glass && (visible || dockHeight > 0)) rememberLayerBackdrop(backgroundColor = canvas) else null
    val inset = with(LocalDensity.current) { dockHeight.toDp() }
    Box(Modifier.fillMaxSize().padding(gutters).padding(LocalNavigationBarSpace.current.viewport)) {
        // Capture just the scrolling content. The dock samples this sibling layer, never itself.
        Box(Modifier.fillMaxSize().then(
            if (underlay == null) Modifier.padding(bottom = inset) else Modifier.layerBackdrop(underlay)
        )) {
            val tail = if (underlay == null) 0.dp else inset
            CompositionLocalProvider(LocalStudioGutters provides PaddingValues(bottom = tail), content = content)
        }
        val feedback = LocalStudioFeedback.current
        // Measure outside AnimatedVisibility so removing the dock also reports zero height.
        Box(Modifier.align(Alignment.BottomCenter)
            .padding(LocalNavigationBarSpace.current.dock)
            .onSizeChanged { dockHeight = it.height }) {
            androidx.compose.animation.AnimatedVisibility(
                visible,
                enter = if (animate) fadeIn(MusicMotion.tabFadeSpring()) + expandVertically(MusicMotion.dockSizeSpring()) else EnterTransition.None,
                exit = if (animate) fadeOut(MusicMotion.capsuleFadeSpring()) + shrinkVertically(MusicMotion.dockSizeSpring()) else ExitTransition.None,
            ) {
                val runtime by PlaybackPreparation.runtimeState.collectAsStateWithLifecycle()
                val importing by model.imports.state.collectAsStateWithLifecycle()
                val busy by model.libraryBusy.collectAsStateWithLifecycle()
                MiniPlayer(
                    workspace, onOpen, Modifier.widthIn(max = 620.dp).fillMaxWidth(),
                    backdrop = underlay,
                    allowStart = model.rootUiAllowed && !state.loading && !state.playbackInputUnavailable() &&
                        !importing.active && !busy,
                    title = currentSongTitle(model),
                    readyHint = playerReadyHint(state, model.rootUiAllowed, overlayGranted, runtime.syncStatus == SyncStatus.USER_CONFIRMED),
                    isActiveRoute = isActiveRoute,
                )
            }
        }
        if (isActiveRoute && feedback != null) SideEffect { feedback.dockHeightPx = dockHeight }
    }
}

@Composable
private fun UnscaledCanvas(content: @Composable () -> Unit) {
    val density = LocalDeviceDensity.current
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides density) { content() }
}
