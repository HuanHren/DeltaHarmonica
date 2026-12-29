package com.huanhren.deltaharmonica.ui

import android.animation.ValueAnimator
import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.playback.PlaybackSpeed
import com.huanhren.deltaharmonica.input.BackendAvailability
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.preference.ArrowPreference
import kotlin.math.roundToInt

internal enum class SettingsPage(
    val path: String,
    @StringRes val title: Int,
    @StringRes val keywords: Int,
) {
    PLAYBACK("playback", R.string.settings_playback, R.string.settings_playback_keywords),
    OVERLAY("overlay", R.string.settings_overlay, R.string.settings_overlay_description),
    CALIBRATION("calibration", R.string.settings_calibration, R.string.settings_calibration_description),
    ADVANCED("advanced", R.string.player_show_advanced, R.string.settings_advanced_keywords),
    LIBRARY("library", R.string.settings_library, R.string.settings_library_description),
    SYSTEM("system", R.string.settings_system, R.string.settings_input_keywords),
    UPDATES("updates", R.string.update_title, R.string.update_stable_channel),
    ABOUT("about", R.string.settings_about, R.string.settings_about_description),
    APPEARANCE("appearance", R.string.appearance, R.string.settings_appearance_keywords);

    val route: String get() = "settings/$path"

    companion object {
        val categoryGroups = listOf(
            R.string.settings_group_experience to listOf(PLAYBACK, OVERLAY, CALIBRATION, ADVANCED),
            R.string.settings_group_setup to listOf(LIBRARY, APPEARANCE, SYSTEM),
            R.string.settings_group_application to listOf(UPDATES, ABOUT),
        )
    }
}

