package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.data.protectedSong

import android.animation.ValueAnimator
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalHapticFeedback
import top.yukonga.miuix.kmp.preference.SwitchPreference
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.input.BackendAvailability
import com.huanhren.deltaharmonica.input.BackendStatus
import com.huanhren.deltaharmonica.input.RootAuthorizationState
import com.huanhren.deltaharmonica.input.RootCleanup
import com.huanhren.deltaharmonica.input.RootInputReadiness
import com.huanhren.deltaharmonica.input.RootPlaybackLockState
import com.huanhren.deltaharmonica.input.RootRecoveryResult
import com.huanhren.deltaharmonica.input.RootSessionPhase
import com.huanhren.deltaharmonica.input.RootSessionState
import com.huanhren.deltaharmonica.playback.PlaybackPreparation
import com.huanhren.deltaharmonica.playback.PlaybackInput
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import com.huanhren.deltaharmonica.ui.theme.StudioSwitchPreference
import kotlin.math.roundToInt

@Composable
internal fun PlaybackPreferences(state: AppUiState, model: AppViewModel) {
    val preferences = model.preferences
    val speed = preferences?.speed?.collectAsStateWithLifecycle()?.value ?: 1.0
    val range = preferences?.range?.collectAsStateWithLifecycle()?.value ?: PlaybackRange.FIRST_8
    val volumeStop = preferences?.volumeStop?.collectAsStateWithLifecycle()?.value ?: true
    val volumePause = preferences?.volumePause?.collectAsStateWithLifecycle()?.value ?: false
    val idle = settingsPlaybackIdle()
    PreferenceGroup(R.string.performance_settings) {
        StudioDropdown(PlaybackRange.entries, range, { stringResource(it.rangeLabel()) }, SettingsEntry.DEFAULT_RANGE,
            idle, onChange = model::setDefaultRange)
        PlaybackSpeedSlider(stringResource(R.string.default_speed), speed, idle,
            Modifier.settingsAnchor(SettingsEntry.DEFAULT_SPEED).padding(horizontal = Spacing.card, vertical = Spacing.small),
            onChange = model::setDefaultSpeed)
        Column(Modifier.settingsAnchor(SettingsEntry.OCTAVE)) { OctaveSwitch(model, idle) }
        StudioSwitchPreference(model.midiWorkspace.skipSemitone, model::setSkipSemitone, stringResource(R.string.player_skip_semitone),
            summary = stringResource(R.string.player_skip_semitone_summary), enabled = idle,
            modifier = Modifier.settingsAnchor(SettingsEntry.SKIP_SEMITONE))
    }
    PreferenceGroup {
        val choices = settingsBackends(state, model.rootUiAllowed)
        val selected = choices.indexOfFirst { it.first == state.preferredBackend }
        if (selected >= 0) {
            OverlayDropdownPreference(choices.map { (name, _) -> backendLabel(name) }, selected, stringResource(R.string.backend),
                modifier = Modifier.settingsAnchor(SettingsEntry.BACKEND),
                onSelectedIndexChange = { index -> model.selectBackend(choices[index].first) }, enabled = idle)
            state.selectedBackendStatus?.let { status ->
                SupportingText(backendSummary(state.selectedBackend, status), Modifier.padding(horizontal = Spacing.card))
            }
        } else {
            BasicComponent(title = stringResource(R.string.backend), summary = stringResource(R.string.settings_no_backend),
                modifier = Modifier.settingsAnchor(SettingsEntry.BACKEND))
        }
    }
    PreferenceGroup(R.string.settings_volume_shortcuts) {
        StudioSwitchPreference(volumeStop, { preferences?.setVolumeStop(it) }, stringResource(R.string.volume_stop),
            summary = stringResource(R.string.volume_stop_summary), enabled = idle,
            modifier = Modifier.settingsAnchor(SettingsEntry.VOLUME_STOP))
        StudioSwitchPreference(volumePause, { preferences?.setVolumePause(it) }, stringResource(R.string.volume_pause),
            summary = stringResource(R.string.volume_pause_summary), enabled = idle,
            modifier = Modifier.settingsAnchor(SettingsEntry.VOLUME_PAUSE))
    }
}

@Composable
internal fun OverlayPreferences(rootAllowed: Boolean, overlayGranted: Boolean, onControls: () -> Unit, onPermission: () -> Unit) {
    PreferenceGroup {
        if (rootAllowed && overlayGranted) {
            ArrowPreference(stringResource(R.string.player_open_game_controls), onClick = onControls)
        }
        OverlayPermissionStatus(rootAllowed, overlayGranted, onPermission, Modifier.settingsAnchor(SettingsEntry.OVERLAY_PERMISSION))
    }
}

