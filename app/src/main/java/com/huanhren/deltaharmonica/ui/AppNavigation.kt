package com.huanhren.deltaharmonica.ui

import android.animation.ValueAnimator

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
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
import top.yukonga.miuix.kmp.anim.SinOutEasing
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
    val route = entry?.destination?.route ?: StudioTab.LIBRARY.route
    val state by model.state.collectAsStateWithLifecycle()
    val appearance = LocalAppearance.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(activity)) }
    var quickMenu by rememberSaveable { mutableStateOf(false) }
    // Explicit play requests belong to one live navigation entry.
    var startRequestEntry by remember { mutableStateOf<String?>(null) }
    val capsuleScroll = remember(route, appearance.hideOnScroll) { Channel<Unit>(Channel.CONFLATED) }
    var capsuleVisible by remember(capsuleScroll) { mutableStateOf(true) }
    val capsuleTransition = remember(capsuleScroll) { MutableTransitionState(true) }
    capsuleTransition.targetState = capsuleVisible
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
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    capsuleVisible = gesture.visibleAfterScroll(capsuleVisible, available.y)
                    capsuleScroll.trySend(Unit)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.SideEffect && consumed.y != 0f && !capsuleVisible) {
                    capsuleScroll.trySend(Unit)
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
    fun tab(next: StudioTab) {
        if (nav.currentDestination?.route == next.route) return
        startRequestEntry = null
        if (next == StudioTab.LIBRARY && nav.popBackStack(StudioTab.LIBRARY.route, inclusive = false, saveState = true)) return
        nav.navigate(next.route) {
            popUpTo(StudioTab.LIBRARY.route) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        when (next) {
            StudioTab.PLAYER -> nav.currentBackStackEntry?.savedStateHandle?.set("player-cover-origin", "tab")
            StudioTab.SETTINGS -> nav.currentBackStackEntry?.savedStateHandle?.set("settings-shortcut", false)
            else -> Unit
        }
    }
    fun openSettingsFromSource() {
        if (nav.currentDestination?.route == StudioTab.SETTINGS.route) return
        nav.navigate(StudioTab.SETTINGS.route) { launchSingleTop = true }
        nav.currentBackStackEntry?.savedStateHandle?.set("settings-shortcut", true)
    }
    fun openPlayer(origin: String, start: Boolean = false) {
        if (nav.currentDestination?.route == StudioTab.PLAYER.route) return
        nav.navigate(StudioTab.PLAYER.route) { launchSingleTop = true }
        val player = nav.currentBackStackEntry?.takeIf { it.destination.route == StudioTab.PLAYER.route }
        player?.savedStateHandle?.set("player-cover-origin", origin)
        startRequestEntry = if (start) player?.id else null
    }
    fun collapsePlayer() {
        if (nav.currentDestination?.route != StudioTab.PLAYER.route) return
        startRequestEntry = null
        if (!nav.popBackStack()) tab(StudioTab.LIBRARY)
    }
    fun calibrate() {
        model.beginCalibration()
        nav.navigate("calibration") { launchSingleTop = true }
    }
    val landscapePlayer = route == StudioTab.PLAYER.route &&
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val showNavigation = primary != null && !landscapePlayer && WindowInsets.ime.getBottom(density) == 0
    val animate = !appearance.reducedEffects && ValueAnimator.areAnimatorsEnabled()
    val settingsDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val floating = appearance.navigationStyle == NavigationStyle.FLOATING
    val navLabelSpace = if (appearance.showLabels) 16.dp * density.fontScale.coerceAtLeast(1f) else 0.dp
    val barHeight = Spacing.touchTarget + navLabelSpace
    val canvas = StudioTheme.colorScheme.background
    val captureNavigation = floating && materialReady && showNavigation &&
        (capsuleTransition.currentState || capsuleTransition.targetState)
    val backdrop = if (captureNavigation && (effects.blur || effects.glass)) {
        rememberLayerBackdrop(backgroundColor = canvas)
    } else null
    fun AnimatedContentTransitionScope<NavBackStackEntry>.transfersPlayer(): Boolean =
        initialState.destination.route == StudioTab.PLAYER.route || targetState.destination.route == StudioTab.PLAYER.route
    val enterPage: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        when {
            !animate -> EnterTransition.None
            transfersPlayer() -> slideInVertically(tween(MusicMotion.page, easing = SinOutEasing)) { it }
            else -> fadeIn(tween(MusicMotion.navigation))
        }
    }
    val exitPage: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        when {
            !animate -> ExitTransition.None
            // The opaque player surface travels over the outgoing route without mixing their text.
            transfersPlayer() -> ExitTransition.KeepUntilTransitionsFinished
            else -> fadeOut(tween(MusicMotion.navigation))
        }
    }
    val popEnterPage: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        if (transfersPlayer()) EnterTransition.None else enterPage()
    }
    val popExitPage: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        if (animate && transfersPlayer()) {
            slideOutVertically(tween(MusicMotion.page, easing = SinOutEasing)) { it }
        } else exitPage()
    }
    val bottomBar: @Composable () -> Unit = {
        if (showNavigation) {
            AnimatedVisibility(visibleState = capsuleTransition,
                enter = if (animate) fadeIn(tween(MusicMotion.feedback)) +
                    expandVertically(tween(MusicMotion.feedback), expandFrom = Alignment.Bottom) else EnterTransition.None,
                exit = if (animate) fadeOut(tween(MusicMotion.navigationExit)) +
                    shrinkVertically(tween(MusicMotion.navigationExit), shrinkTowards = Alignment.Bottom) else ExitTransition.None) {
                CompositionLocalProvider(LocalStudioBackdrop provides backdrop) {
                    StudioBottomBar(appearance.tabs, primary, appearance.showLabels, barHeight,
                        appearance.navigationStyle, onSelect = ::tab)
                }
            }
        }
    }
    Scaffold(containerColor = StudioTheme.colorScheme.background, contentWindowInsets = WindowInsets(0, 0, 0, 0)) {
        Box(Modifier.fillMaxSize().background(canvas)
            .then(if (immersive) Modifier else Modifier.safeDrawingPadding())) {
            NavigationViewport(bottomBar) { reservedHeight ->
                Box(Modifier.fillMaxSize()
                    .then(if (backdrop == null) Modifier else Modifier.layerBackdrop(backdrop))
                    .padding(bottom = reservedHeight)
                    .then(if (showNavigation && appearance.hideOnScroll) Modifier.nestedScroll(scroll)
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
                        NavHost(navController = nav, startDestination = StudioTab.LIBRARY.route, modifier = Modifier.fillMaxSize(),
                            enterTransition = enterPage, exitTransition = exitPage,
                            popEnterTransition = popEnterPage, popExitTransition = popExitPage) {
                            composable(StudioTab.HOME.route) {
                                HomeScreen(state, model, onCalibrate = ::calibrate,
                                    onLibrary = { tab(StudioTab.LIBRARY) }, onPlayer = { tab(StudioTab.PLAYER) },
                                    onSettings = ::openSettingsFromSource, onImport = { nav.navigate("import") { launchSingleTop = true } },
                                    onOverlay = { activity.openOverlay(CalibrationOverlayService.ACTION_SHOW_PLAYER) },
                                    onOnline = { nav.navigate("online-library") { launchSingleTop = true } },
                                    onMenu = { quickMenu = true })
                            }
                            composable(StudioTab.LIBRARY.route) { libraryEntry ->
                                CompositionLocalProvider(LocalCoverTransition provides
                                    if (animate) CoverTransition(this@SharedTransitionLayout, this@composable, "none") else null) {
                                    WithPlayerDock(model, state, overlayGranted, {
                                        if (nav.currentBackStackEntry?.id == libraryEntry.id) openPlayer("mini", it)
                                    }) {
                                        LibraryScreen(model, onImport = { nav.navigate("import") { launchSingleTop = true } },
                                            onPlayer = { origin -> if (nav.currentBackStackEntry?.id == libraryEntry.id) openPlayer(origin) },
                                            onMenu = { quickMenu = true },
                                            onOnline = { nav.navigate("online-library") { launchSingleTop = true } },
                                            isCurrentEntry = entry?.id == libraryEntry.id)
                                    }
                                }
                            }
                            composable(StudioTab.PLAYER.route) { playerEntry ->
                                val origin = playerEntry.savedStateHandle.get<String>("player-cover-origin") ?: "tab"
                                CompositionLocalProvider(LocalCoverTransition provides
                                    if (animate) CoverTransition(this@SharedTransitionLayout, this@composable, origin) else null) {
                                    PlayerScreen(
                                        activity, state, model, onLibrary = { tab(StudioTab.LIBRARY) },
                                        onCalibrate = ::calibrate,
                                        onOverlay = { activity.openOverlay(CalibrationOverlayService.ACTION_SHOW_PLAYER) },
                                        onCollapse = { if (nav.currentBackStackEntry?.id == playerEntry.id) collapsePlayer() },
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
                                CompositionLocalProvider(LocalCoverTransition provides
                                    if (animate) CoverTransition(this@SharedTransitionLayout, this@composable, "none") else null) {
                                    WithPlayerDock(model, state, overlayGranted, {
                                        if (nav.currentBackStackEntry?.id == onlineEntry.id) openPlayer("mini", it)
                                    }) {
                                        OnlineLibraryScreen(model, state.saved,
                                            onBack = { if (nav.currentDestination?.route == "online-library") nav.popBackStack() },
                                            onPlay = { if (nav.currentBackStackEntry?.id == onlineEntry.id) openPlayer("online", true) },
                                            isCurrentEntry = entry?.id == onlineEntry.id)
                                    }
                                }
                            }
                            composable("import") {
                                ImportScreen(activity, state.saved, model, onBack = { nav.popBackStack() },
                                    onPlayer = { tab(StudioTab.PLAYER) }, onLibrary = { tab(StudioTab.LIBRARY) })
                            }
                            composable("calibration") {
                                UnscaledCanvas {
                                    CalibrationScreen(state, activity, model::select, model::move, model::nudge,
                                        model::reset, model::save, onBack = { nav.popBackStack() })
                                }
                            }
                            composable(StudioTab.SETTINGS.route) { settingsEntry ->
                                val fromShortcut by settingsEntry.savedStateHandle.getStateFlow("settings-shortcut", false)
                                    .collectAsStateWithLifecycle()
                                SettingsScreen(
                                    state, model, overlayGranted, updatesEnabled = updates.enabled,
                                    isCurrentEntry = entry?.id == settingsEntry.id,
                                    showBack = fromShortcut, onBack = { nav.popBackStack() }, onMenu = { quickMenu = true },
                                    onCategory = { page, target ->
                                        if (nav.currentBackStackEntry?.id == settingsEntry.id) {
                                            nav.navigate(page.route)
                                            nav.currentBackStackEntry?.savedStateHandle?.set("settings-target", target?.name)
                                        }
                                    },
                                )
                            }
                            SettingsPage.entries.forEach { page ->
                                composable(page.route,
                                    enterTransition = {
                                        if (animate) fadeIn(tween(MusicMotion.page)) +
                                            slideInHorizontally(tween(MusicMotion.page)) { settingsDirection * it / 8 }
                                        else EnterTransition.None
                                    },
                                    popExitTransition = {
                                        if (animate) fadeOut(tween(MusicMotion.page)) +
                                            slideOutHorizontally(tween(MusicMotion.page)) { settingsDirection * it / 8 }
                                        else ExitTransition.None
                                    },
                                ) { detailEntry ->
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
            BackHandler(enabled = !appearance.predictiveBack && route != StudioTab.LIBRARY.route &&
                route != StudioTab.SETTINGS.route && route != "test" && !quickMenu) {
                nav.popBackStack()
            }
            updateOffer?.let { release ->
                if (!immersive && !quickMenu && route != StudioTab.PLAYER.route && route != SettingsPage.UPDATES.route) {
                    ProductDialog(
                        title = stringResource(R.string.update_available),
                        onClose = updates::dismissOffer,
                        confirm = stringResource(R.string.update_show),
                        onConfirm = {
                            updates.dismissOffer()
                            nav.navigate(SettingsPage.UPDATES.route) { launchSingleTop = true }
                        },
                    ) {
                        SupportingText(stringResource(R.string.update_latest, release.tag))
                        SupportingText(versionSummary())
                    }
                }
            }
            if (quickMenu) ProductSheet(stringResource(R.string.studio_routes), { quickMenu = false }) {
                StudioTab.entries.forEach { item ->
                    top.yukonga.miuix.kmp.preference.ArrowPreference(title = stringResource(item.labelRes()),
                        modifier = Modifier.testTag("studio/menu/${item.route}"), onClick = {
                        quickMenu = false
                        if (item == StudioTab.SETTINGS) openSettingsFromSource() else tab(item)
                    })
                }
            }
        }
    }
}

@Composable
private fun NavigationViewport(
    bottomBar: @Composable () -> Unit,
    content: @Composable (Dp) -> Unit,
) {
    // The backdrop captures the full viewport. Only the content inside it avoids the measured bar.
    SubcomposeLayout(Modifier.fillMaxSize()) { bounds ->
        val bar = subcompose("bottom-bar") { Box(Modifier.fillMaxWidth()) { bottomBar() } }
            .single().measure(bounds.copy(minHeight = 0))
        val screen = subcompose("content") { content(bar.height.toDp()) }.single().measure(bounds)
        layout(screen.width, screen.height) {
            screen.placeRelative(0, 0)
            bar.placeRelative(0, screen.height - bar.height)
        }
    }
}

@Composable
private fun WithPlayerDock(
    model: AppViewModel,
    state: AppUiState,
    overlayGranted: Boolean,
    onOpen: (Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    val gutters = LocalStudioGutters.current
    val workspace = model.midiWorkspace
    val animate = !LocalAppearance.current.reducedEffects && ValueAnimator.areAnimatorsEnabled()
    Column(Modifier.fillMaxSize().padding(gutters), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(LocalStudioGutters provides PaddingValues(), content = content)
        }
        AnimatedVisibility(workspace.songId != null && workspace.report != null,
            enter = if (animate) fadeIn(tween(MusicMotion.dock)) + expandVertically(tween(MusicMotion.dock)) else EnterTransition.None,
            exit = if (animate) fadeOut(tween(MusicMotion.feedback)) + shrinkVertically(tween(MusicMotion.dock)) else ExitTransition.None) {
            val runtime by PlaybackPreparation.runtimeState.collectAsStateWithLifecycle()
            val importing by model.imports.state.collectAsStateWithLifecycle()
            val busy by model.libraryBusy.collectAsStateWithLifecycle()
            MiniPlayer(
                workspace, onOpen, Modifier.widthIn(max = 620.dp).fillMaxWidth(),
                allowStart = model.rootUiAllowed && !state.loading && !state.playbackInputUnavailable() &&
                    !importing.active && !busy,
                title = currentSongTitle(model),
                readyHint = playerReadyHint(state, model.rootUiAllowed, overlayGranted, runtime.syncStatus == SyncStatus.USER_CONFIRMED),
            )
        }
    }
}

@Composable
private fun UnscaledCanvas(content: @Composable () -> Unit) {
    val density = LocalDeviceDensity.current
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides density) { content() }
}