@Composable
internal fun SettingsScreen(
    state: AppUiState,
    model: AppViewModel,
    overlayGranted: Boolean,
    updatesEnabled: Boolean,
    isCurrentEntry: Boolean,
    showBack: Boolean,
    onBack: () -> Unit,
    onCategory: (SettingsPage, SettingsEntry?) -> Unit,
) {
    val speed = model.preferences?.speed?.collectAsStateWithLifecycle()?.value ?: 1.0
    val size = LocalWindowInfo.current.containerSize
    val deviceDensity = LocalDeviceDensity.current
    val inlineStatus = with(deviceDensity) { size.width.toDp() } >= 360.dp && LocalDensity.current.fontScale <= 1.15f
    val colors = StudioTheme.colorScheme
    var searching by rememberSaveable { mutableStateOf(false) }
    var requestSearchFocus by rememberSaveable { mutableStateOf(false) }
    val search = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val scroll = rememberScrollState()
    val expanded = !LocalAppearance.current.reducedEffects && !searching &&
        ValueAnimator.areAnimatorsEnabled() && with(deviceDensity) { size.height.toDp() } >= 480.dp
    val header = MiuixScrollBehavior(snapAnimationSpec = tween(MusicMotion.navigation), flingAnimationSpec = null)
    fun closeSearch() {
        keyboard?.hide()
        requestSearchFocus = false
        searching = false
        search.setTextAndPlaceCursorAtEnd("")
    }
    BackHandler(isCurrentEntry && (searching || !LocalAppearance.current.predictiveBack)) {
        if (searching) {
            if (imeVisible) keyboard?.hide() else closeSearch()
        } else onBack()
    }
    LaunchedEffect(requestSearchFocus) {
        if (requestSearchFocus) {
            scroll.scrollTo(0)
            focus.requestFocus()
            keyboard?.show()
            requestSearchFocus = false
        }
    }
    val query = search.text.toString().trim()
    fun open(page: SettingsPage, setting: SettingsEntry? = null) {
        keyboard?.hide()
        onCategory(page, setting)
    }
    Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.TopCenter) {
        Scaffold(
            modifier = Modifier.widthIn(max = Spacing.contentWidth).fillMaxSize(),
            containerColor = colors.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                CompositionLocalProvider(LocalDensity provides minimumToolbarDensity(TopAppBarDefaults.CollapsedHeight)) {
                    TopAppBar(stringResource(R.string.nav_settings), expandable = expanded, color = colors.background,
                        scrollBehavior = if (expanded) header else null, defaultWindowInsetsPadding = false,
                        navigationIcon = {
                            if (searching) SettingsBackButton(::closeSearch)
                            else if (showBack) SettingsBackButton(onBack)
                        })
                }
            },
        ) { padding ->
            val navigation = LocalNavigationBarSpace.current
            Column(Modifier.fillMaxSize().padding(padding).padding(navigation.viewport).testTag("studio/settings-scroll")
                .then(if (expanded) Modifier.nestedScroll(header.nestedScrollConnection) else Modifier)
                .verticalScroll(scroll, overscrollEffect = null).padding(navigation.hidden)
                .padding(horizontal = Spacing.page)
                .padding(top = Spacing.small, bottom = Spacing.section),
                verticalArrangement = Arrangement.spacedBy(Spacing.section)) {
                if (searching) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextField(state = search, modifier = Modifier.weight(1f).focusRequester(focus)
                            .testTag("studio/settings/query"), lineLimits = TextFieldLineLimits.SingleLine,
                            label = stringResource(R.string.settings_search))
                        if (query.isNotEmpty()) MusicIconButton(
                            ProductIcon.Close, stringResource(R.string.settings_search_clear),
                            { search.setTextAndPlaceCursorAtEnd("") },
                        )
                    }
                } else {
                    Row(Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget).clip(RoundedCornerShape(ShapeTokens.controlRadius))
                        .background(colors.surface).testTag("studio/settings/search")
                        .clickable(role = Role.Button) {
                            searching = true
                            requestSearchFocus = true
                        }.padding(horizontal = Spacing.card, vertical = Spacing.item),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.item), verticalAlignment = Alignment.CenterVertically) {
                        ProductGlyph(ProductIcon.Search, colors.onSurfaceSecondary, Modifier.size(20.dp))
                        Text(stringResource(R.string.settings_search), color = colors.onSurfaceSecondary,
                            style = StudioTypography.bodyMedium)
                    }
                }
                if (query.isNotEmpty()) {
                    SettingsSearchResults(query, model.rootUiAllowed, updatesEnabled, onOpen = ::open)
                } else {
                    SettingsReadinessBanner(state, model.rootUiAllowed, overlayGranted, onOpen = ::open)
                    SettingsPage.categoryGroups.forEach { (groupTitle, categories) ->
                        PreferenceGroup(groupTitle) {
                            categories.forEachIndexed { index, category ->
                                if (index > 0) PreferenceRule(Modifier.padding(horizontal = Spacing.card))
                                val current = when (category) {
                                    SettingsPage.PLAYBACK -> PlaybackSpeed.label(speed)
                                    SettingsPage.OVERLAY -> stringResource(when {
                                        !model.rootUiAllowed -> R.string.settings_permission_unavailable
                                        overlayGranted -> R.string.settings_permission_granted
                                        else -> R.string.settings_permission_required
                                    })
                                    SettingsPage.CALIBRATION -> settingsCalibrationStatus(state)
                                    SettingsPage.LIBRARY -> settingsLibraryStatus(model)
                                    SettingsPage.SYSTEM -> stringResource(
                                        accessibilitySetting(model.rootUiAllowed, state.accessibilityAvailability()).status,
                                    )
                                    SettingsPage.ADVANCED, SettingsPage.UPDATES -> null
                                    SettingsPage.ABOUT -> versionSummary()
                                    SettingsPage.APPEARANCE -> stringResource(LocalAppearance.current.theme.labelRes())
                                }
                                SettingsCategoryRow(category, current, inlineStatus && category in inlineStatusPages) { open(category) }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val inlineStatusPages = setOf(SettingsPage.PLAYBACK, SettingsPage.OVERLAY, SettingsPage.APPEARANCE)

@Composable
private fun SettingsReadinessBanner(
    state: AppUiState,
    rootUiAllowed: Boolean,
    overlayGranted: Boolean,
    onOpen: (SettingsPage, SettingsEntry?) -> Unit,
) {
    val target = when {
        state.loadError != null || state.loading || state.saved == null -> SettingsEntry.CALIBRATION
        !rootUiAllowed -> null
        state.selectedBackendStatus?.available != true -> SettingsEntry.INPUT_STATUS
        !overlayGranted -> SettingsEntry.OVERLAY_PERMISSION
        else -> null
    }
    val summary = when (target) {
        SettingsEntry.CALIBRATION -> if (state.loading || state.loadError != null) settingsCalibrationStatus(state)
            else stringResource(R.string.setup_calibrate)
        SettingsEntry.INPUT_STATUS -> stringResource(R.string.setup_input)
        SettingsEntry.OVERLAY_PERMISSION -> stringResource(R.string.setup_overlay)
        else -> stringResource(if (rootUiAllowed) R.string.setup_ready else R.string.setup_preview)
    }
    PreferenceGroup {
        ArrowPreference(
            title = stringResource(R.string.settings_overview_title),
            summary = summary,
            startAction = {
                val icon = when (target) {
                    SettingsEntry.CALIBRATION -> ProductIcon.Calibration
                    SettingsEntry.INPUT_STATUS -> ProductIcon.Shield
                    SettingsEntry.OVERLAY_PERMISSION -> ProductIcon.Overlay
                    else -> ProductIcon.Wave
                }
                ProductGlyph(icon, StudioTheme.colorScheme.primary)
            },
            modifier = Modifier.heightIn(min = Spacing.touchTarget).testTag("studio/settings/readiness"),
            insideMargin = PaddingValues(horizontal = Spacing.card, vertical = Spacing.item),
            onClick = { onOpen(target?.page ?: SettingsPage.PLAYBACK, target) },
        )
    }
}

@Composable
private fun SettingsCategoryRow(category: SettingsPage, current: String?,
                                inline: Boolean, onClick: () -> Unit) {
    ArrowPreference(
        title = stringResource(category.title),
        summary = current?.takeUnless { inline },
        modifier = Modifier.testTag("studio/settings/category/${category.path}").heightIn(min = Spacing.touchTarget),
        endActions = {
            if (inline && current != null) Text(current, color = StudioTheme.colorScheme.onSurfaceSecondary,
                style = StudioTypography.value, maxLines = 1)
        },
        insideMargin = PaddingValues(horizontal = Spacing.card, vertical = Spacing.item),
        onClick = onClick,
    )
}

@Composable
private fun SettingsSearchResults(
    query: String,
    rootAllowed: Boolean,
    updatesEnabled: Boolean,
    onOpen: (SettingsPage, SettingsEntry?) -> Unit,
) {
    val resources = LocalResources.current
    val entries = SettingsEntry.entries.filter {
        (rootAllowed || it != SettingsEntry.ROOT) && (updatesEnabled || it.page != SettingsPage.UPDATES)
    }
    val matches = searchSettings(query, entries, resources::getString)
    val categoryMatches = SettingsPage.entries.filter { page ->
        resources.getString(page.title).contains(query, ignoreCase = true) ||
            matches.isEmpty() && resources.getString(page.keywords).contains(query, ignoreCase = true)
    }
    if (matches.isEmpty() && categoryMatches.isEmpty()) {
        SupportingText(stringResource(R.string.settings_search_empty))
        return
    }
    PreferenceGroup {
        matches.forEach { entry ->
            ArrowPreference(
                stringResource(entry.title), summary = stringResource(entry.page.title),
                modifier = Modifier.heightIn(min = Spacing.touchTarget).testTag("studio/settings/result/${entry.name}"),
                onClick = { onOpen(entry.page, entry) },
            )
        }
        categoryMatches.forEach { page ->
            SettingsCategoryRow(page, null, inline = false) { onOpen(page, null) }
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
internal fun SettingsDetailPage(
    page: SettingsPage, highlight: SettingsHighlight?, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    val target = remember(highlight?.entry, scroll) { highlight?.let { SettingsScrollTarget(it, scroll) } }
    Box(Modifier.fillMaxSize().background(StudioTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
        StudioDetailScaffold(
            title = stringResource(page.title),
            scrolled = scroll.canScrollBackward,
            modifier = Modifier.widthIn(max = Spacing.contentWidth).fillMaxSize().testTag("studio/settings/page/${page.path}"),
            navigationIcon = { SettingsBackButton(onBack) },
        ) { padding ->
            CompositionLocalProvider(LocalSettingsScrollTarget provides target) {
                Column(Modifier.fillMaxSize().padding(padding).onGloballyPositioned {
                    target?.viewportTop?.value = it.positionInRoot().y
                }.verticalScroll(scroll)
                    .padding(horizontal = Spacing.page).padding(top = Spacing.small, bottom = Spacing.section),
                    verticalArrangement = Arrangement.spacedBy(Spacing.card), content = content)
            }
        }
    }
}

@Composable
private fun SettingsBackButton(onBack: () -> Unit) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val label = stringResource(R.string.action_back)
    IconButton(onClick = onBack, modifier = Modifier.size(Spacing.touchTarget)
        .testTag("studio/settings/back").semantics { contentDescription = label }) {
        ProductGlyph(ProductIcon.Back, StudioTheme.colorScheme.onSurface, Modifier.size(22.dp)
            .scale(scaleX = if (rtl) -1f else 1f, scaleY = 1f))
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
internal fun accessibilityStatus(state: AppUiState) = stringResource(when (
    state.accessibilityAvailability()
) {
    BackendAvailability.AVAILABLE -> R.string.settings_accessibility_connected
    BackendAvailability.NOT_ENABLED -> R.string.settings_accessibility_disabled
    BackendAvailability.NOT_CONNECTED -> R.string.settings_accessibility_disconnected
    else -> R.string.settings_accessibility_unknown
})

@Composable
internal fun versionSummary(): String {
    val context = LocalContext.current
    val version = androidx.compose.runtime.remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    return stringResource(R.string.version_info, version)
}
