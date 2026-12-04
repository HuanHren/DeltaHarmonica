package com.huanhren.deltaharmonica.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import kotlin.math.roundToInt

internal enum class SettingsPage(
    val path: String,
    @StringRes val title: Int,
    val icon: ProductIcon,
) {
    PLAYBACK("playback", R.string.settings_playback, ProductIcon.Wave),
    OVERLAY("overlay", R.string.settings_overlay, ProductIcon.Overlay),
    CALIBRATION("calibration", R.string.settings_calibration, ProductIcon.Calibration),
    LIBRARY("library", R.string.settings_library, ProductIcon.Library),
    SYSTEM("system", R.string.settings_system, ProductIcon.Shield),
    UPDATES("updates", R.string.update_title, ProductIcon.Info),
    ABOUT("about", R.string.settings_about, ProductIcon.Info),
    APPEARANCE("appearance", R.string.appearance, ProductIcon.Settings);

    val route: String get() = "settings/$path"

    companion object {
        val categoryGroups = listOf(
            listOf(PLAYBACK, OVERLAY, CALIBRATION),
            listOf(LIBRARY, APPEARANCE, SYSTEM, UPDATES, ABOUT),
        )
    }
}

@Composable
internal fun SettingsScreen(
    state: AppUiState,
    model: AppViewModel,
    overlayGranted: Boolean,
    onMenu: () -> Unit,
    onHeaderScroll: (Offset, NestedScrollSource) -> Unit,
    onCategory: (SettingsPage) -> Unit,
) {
    val speed = model.preferences?.speed?.collectAsStateWithLifecycle()?.value ?: 1.0
    val canvas = StudioTheme.colorScheme.background
    val reduced = LocalAppearance.current.reducedEffects
    val header = if (reduced) null else MiuixScrollBehavior(snapAnimationSpec = tween(MusicMotion.navigation), flingAnimationSpec = null)
    val headerScroll = remember(header, onHeaderScroll) {
        header?.nestedScrollConnection?.let { connection ->
            object : NestedScrollConnection by connection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                    connection.onPreScroll(available, source).also { onHeaderScroll(it, source) }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                    connection.onPostScroll(consumed, available, source).also { onHeaderScroll(it, source) }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(canvas), contentAlignment = Alignment.TopCenter) {
        Scaffold(
            modifier = Modifier.widthIn(max = Spacing.contentWidth).fillMaxSize(),
            containerColor = canvas,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(stringResource(R.string.nav_settings), expandable = !reduced, color = canvas,
                    scrollBehavior = header, defaultWindowInsetsPadding = false, actions = {
                        MusicIconButton(ProductIcon.More, stringResource(R.string.studio_routes), onMenu, Modifier.testTag("studio/menu"))
                    })
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().testTag("studio/settings-scroll")
                .then(if (headerScroll == null) Modifier else Modifier.nestedScroll(headerScroll))
                .verticalScroll(rememberScrollState()).padding(padding).padding(horizontal = Spacing.page)
                .padding(bottom = Spacing.item), verticalArrangement = Arrangement.spacedBy(Spacing.card)) {
                SettingsPage.categoryGroups.forEach { group ->
                    Column(Modifier.fillMaxWidth()) {
                        PreferenceRule()
                        group.forEachIndexed { index, category ->
                            if (index > 0) PreferenceRule(Modifier.padding(start = 36.dp))
                            val current = when (category) {
                                SettingsPage.PLAYBACK -> stringResource(
                                    R.string.settings_playback_summary, selectedBackendLabel(state, model.rootUiAllowed),
                                    speed.roundToInt(),
                                )
                                SettingsPage.OVERLAY -> overlayStatus(model.rootUiAllowed, overlayGranted)
                                SettingsPage.CALIBRATION -> settingsCalibrationStatus(state)
                                SettingsPage.LIBRARY -> settingsLibraryStatus(model)
                                SettingsPage.SYSTEM -> accessibilityStatus(state)
                                SettingsPage.UPDATES -> stringResource(R.string.update_stable_channel)
                                SettingsPage.ABOUT -> versionSummary()
                                SettingsPage.APPEARANCE -> stringResource(LocalAppearance.current.theme.labelRes())
                            }
                            ArrowPreference(
                                title = stringResource(category.title),
                                summary = current,
                                modifier = Modifier.testTag("studio/settings/category/${category.path}")
                                    .heightIn(min = Spacing.touchTarget),
                                startAction = {
                                    ProductGlyph(category.icon, StudioTheme.colorScheme.primary, Modifier.size(20.dp))
                                },
                                insideMargin = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                                onClick = { onCategory(category) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PreferenceRule(modifier: Modifier = Modifier) {
    Spacer(modifier.fillMaxWidth().height(1.dp).background(
        StudioTheme.colorScheme.onSurfaceSecondary.copy(alpha = .16f),
    ))
}

@Composable
internal fun SettingsDetailPage(page: SettingsPage, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().background(StudioTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
        StudioDetailScaffold(
            title = stringResource(page.title),
            scrolled = scroll.canScrollBackward,
            modifier = Modifier.widthIn(max = Spacing.contentWidth).fillMaxSize().testTag("studio/settings/page/${page.path}"),
            navigationIcon = {
                val label = stringResource(R.string.action_back)
                IconButton(onClick = onBack, modifier = Modifier.size(Spacing.touchTarget)
                    .testTag("studio/settings/back").semantics { contentDescription = label }) {
                    ProductGlyph(ProductIcon.Back, StudioTheme.colorScheme.onSurface, Modifier.size(22.dp)
                        .scale(scaleX = if (rtl) -1f else 1f, scaleY = 1f))
                }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding)
                .padding(horizontal = Spacing.page).padding(top = Spacing.small, bottom = Spacing.section),
                verticalArrangement = Arrangement.spacedBy(Spacing.card), content = content)
        }
    }
}

@Composable
internal fun overlayStatus(rootAllowed: Boolean, overlayGranted: Boolean) = stringResource(when {
    !rootAllowed -> R.string.settings_overlay_unavailable
    overlayGranted -> R.string.settings_overlay_allowed
    else -> R.string.settings_overlay_blocked
})

@Composable
internal fun settingsCalibrationStatus(state: AppUiState) = when {
    state.loadError != null -> stringResource(R.string.settings_calibration_error)
    state.loading -> stringResource(R.string.layout_loading)
    state.saved != null -> stringResource(R.string.layout_ready, state.saved.targets.size)
    else -> stringResource(R.string.layout_missing)
}

@Composable
internal fun settingsLibraryStatus(model: AppViewModel): String {
    val count = model.songs.items.collectAsStateWithLifecycle().value.size
    val loading = model.libraryLoading.collectAsStateWithLifecycle().value
    val error = model.libraryError.collectAsStateWithLifecycle().value
    return when {
        error != null -> stringResource(R.string.studio_error_library)
        loading -> stringResource(R.string.studio_library_wait)
        else -> pluralStringResource(R.plurals.settings_library_count, count, count)
    }
}

@Composable
internal fun accessibilityStatus(state: AppUiState) = stringResource(
    if (state.backends.any { (name, status) -> name == "Accessibility" && status.available })
        R.string.settings_accessibility_connected else R.string.settings_accessibility_disconnected
)

@Composable
internal fun versionSummary(): String {
    val context = LocalContext.current
    val version = androidx.compose.runtime.remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    return stringResource(R.string.version_info, version)
}
