package com.huanhren.deltaharmonica.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.data.ImportDetail
import com.huanhren.deltaharmonica.data.ImportPhase
import com.huanhren.deltaharmonica.data.ImportUiState
import com.huanhren.deltaharmonica.midi.MonophonyPolicy
import com.huanhren.deltaharmonica.model.InstrumentLayout
import com.huanhren.deltaharmonica.playback.PlaybackPreparation
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
fun ImportScreen(
    activity: Activity,
    layout: InstrumentLayout?,
    model: AppViewModel,
    onBack: () -> Unit,
    onPlayer: () -> Unit,
    onLibrary: () -> Unit,
) {
    val workspace = model.midiWorkspace
    val importState by model.imports.state.collectAsStateWithLifecycle()
    val busy by model.libraryBusy.collectAsStateWithLifecycle()
    val progress by rememberControlsProgress()
    val allowed = !busy && !importState.active && playbackControls(
        progress,
        PlaybackPreparation.activeRunner != null,
        PlaybackPreparation.cancelPendingStart != null,
    ).canStart
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importDocument(uri)
    }
    var recoveryAccepted by rememberSaveable(workspace.candidateToken) { mutableStateOf(false) }
    var tracksOpen by rememberSaveable(workspace.candidateToken) { mutableStateOf(false) }
    val midi = workspace.parsed
    val chooseFile = { picker.launch(arrayOf("*/*")) }
    val wide = rememberViewportWidthDp() >= 620.dp
    val windowHeight = rememberViewportHeightDp()

    Page(
        title = stringResource(R.string.import_title),
        maxContentWidth = 880.dp,
        onBack = onBack,
    ) {
        if (importState.phase != ImportPhase.IDLE) {
            ImportStatusPanel(
                state = importState,
                onCancel = { model.imports.cancel() },
                onPlayer = onPlayer,
                onLibrary = onLibrary,
            )
        }
        ProductCard {
            SupportingText(stringResource(R.string.import_supported_formats))
            if (midi == null && !importState.active && !importState.committed) {
                if (importState.phase == ImportPhase.IDLE) {
                    SupportingText(stringResource(R.string.import_from_file_detail))
                }
                PrimaryButton(
                    stringResource(R.string.import_choose_document),
                    chooseFile,
                    Modifier.testTag("import/pick"),
                    enabled = allowed,
                )
            } else {
                SecondaryAction(chooseFile, Modifier.testTag("import/pick"), enabled = allowed) {
                    Text(stringResource(R.string.import_choose_document))
                }
            }
        }
        if (midi != null) {
            val policies = MonophonyPolicy.entries.associateWith {
                stringResource(
                    when (it) {
                        MonophonyPolicy.HIGHEST_NOTE -> R.string.import_highest
                        MonophonyPolicy.LOWEST_NOTE -> R.string.import_lowest
                        MonophonyPolicy.LONGEST_NOTE -> R.string.import_longest
                        MonophonyPolicy.TRACK_SELECTION -> R.string.import_track_policy
                    },
                )
            }
            val trackIndex = workspace.candidateTrack
            val trackSection: @Composable ColumnScope.() -> Unit = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.item),
                ) {
                    MusicArtwork(workspace.candidateHash ?: workspace.candidateName, Modifier.size(56.dp), 12.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            libraryDisplayTitle(workspace.candidateName, workspace.candidateName),
                            style = StudioTypography.headlineMedium,
                        )
                        val trackCount = pluralStringResource(R.plurals.import_track_count, midi.tracks.size, midi.tracks.size)
                        Text(
                            stringResource(R.string.import_editor_meta, trackCount, musicDuration(midi.durationMs)),
                            style = StudioTypography.value,
                            color = StudioTheme.colorScheme.onSurfaceSecondary,
                        )
                    }
                }
                midi.warnings.take(10).forEach { SupportingText(musicDiagnostic(it), error = true) }
                ArrowPreference(
                    title = stringResource(R.string.import_select_track),
                    summary = midi.tracks.getOrNull(trackIndex)?.let { trackTitle(trackIndex, it) },
                    modifier = Modifier.testTag("import/tracks").heightIn(min = Spacing.touchTarget),
                    insideMargin = PaddingValues(vertical = Spacing.small),
                    enabled = allowed,
                    onClick = { tracksOpen = true },
                )
            }
            val conversionSection: @Composable ColumnScope.() -> Unit = {
                OctaveSwitch(model, allowed)
                Text(stringResource(R.string.import_monophony), style = StudioTheme.typography.titleMedium)
                Choices(
                    MonophonyPolicy.entries,
                    workspace.candidatePolicy,
                    { policies.getValue(it) },
                    { workspace.candidatePolicy = it },
                    enabled = allowed,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    SectionTitle(stringResource(R.string.import_transpose_label))
                    Spacer(Modifier.weight(1f))
                    if (workspace.candidateTranspose != 0) {
                        TextAction(
                            onClick = { workspace.candidateTranspose = 0 },
                            enabled = allowed,
                        ) { Text(stringResource(R.string.import_reset_transpose)) }
                    }
                }
                QuantityControl(
                    stringResource(R.string.import_transpose_label),
                    stringResource(R.string.import_transpose, workspace.candidateTranspose),
                    allowed && workspace.candidateTranspose > -24,
                    allowed && workspace.candidateTranspose < 24,
                    { workspace.candidateTranspose-- },
                    { workspace.candidateTranspose++ },
                )
                if (midi.requiresConfirmation) {
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = Spacing.touchTarget)
                            .clip(RoundedCornerShape(10.dp))
                            .toggleable(
                                value = recoveryAccepted,
                                enabled = allowed,
                                role = Role.Checkbox,
                                onValueChange = { recoveryAccepted = it },
                            )
                            .padding(vertical = Spacing.fine),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    ) {
                        Checkbox(
                            ToggleableState(recoveryAccepted),
                            null,
                            enabled = allowed,
                        )
                        SupportingText(stringResource(R.string.import_recovery_accept), Modifier.weight(1f))
                    }
                }
                PrimaryButton(
                    stringResource(R.string.import_convert_save),
                    { model.convertMidi(layout) },
                    Modifier.fillMaxWidth(),
                    enabled = allowed && (!midi.requiresConfirmation || recoveryAccepted),
                )
            }

            if (wide) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.item),
                    verticalAlignment = Alignment.Top,
                ) {
                    ProductCard(Modifier.weight(1f), content = trackSection)
                    ProductCard(Modifier.weight(1.1f), content = conversionSection)
                }
            } else {
                ProductCard(content = trackSection)
                ProductCard(content = conversionSection)
            }

            val trackListMaxHeight = (windowHeight * 0.45f).coerceIn(132.dp, 260.dp)
            ProductCustomDialog(
                title = stringResource(R.string.import_select_track),
                onClose = { tracksOpen = false },
                show = tracksOpen,
            ) {
                LazyColumn(
                    Modifier.weight(1f, fill = false)
                        .heightIn(max = trackListMaxHeight)
                        .testTag("import/track-options"),
                ) {
                    itemsIndexed(midi.tracks) { index, track ->
                        TextAction(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = tracksOpen && track.notes.isNotEmpty(),
                            onClick = {
                                if (!tracksOpen) return@TextAction
                                workspace.candidateTrack = index
                                tracksOpen = false
                            },
                        ) {
                            val noteCount = pluralStringResource(R.plurals.music_note_count, track.notes.size, track.notes.size)
                            val label = stringResource(R.string.import_track_note_count, trackTitle(index, track), noteCount)
                            Text(if (index == workspace.candidateTrack) stringResource(R.string.music_checked, label) else label)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    SecondaryAction(
                        onClick = { if (tracksOpen) tracksOpen = false },
                        enabled = tracksOpen,
                    ) { Text(stringResource(R.string.import_done)) }
                }
            }
        }
    }
}