@Composable
internal fun CalibrationPreferences(
    state: AppUiState,
    model: AppViewModel,
    onCalibrate: () -> Unit,
    onCalibrationOverlay: () -> Unit,
    onTest: () -> Unit,
) {
    val idle = settingsPlaybackIdle()
    PreferenceGroup {
        ArrowPreference(stringResource(R.string.calibrate), summary = state.loadError?.let { messageText(it) } ?: settingsCalibrationStatus(state),
            modifier = Modifier.settingsAnchor(SettingsEntry.CALIBRATION),
            enabled = idle && !state.loading && !state.saving && state.loadError == null, onClick = onCalibrate)
        if (state.loadError != null) ArrowPreference(stringResource(R.string.retry_read), onClick = model::load)
        if (model.rootUiAllowed) ArrowPreference(stringResource(R.string.calibration_overlay), enabled = idle, onClick = onCalibrationOverlay)
        ArrowPreference(stringResource(R.string.calibration_test), enabled = idle && state.saved != null, onClick = onTest,
            modifier = Modifier.settingsAnchor(SettingsEntry.CALIBRATION_TEST))
    }
}

@Composable
internal fun LibraryPreferences(model: AppViewModel, onLibrary: () -> Unit, onImport: () -> Unit) {
    PreferenceGroup {
        ArrowPreference(stringResource(R.string.open_library), summary = settingsLibraryStatus(model), onClick = onLibrary)
        ArrowPreference(stringResource(R.string.library_import_track), modifier = Modifier.settingsAnchor(SettingsEntry.IMPORT),
            onClick = onImport)
    }
    DownloadPreferences(model.songs)
    BackupSection(model, settingsPlaybackIdle())
}

@Composable
private fun BackupSection(model: AppViewModel, idle: Boolean) {
    val context = LocalContext.current
    val app = context.applicationContext as com.huanhren.deltaharmonica.DeltaHarmonicaApp
    val busy by model.libraryBusy.collectAsStateWithLifecycle()
    val imports by model.imports.state.collectAsStateWithLifecycle()
    val ui by model.state.collectAsStateWithLifecycle()
    val allowed = idle && !busy && !imports.active && !ui.draftChanged && !ui.saving && !ui.loading
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) model.transferBackup(app, uri, restore = false) }
    val open = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { pending = it?.toString() }
    val songs by model.songs.items.collectAsStateWithLifecycle()
    val excluded = songs.count { it.protectedSong }
    PreferenceGroup(R.string.backup_title) {
        if (excluded > 0) SupportingText(stringResource(R.string.azure_excluded, excluded), Modifier.padding(Spacing.card))
        ArrowPreference(stringResource(R.string.backup_save), summary = stringResource(R.string.backup_includes),
            modifier = Modifier.settingsAnchor(SettingsEntry.BACKUP), enabled = allowed, onClick = {
                save.launch("DeltaHarmonica-${java.time.LocalDate.now()}.dhbackup")
            })
        ArrowPreference(stringResource(R.string.backup_restore), enabled = allowed,
            onClick = { open.launch(arrayOf("*/*")) })
        val result = model.backupResult
        if (busy || ui.draftChanged || result != null) SupportingText(when {
            busy -> stringResource(R.string.studio_library_wait)
            ui.draftChanged -> stringResource(R.string.backup_draft)
            else -> messageText(checkNotNull(result))
        }, Modifier.padding(Spacing.card), error = result is com.huanhren.deltaharmonica.message.AppError)
    }
    pending?.let { address ->
        ProductDialog(stringResource(R.string.backup_restore), { pending = null },
            stringResource(R.string.backup_restore), onConfirm = {
                pending = null
                model.transferBackup(app, address.toUri(), restore = true)
            }, enabled = allowed) { Text(stringResource(R.string.backup_warning)) }
    }
}