@Composable
private fun trackTitle(index: Int, track: com.huanhren.deltaharmonica.midi.MidiTrackInfo): String =
    if (track.generatedName) stringResource(R.string.import_track, index + 1)
    else stringResource(R.string.import_named_track, index + 1, track.name)

@Composable
internal fun ImportStatusPanel(state: ImportUiState, onCancel: () -> Unit, onPlayer: () -> Unit, onLibrary: () -> Unit) {
    val title = when (state.phase) {
        ImportPhase.IDLE -> R.string.import_phase_idle
        ImportPhase.READING -> R.string.import_phase_reading
        ImportPhase.PREFLIGHT -> R.string.import_phase_checking
        ImportPhase.PARSING -> R.string.import_phase_parsing
        ImportPhase.CONVERTING -> R.string.import_phase_converting
        ImportPhase.VALIDATING -> R.string.import_phase_validating
        ImportPhase.SAVING -> R.string.import_phase_saving
        ImportPhase.COMMITTED -> if (state.active) R.string.import_phase_loading else R.string.import_phase_committed
        ImportPhase.READY -> R.string.import_select_track
        ImportPhase.CANCELLED -> if (state.committed) R.string.import_phase_saved else R.string.import_phase_cancelled
        ImportPhase.FAILED -> if (state.committed) R.string.import_phase_failed_saved else R.string.import_phase_failed
    }
    ProductCard(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        if (state.phase != ImportPhase.READY) SectionTitle(stringResource(title))
        SupportingText(importDetail(state), error = state.phase == ImportPhase.FAILED)
        if (state.active && studioMotionEnabled()) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (state.rejection != null) SupportingText(stringResource(R.string.import_other_active), error = true)
        if (state.active) {
            SecondaryAction(onClick = onCancel) { Text(stringResource(R.string.import_cancel)) }
        } else if (state.committed) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                if (state.phase == ImportPhase.COMMITTED) PrimaryButton(stringResource(R.string.import_open_player), onPlayer)
                SecondaryAction(onClick = onLibrary) { Text(stringResource(R.string.import_view_library)) }
            }
        }
    }
}