@Composable
internal fun SystemPreferences(
    state: AppUiState,
    model: AppViewModel,
    overlayGranted: Boolean,
    onOverlayPermission: () -> Unit,
) {
    val context = LocalContext.current
    val progress by rememberControlsProgress()
    val idle = playbackControls(progress, PlaybackPreparation.activeRunner != null, PlaybackPreparation.cancelPendingStart != null).canStart
    var accessibilityError by rememberSaveable { mutableStateOf(false) }
    PreferenceGroup(R.string.permissions) {
        val access = accessibilitySetting(model.rootUiAllowed, state.accessibilityAvailability())
        PermissionStateRow(R.string.settings_accessibility_title, access.status, access.reason, access.problem,
            Modifier.settingsAnchor(SettingsEntry.ACCESSIBILITY))
        if (access == AccessibilitySetting.DISCONNECTED || access == AccessibilitySetting.UNCHECKED) {
            ArrowPreference(stringResource(R.string.refresh_state), onClick = model::refreshBackends)
        }
        if (access != AccessibilitySetting.UNSUPPORTED) {
            ArrowPreference(stringResource(R.string.settings_accessibility_action), onClick = {
                accessibilityError = try {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    false
                } catch (_: ActivityNotFoundException) {
                    true
                }
            })
        }
        if (accessibilityError) SupportingText(stringResource(R.string.accessibility_settings_error), Modifier.padding(horizontal = Spacing.card), error = true)
        if (state.accessibilityGrantMessage != null) SupportingText(
            messageText(state.accessibilityGrantMessage), Modifier.padding(horizontal = Spacing.card),
        )
        PreferenceRule(Modifier.padding(horizontal = Spacing.card))
        OverlayPermissionStatus(model.rootUiAllowed, overlayGranted, onOverlayPermission)
        if (!model.rootUiAllowed) {
            PreferenceRule(Modifier.padding(horizontal = Spacing.card))
            PermissionStateRow(R.string.root_authorization, R.string.settings_build_unsupported, R.string.settings_root_build_reason)
        }
    }
    PreferenceGroup(R.string.settings_input_status) {
        val selected = state.selectedBackend.takeIf { state.selectedBackendStatus?.available == true }
        BasicComponent(title = stringResource(R.string.root_current_backend), summary =
            selected?.let { backendLabel(it) } ?: stringResource(R.string.root_no_usable_backend),
            modifier = Modifier.settingsAnchor(SettingsEntry.INPUT_STATUS))
        val input = PlaybackPreparation.activeInput
        BasicComponent(title = stringResource(R.string.settings_input_activity), summary = when (input) {
            PlaybackInput.ROOT -> stringResource(R.string.settings_input_active, backendLabel("Root"), stringResource(sessionStatus(progress)))
            PlaybackInput.ACCESSIBILITY -> stringResource(R.string.settings_input_active, backendLabel("Accessibility"), stringResource(sessionStatus(progress)))
            null -> stringResource(R.string.settings_input_idle)
        })
    }
    if (model.rootUiAllowed) RootAuthorizationPreferences(state, model, idle)
    if (model.rootUiAllowed && state.backends.any { it.first == "Root" && it.second.available }) {
        var confirmGrant by remember { mutableStateOf(false) }
        val canGrant = idle && !state.enablingAccessibility && !state.testing && !state.checkingRoot
        ExpandablePreferences(R.string.settings_advanced) {
            ArrowPreference(stringResource(if (state.enablingAccessibility) R.string.enabling_accessibility_root else R.string.enable_accessibility_root),
                enabled = canGrant, onClick = { confirmGrant = true })
        }
        if (confirmGrant) ProductDialog(
            title = stringResource(R.string.enable_accessibility_root),
            onClose = { confirmGrant = false },
            confirm = stringResource(R.string.action_confirm),
            enabled = canGrant,
            onConfirm = {
                confirmGrant = false
                model.enableAccessibilityWithRoot()
            },
        ) { Text(stringResource(R.string.grant_input_explanation)) }
    }
}

@Composable
private fun PermissionStateRow(
    @StringRes title: Int, @StringRes status: Int, @StringRes reason: Int,
    problem: Boolean = false, modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = Spacing.card, vertical = Spacing.item)) {
        val inline = maxWidth >= 290.dp && LocalDensity.current.fontScale <= 1.15f
        val statusWidth = maxWidth * .42f
        val tint = if (problem) StudioTheme.colorScheme.error else StudioTheme.colorScheme.onSurfaceSecondary
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.fine)) {
            if (inline) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.item), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(title), Modifier.weight(1f), style = StudioTypography.titleMedium)
                    Text(stringResource(status), Modifier.widthIn(max = statusWidth),
                        style = StudioTypography.labelLarge, color = tint)
                }
            } else {
                Text(stringResource(title), style = StudioTypography.titleMedium)
                Text(stringResource(status), style = StudioTypography.labelLarge, color = tint)
            }
            SupportingText(stringResource(reason))
        }
    }
}

@Composable
private fun OverlayPermissionStatus(
    supported: Boolean, granted: Boolean, onPermission: () -> Unit, modifier: Modifier = Modifier,
) {
    PermissionStateRow(R.string.settings_overlay_permission_title, when {
        !supported -> R.string.settings_build_unsupported
        granted -> R.string.settings_permission_granted
        else -> R.string.settings_permission_required
    }, if (supported) R.string.settings_overlay_permission_reason else R.string.settings_overlay_build_reason,
        problem = supported && !granted, modifier = modifier)
    if (supported) ArrowPreference(stringResource(R.string.settings_overlay_permission_action), onClick = onPermission)
}

@Composable
private fun RootAuthorizationPreferences(state: AppUiState, model: AppViewModel, idle: Boolean) {
    val context = LocalContext.current
    val root by model.rootAuthorization.collectAsStateWithLifecycle()
    val session by model.rootSession.collectAsStateWithLifecycle()
    val canChange = idle && !state.checkingRoot
    PreferenceGroup(R.string.root_preferences) {
        BasicComponent(
            title = stringResource(R.string.root_environment),
            summary = stringResource(when (root.environment.suVisible) {
                true -> R.string.root_environment_visible
                false -> R.string.root_environment_not_found
                null -> R.string.root_state_unknown
            }),
        )
        BasicComponent(
            title = stringResource(R.string.root_manager),
            summary = root.environment.manager?.kind?.label ?: stringResource(R.string.root_manager_unknown),
        )
        BasicComponent(
            title = stringResource(R.string.root_authorization),
            summary = stringResource(if (root.checking) R.string.root_checking else when (root.authorization) {
                RootAuthorizationState.UNKNOWN -> R.string.root_state_unknown
                RootAuthorizationState.NOT_ROOTED -> R.string.root_environment_not_found
                RootAuthorizationState.NOT_AUTHORIZED -> R.string.root_state_not_authorized
                RootAuthorizationState.PREVIOUSLY_AUTHORIZED -> R.string.root_state_cached
                RootAuthorizationState.AUTHORIZED -> R.string.root_state_authorized
                RootAuthorizationState.DENIED -> R.string.root_state_denied
                RootAuthorizationState.REVOKED -> R.string.root_state_revoked
                RootAuthorizationState.MANAGER_UNAVAILABLE -> R.string.root_state_manager_unavailable
                RootAuthorizationState.RECHECK_REQUIRED -> R.string.root_state_recheck
                RootAuthorizationState.ERROR -> R.string.root_state_error
            }),
        )
        BasicComponent(
            title = stringResource(R.string.root_input_readiness),
            summary = stringResource(when (root.input) {
                RootInputReadiness.UNKNOWN -> R.string.root_input_pending
                RootInputReadiness.READY -> R.string.root_input_ready
                RootInputReadiness.UNAVAILABLE -> R.string.root_input_unavailable
            }),
        )
        BasicComponent(
            title = stringResource(R.string.root_session_status),
            summary = stringResource(when (session.phase) {
                RootSessionPhase.IDLE -> R.string.root_session_idle
                RootSessionPhase.PREPARING -> R.string.root_session_preparing
                RootSessionPhase.ACTIVE -> R.string.root_session_active
                RootSessionPhase.CLEANING -> R.string.root_session_cleaning
                RootSessionPhase.RECOVERY_REQUIRED -> R.string.root_session_recovery_required
                RootSessionPhase.RECOVERING -> R.string.root_session_recovering
            }),
        )
    }
    ExpandablePreferences(R.string.settings_diagnostics, tag = "studio/settings/root-diagnostics") {
        SelectionContainer { RootSessionDetails(session) }
    }
    PreferenceGroup {
        ArrowPreference(
            title = stringResource(R.string.root_detect_environment),
            enabled = canChange,
            onClick = model::detectRootEnvironment,
        )
        ArrowPreference(
            title = stringResource(R.string.root_request_authorization),
            modifier = Modifier.settingsAnchor(SettingsEntry.ROOT),
            enabled = canChange,
            onClick = model::checkRoot,
        )
        ArrowPreference(
            title = stringResource(R.string.root_recover_input),
            enabled = canChange && (session.phase == RootSessionPhase.IDLE || session.phase == RootSessionPhase.RECOVERY_REQUIRED),
            onClick = model::recoverRootInput,
        )
        val copyDiagnosticsLabel = stringResource(R.string.root_copy_diagnostics)
        ArrowPreference(
            title = copyDiagnosticsLabel,
            enabled = session.id != null || session.recoveryRequired,
            onClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                    ClipData.newPlainText(copyDiagnosticsLabel, model.rootDiagnosticReport()),
                )
            },
        )
        OverlayDropdownPreference(
            listOf(backendLabel("Root"), backendLabel("Accessibility")),
            if (state.preferredBackend == "Root") 0 else 1,
            stringResource(R.string.root_preferred_backend),
            onSelectedIndexChange = { model.selectBackend(if (it == 0) "Root" else "Accessibility") },
            enabled = canChange,
        )
    }
}