@Composable
private fun importDetail(state: ImportUiState): String {
    val detail = when (state.phase) {
        ImportPhase.READING -> R.string.import_detail_reading
        ImportPhase.PREFLIGHT -> R.string.import_detail_checking
        ImportPhase.PARSING -> if (state.detail == ImportDetail.JSON) R.string.import_detail_parsing_json else R.string.import_detail_parsing_midi
        ImportPhase.CONVERTING -> if (state.detail == ImportDetail.DFHS) R.string.score_dfhs_converting else R.string.import_detail_converting
        ImportPhase.SAVING -> R.string.import_detail_saving
        ImportPhase.COMMITTED -> when {
            state.active -> R.string.import_detail_loading
            state.detail == ImportDetail.CONVERTED -> R.string.import_detail_midi_saved
            else -> R.string.import_detail_json_saved
        }
        ImportPhase.READY -> if (state.detail == ImportDetail.RECOVERED) R.string.import_detail_recovered else R.string.import_detail_track_select
        ImportPhase.CANCELLED -> when {
            state.committed -> R.string.import_detail_cancelled_saved
            state.detail == ImportDetail.RECOVERY_PENDING -> R.string.import_detail_cancelled_recovery
            else -> R.string.import_detail_cancelled
        }
        ImportPhase.FAILED -> {
            val reason = state.error?.let { messageText(it) } ?: stringResource(R.string.music_unknown)
            return stringResource(if (state.committed) R.string.import_detail_failed_saved else R.string.import_detail_failed, reason)
        }
        ImportPhase.VALIDATING -> R.string.import_detail_checking
        ImportPhase.IDLE -> return ""
    }
    return stringResource(detail)
}

@Composable
internal fun QuantityControl(
    label: String,
    value: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
) {
    val decrease = stringResource(R.string.music_decrease, label)
    val increase = stringResource(R.string.music_increase, label)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SecondaryAction(
            onClick = onDecrease,
            modifier = Modifier.sizeIn(minWidth = Spacing.touchTarget, minHeight = Spacing.touchTarget)
                .semantics { contentDescription = decrease },
            enabled = canDecrease,
        ) {
            Text("−", style = StudioTypography.titleLarge)
        }
        Text(
            value,
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            style = StudioTypography.value,
            textAlign = TextAlign.Center,
        )
        SecondaryAction(
            onClick = onIncrease,
            modifier = Modifier.sizeIn(minWidth = Spacing.touchTarget, minHeight = Spacing.touchTarget)
                .semantics { contentDescription = increase },
            enabled = canIncrease,
        ) {
            Text("+", style = StudioTypography.titleLarge)
        }
    }
}