@Composable
private fun RootSessionDetails(session: RootSessionState) {
    Column(Modifier.fillMaxWidth()) {
        val none = stringResource(R.string.root_session_none)
        val unconfirmed = stringResource(R.string.root_session_unconfirmed)
        BasicComponent(title = stringResource(R.string.root_session_id), summary = session.id ?: none)
        val helperStatus = stringResource(when (session.phase) {
            RootSessionPhase.IDLE -> R.string.root_helper_inactive
            RootSessionPhase.PREPARING -> R.string.root_helper_starting
            RootSessionPhase.ACTIVE -> R.string.root_helper_connected
            RootSessionPhase.CLEANING -> R.string.root_helper_closing
            RootSessionPhase.RECOVERING -> R.string.root_helper_verifying
            RootSessionPhase.RECOVERY_REQUIRED -> if (session.recoveryResult == RootRecoveryResult.HELPER_ALIVE) {
                R.string.root_helper_observed_alive
            } else {
                R.string.root_session_unconfirmed
            }
        })
        BasicComponent(title = stringResource(R.string.root_session_helper), summary = session.helper?.let {
            stringResource(R.string.root_helper_status_pid, helperStatus, it.pid)
        } ?: helperStatus)
        val dispatcherStatus = session.dispatcherStatus ?: none
        BasicComponent(title = stringResource(R.string.root_session_dispatcher), summary = session.dispatcherId?.let {
            stringResource(R.string.root_dispatcher_status_id, dispatcherStatus, it)
        } ?: dispatcherStatus)
        BasicComponent(title = stringResource(R.string.root_session_lock), summary = stringResource(when (session.lockState) {
            RootPlaybackLockState.LOCK_FREE -> R.string.root_lock_free
            RootPlaybackLockState.LOCK_HELD -> R.string.root_lock_held
            RootPlaybackLockState.LOCK_STALE -> R.string.root_lock_stale
            RootPlaybackLockState.LOCK_RECOVERY_REQUIRED -> R.string.root_session_recovery_required
            RootPlaybackLockState.LOCK_RELEASE_UNCONFIRMED -> R.string.root_lock_release_unconfirmed
        }))
        BasicComponent(title = stringResource(R.string.root_session_touches),
            summary = session.activeTouchCount?.toString() ?: unconfirmed)
        BasicComponent(title = stringResource(R.string.root_session_cleanup), summary = stringResource(when (session.cleanup) {
            RootCleanup.ACKNOWLEDGED -> R.string.root_cleanup_acknowledged
            RootCleanup.OBSERVED_IDLE -> R.string.root_cleanup_observed_idle
            RootCleanup.REJECTED -> R.string.root_cleanup_rejected
            RootCleanup.NO_ACK -> R.string.root_cleanup_no_ack
            RootCleanup.JOURNAL_FAILURE -> R.string.root_cleanup_journal_failure
            null -> R.string.root_session_none
        }))
        session.terminationReason?.let { BasicComponent(title = stringResource(R.string.root_session_termination), summary = it) }
        session.lastFailureReason?.let { BasicComponent(title = stringResource(R.string.root_session_last_failure), summary = it) }
        BasicComponent(title = stringResource(R.string.root_session_recovery_result), summary = session.recoveryResult?.name ?: none)
        session.detail?.let { BasicComponent(title = stringResource(R.string.root_session_detail), summary = it) }
        if (session.recoveryAttempts > 0) BasicComponent(
            title = stringResource(R.string.root_session_recovery_attempts),
            summary = session.recoveryAttempts.toString(),
        )
    }
}

@Composable
internal fun AboutPreferences(state: AppUiState, model: AppViewModel) {
    val context = LocalContext.current
    val idle = settingsPlaybackIdle()
    val version = versionSummary()
    val rowInsets = PaddingValues(horizontal = Spacing.card, vertical = Spacing.item)
    var linkError by rememberSaveable { mutableStateOf(false) }
    var showLicense by rememberSaveable { mutableStateOf(false) }
    fun openProjectLink(url: String) {
        linkError = try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
            false
        } catch (_: ActivityNotFoundException) {
            true
        }
    }
    PreferenceGroup {
        BasicComponent(title = version, insideMargin = rowInsets)
        PreferenceRule(Modifier.padding(horizontal = Spacing.card))
        ArrowPreference(stringResource(R.string.studio_project_source), insideMargin = rowInsets, onClick = {
            openProjectLink("https://github.com/HuanHren/DeltaHarmonica")
        })
        PreferenceRule(Modifier.padding(horizontal = Spacing.card))
        ArrowPreference(stringResource(R.string.studio_project_license), summary = "Apache License 2.0",
            insideMargin = rowInsets, onClick = { showLicense = true })
        PreferenceRule(Modifier.padding(horizontal = Spacing.card))
        ArrowPreference(stringResource(R.string.studio_miuix_license), summary = "Apache 2.0", insideMargin = rowInsets, onClick = {
            openProjectLink("https://github.com/compose-miuix-ui/miuix/blob/main/LICENSE")
        })
        if (linkError) SupportingText(stringResource(R.string.studio_no_browser),
            Modifier.padding(horizontal = Spacing.card).padding(bottom = Spacing.item), error = true)
    }
    ProductSheet(stringResource(R.string.studio_project_license), { showLicense = false }, show = showLicense) {
        val documents = remember(context) {
            listOf("NOTICE", "LICENSE").joinToString("\n\n") { file ->
                context.assets.open("DeltaHarmonica/$file").bufferedReader().use { it.readText().trim() }
            }
        }
        SelectionContainer {
            Text(documents, modifier = Modifier.fillMaxWidth().heightIn(max = rememberViewportHeightDp() * 0.65f)
                .verticalScroll(rememberScrollState()), style = StudioTypography.bodyMedium)
        }
    }
    val backend = stringResource(R.string.input_diagnostics_backend, selectedBackendLabel(state, model.rootUiAllowed))
    ExpandablePreferences(R.string.settings_diagnostics, backend, entry = SettingsEntry.DIAGNOSTICS) {
        val statuses = settingsBackends(state, model.rootUiAllowed).map { (name, status) ->
            backendLabel(name) to backendSummary(name, status)
        }
        val copyLabel = stringResource(R.string.input_diagnostics_copy)
        val copied = stringResource(R.string.input_diagnostics_copied)
        val feedback = LocalStudioFeedback.current
        val diagnosticsTitle = stringResource(R.string.settings_diagnostics)
        SelectionContainer {
            Column(Modifier.fillMaxWidth()) {
                statuses.forEach { (label, summary) ->
                    BasicComponent(title = label, summary = summary, insideMargin = rowInsets)
                }
            }
        }
        FlowRow(Modifier.padding(horizontal = Spacing.fine).padding(bottom = Spacing.fine)) {
            if (model.rootUiAllowed) TextAction(model::checkRoot, enabled = idle && !state.checkingRoot) {
                Text(stringResource(if (state.checkingRoot) R.string.root_checking else R.string.root_check))
            }
            TextAction(model::refreshBackends) { Text(stringResource(R.string.refresh_state)) }
            TextAction(modifier = Modifier.testTag("studio/settings/diagnostics/copy"), onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return@TextAction
                val report = buildString {
                    appendLine(version)
                    appendLine(diagnosticsTitle)
                    appendLine(backend)
                    statuses.forEach { (label, summary) ->
                        appendLine()
                        appendLine(label)
                        appendLine(summary)
                    }
                }.trimEnd()
                clipboard.setPrimaryClip(ClipData.newPlainText(diagnosticsTitle, report))
                if (Build.VERSION.SDK_INT < 33) {
                    feedback?.show(copied)
                }
            }) { Text(copyLabel) }
        }
    }
}

@Composable
internal fun AppearancePreferences(preferences: PlayerPreferences?) {
    val context = LocalContext.current
    val appearance = LocalAppearance.current
    var launcherError by rememberSaveable { mutableStateOf(false) }
    fun update(change: StudioAppearance.() -> StudioAppearance) { preferences?.updateAppearance(change) }
    ThemePreviews(appearance.theme) { preferences?.setTheme(it) }
    PreferenceGroup {
        StudioDropdown(ThemeMode.entries, appearance.theme, { stringResource(it.labelRes()) }, SettingsEntry.THEME,
            leading = { ThemeSwatch(it) }) {
            preferences?.setTheme(it)
        }
        StudioDropdown(StudioLanguage.entries, appearance.language, { stringResource(it.labelRes()) }, SettingsEntry.LANGUAGE) { value ->
            update { copy(language = value) }
            context.setStudioLocale(value)
            if (Build.VERSION.SDK_INT < 33) (context as? Activity)?.recreate()
        }
    }
    PreferenceGroup(R.string.studio_workspace_look) {
        StudioDropdown(HomeLayout.entries, appearance.layout, { stringResource(it.labelRes()) }, SettingsEntry.HOME_LAYOUT) {
            update { copy(layout = it) }
        }
        StudioDropdown(LauncherStyle.entries, appearance.launcher, { stringResource(it.labelRes()) }, SettingsEntry.LAUNCHER) { value ->
            if (value != appearance.launcher) {
                if (runCatching { context.setLauncherStyle(value) }.isSuccess) update { copy(launcher = value) }
                else launcherError = true
            }
        }
        if (launcherError) SupportingText(stringResource(R.string.icon_update_error), error = true)
    }
    PreferenceGroup(R.string.dynamic_color) {
        SeedPicker(appearance.seed, Modifier.settingsAnchor(SettingsEntry.DYNAMIC_COLOR)) { seed -> update { copy(seed = seed) } }
    }
    PreferenceGroup(R.string.visual_effects) {
        val view = LocalView.current
        // Preview only when enabling. The current theme still reflects the old value.
        CompositionLocalProvider(LocalHapticFeedback provides SilentHaptics) {
            SwitchPreference(appearance.haptics, { enabled ->
                update { copy(haptics = enabled) }
                if (enabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }, stringResource(R.string.haptics), modifier = Modifier.settingsAnchor(SettingsEntry.HAPTICS),
                summary = stringResource(R.string.haptics_detail), enabled = preferences != null)
        }
        StudioSwitchPreference(appearance.blur, { update { copy(blur = it) } }, stringResource(R.string.blur_live),
            modifier = Modifier.settingsAnchor(SettingsEntry.BLUR), summary = stringResource(R.string.blur_scope))
        StudioSwitchPreference(appearance.glass, { update { copy(glass = it) } }, stringResource(R.string.glass_effect),
            modifier = Modifier.settingsAnchor(SettingsEntry.GLASS), summary = stringResource(R.string.glass_scope))
        StudioSwitchPreference(appearance.reducedEffects, { update { copy(reducedEffects = it) } }, stringResource(R.string.reduced_effects),
            modifier = Modifier.settingsAnchor(SettingsEntry.ANIMATION))
        if (Build.VERSION.SDK_INT < 33) SupportingText(stringResource(R.string.visual_fallback), Modifier.padding(horizontal = Spacing.card))
    }
    PreferenceGroup(R.string.navigation_layout) {
        OverlayDropdownPreference(
            listOf(stringResource(R.string.settings_navigation_docked), stringResource(R.string.settings_navigation_floating)),
            appearance.navigationStyle.ordinal, stringResource(R.string.settings_navigation_style),
            modifier = Modifier.settingsAnchor(SettingsEntry.NAVIGATION),
            onSelectedIndexChange = { index -> update { copy(navigationStyle = NavigationStyle.entries[index]) } },
        )
        StudioSwitchPreference(appearance.showLabels, { update { copy(showLabels = it) } }, stringResource(R.string.show_labels),
            modifier = Modifier.settingsAnchor(SettingsEntry.NAV_LABELS))
        StudioSwitchPreference(appearance.hideOnScroll, { update { copy(hideOnScroll = it) } }, stringResource(R.string.hide_nav_scroll),
            modifier = Modifier.settingsAnchor(SettingsEntry.NAV_SCROLL))
        StudioSwitchPreference(appearance.predictiveBack, { update { copy(predictiveBack = it) } },
            stringResource(R.string.predictive_back), summary = stringResource(R.string.predictive_detail),
            modifier = Modifier.settingsAnchor(SettingsEntry.BACK_GESTURE), enabled = Build.VERSION.SDK_INT >= 34)
    }
    PreferenceGroup(R.string.interface_scale) {
        Column(Modifier.padding(horizontal = Spacing.card), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(stringResource(R.string.scale_label, (appearance.scale * 100).roundToInt()), style = StudioTypography.titleMedium)
            SupportingText(stringResource(R.string.scale_detail))
            Slider(appearance.scale, { value -> update { resize(value) } }, Modifier.fillMaxWidth()
                .heightIn(min = Spacing.touchTarget).settingsAnchor(SettingsEntry.SCALE), valueRange = .8f..1.1f)
            TextAction({ update { resize(1f) } }) { Text(stringResource(R.string.reset_scale)) }
        }
    }
}

@Composable
private fun ExpandablePreferences(
    @StringRes title: Int,
    summary: String? = null,
    tag: String? = null,
    entry: SettingsEntry? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val state = stringResource(if (expanded) R.string.settings_expanded else R.string.settings_collapsed)
    val action = stringResource(if (expanded) R.string.diagnostics_collapse else R.string.diagnostics_expand)
    val animate = !LocalAppearance.current.reducedEffects && ValueAnimator.areAnimatorsEnabled()
    val anchor = when {
        entry != null -> Modifier.settingsAnchor(entry)
        tag != null -> Modifier.testTag(tag)
        else -> Modifier
    }
    PreferenceGroup {
        BasicComponent(
            title = stringResource(title),
            summary = summary,
            onClick = { expanded = !expanded },
            onClickLabel = action,
            role = Role.Button,
            insideMargin = PaddingValues(horizontal = Spacing.card, vertical = Spacing.item),
            modifier = anchor.heightIn(min = Spacing.touchTarget).semantics { stateDescription = state },
            endActions = {
                ProductGlyph(ProductIcon.Chevron, StudioTheme.colorScheme.onSurfaceSecondary,
                    Modifier.size(20.dp).rotate(if (expanded) -90f else 90f))
            },
        )
        AnimatedVisibility(
            expanded,
            enter = if (animate) expandVertically(tween(MusicMotion.navigation), expandFrom = Alignment.Top) +
                fadeIn(tween(MusicMotion.feedback)) else EnterTransition.None,
            exit = if (animate) shrinkVertically(tween(MusicMotion.navigation), shrinkTowards = Alignment.Top) +
                fadeOut(tween(MusicMotion.feedback)) else ExitTransition.None,
        ) {
            Column(Modifier.fillMaxWidth()) {
                PreferenceRule(Modifier.padding(horizontal = Spacing.card))
                content()
            }
        }
    }
}

@Composable
private fun settingsPlaybackIdle(): Boolean {
    val progress by rememberControlsProgress()
    return playbackControls(progress, PlaybackPreparation.activeRunner != null, PlaybackPreparation.cancelPendingStart != null).canStart
}

private fun settingsBackends(state: AppUiState, rootAllowed: Boolean): List<Pair<String, BackendStatus>> =
    state.backends.filter { (name, status) ->
        status.availability != BackendAvailability.NOT_IMPLEMENTED && (name != "Root" || rootAllowed)
    }

@Composable
internal fun selectedBackendLabel(state: AppUiState, rootAllowed: Boolean): String {
    val backend = settingsBackends(state, rootAllowed).firstOrNull { it.first == state.selectedBackend }?.first
    return if (backend == null) stringResource(R.string.settings_no_backend) else backendLabel(backend)
}

@Composable
internal fun backendLabel(name: String): String =
    if (name == "Accessibility") stringResource(R.string.settings_backend_accessibility) else name

@Composable
internal fun backendSummary(name: String, status: BackendStatus): String {
    if (status.code != null) return musicBackendStatus(status)
    return stringResource(when {
        status.available && name == "Root" -> R.string.engine_root_enabled
        status.available && name == "Accessibility" -> R.string.engine_accessibility_ready
        status.available -> R.string.engine_ready
        status.availability == BackendAvailability.NOT_IMPLEMENTED -> R.string.engine_not_implemented
        status.availability == BackendAvailability.NOT_ENABLED -> R.string.engine_disabled
        else -> R.string.engine_checking
    })
}

@Composable
private fun <T> StudioDropdown(items: List<T>, value: T, label: @Composable (T) -> String, entry: SettingsEntry,
                               enabled: Boolean = true, leading: (@Composable (T) -> Unit)? = null,
                               onChange: (T) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val heading = stringResource(entry.title)
    ArrowPreference(title = heading, summary = label(value), modifier = Modifier.settingsAnchor(entry).heightIn(min = Spacing.touchTarget),
        enabled = enabled, onClick = { picking = true })
    ProductSheet(heading, { picking = false }, show = picking) {
        val maxListHeight = (rememberViewportHeightDp() * 0.56f).coerceIn(160.dp, 320.dp)
        Column(Modifier.heightIn(max = maxListHeight).verticalScroll(rememberScrollState()).selectableGroup()) {
            items.forEachIndexed { index, item ->
                val preview: (@Composable () -> Unit)? = if (leading == null) null else { { leading(item) } }
                ArrowPreference(title = label(item), modifier = Modifier.testTag("${entry.anchor}/option/$index").semantics {
                    this.selected = item == value
                }.heightIn(min = Spacing.touchTarget), enabled = picking, startAction = preview,
                    onClick = {
                        if (!picking) return@ArrowPreference
                        picking = false
                        onChange(item)
                    })
            }
        }
    }
}

@Composable
private fun ThemePreviews(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val colors = StudioTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val modes = listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK)
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        modes.forEach { mode ->
            val active = mode == selected
            val title = stringResource(when (mode) {
                ThemeMode.LIGHT -> R.string.settings_theme_light
                ThemeMode.DARK -> R.string.settings_theme_dark
                else -> R.string.settings_theme_system
            })
            Column(Modifier.weight(1f).clip(shape).background(colors.surface)
                .border(if (active) 2.dp else 1.dp, if (active) colors.primary else colors.outline.copy(alpha = .3f), shape)
                .selectable(active, role = Role.RadioButton, onClick = { onSelect(mode) })
                .testTag("studio/theme-preview/${mode.name}").padding(horizontal = 4.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                ThemeSwatch(mode, Modifier.widthIn(max = 72.dp).fillMaxWidth().height(40.dp))
                Text(title, color = if (active) colors.primary else colors.onSurface,
                    style = StudioTypography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

@Composable
private fun ThemeSwatch(mode: ThemeMode, modifier: Modifier = Modifier.size(52.dp, 34.dp)) {
    val palette = appearanceThemeController(LocalAppearance.current, mode).currentColors()
    val canvas = palette.background
    val surface = palette.surface
    val accent = palette.primary
    val ink = palette.onSurfaceSecondary
    val shape = RoundedCornerShape(8.dp)
    Column(modifier.clip(shape).background(canvas)
        .border(1.dp, ink.copy(alpha = .28f), shape).padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(surface).padding(3.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(8.dp).background(accent, RoundedCornerShape(3.dp)))
            Box(Modifier.width(14.dp).height(2.dp).background(ink, ShapeTokens.pill))
        }
        Box(Modifier.width(24.dp).height(2.dp).background(accent, ShapeTokens.pill))
    }
}
@Composable
internal fun PreferenceGroup(@StringRes title: Int? = null, body: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        if (title != null) SectionTitle(stringResource(title))
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp),
            colors = CardDefaults.defaultColors(color = StudioTheme.colorScheme.surface), content = body)
    }
}

@Composable
private fun SeedPicker(seed: StudioSeed?, modifier: Modifier = Modifier, onSelect: (StudioSeed?) -> Unit) {
    val colors = listOf(null) + StudioSeed.entries
    val automatic = stringResource(R.string.automatic_color)
    Column(modifier.padding(horizontal = Spacing.card), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        SupportingText(stringResource(R.string.current_color, seed?.title ?: automatic))
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            colors.forEach { value ->
                val active = value == seed
                val label = value?.title ?: automatic
                val palette = StudioTheme.colorScheme
                Box(Modifier.size(Spacing.touchTarget).testTag("studio/seed/${value?.name ?: "AUTO"}")
                    .clip(ShapeTokens.pill).selectable(active, role = Role.RadioButton, onClick = { onSelect(value) })
                    .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(31.dp).background(value?.let { Color(it.hex) } ?: palette.primaryContainer, ShapeTokens.pill)
                        .border(if (active) 3.dp else 1.dp, if (active) palette.onSurface else palette.surface, ShapeTokens.pill))
                }
            }
        }
    }
}
