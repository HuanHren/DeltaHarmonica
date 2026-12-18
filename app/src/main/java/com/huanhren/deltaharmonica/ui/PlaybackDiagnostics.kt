package com.huanhren.deltaharmonica.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.*

@Composable
internal fun PlaybackDiagnostics(model: AppViewModel, progress: PlaybackProgress, editable: Boolean) {
    val workspace = model.midiWorkspace
    val report = workspace.report ?: return
    val timings by model.playback.timingsFlow.collectAsStateWithLifecycle(initialValue = emptyMap())
    ProductCard {
        SectionTitle(stringResource(R.string.player_settings))
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = Spacing.touchTarget)
                .clip(RoundedCornerShape(10.dp))
                .toggleable(
                    value = !workspace.combinedMode,
                    enabled = editable,
                    role = Role.Checkbox,
                    onValueChange = { separate -> model.changePlan { combinedMode = !separate } },
                )
                .padding(vertical = Spacing.fine),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Checkbox(
                ToggleableState(!workspace.combinedMode),
                null,
                enabled = editable,
            )
            SupportingText(stringResource(R.string.player_separate))
        }
        if (workspace.combinedMode) {
            MillisecondControl(stringResource(R.string.player_control_lead), workspace.combinedLeadMs, 0L..70L, editable) {
                model.changePlan { combinedLeadMs = it }
            }
        }
        MillisecondControl(stringResource(R.string.player_min_touch), workspace.minimumTouchMs, 1L..500L, editable) {
            model.changePlan { minimumTouchMs = it }
        }
    }
    ProductCard {
        SectionTitle(stringResource(R.string.player_script_timing))
        SupportingText(progress.error?.let { messageText(it) } ?: progress.state, error = progress.phase == PlaybackStatus.FAILED)
        val provenance = report.script.provenance
        val unknown = stringResource(R.string.music_unknown)
        val count = provenance?.sourceNoteCount?.let { musicNumber(it) } ?: unknown
        val unmapped = provenance?.unmappedCount?.let { musicNumber(it) } ?: unknown
        SupportingText(stringResource(R.string.player_script_metadata, report.script.schemaVersion, count, unmapped))
        val compatibility = report.compatibility
        SupportingText(stringResource(compatibility.status.label()), error = compatibility.errors.isNotEmpty())
        if (compatibility.unmappedCount > 0) {
            SupportingText(androidx.compose.ui.res.pluralStringResource(R.plurals.score_unmapped, compatibility.unmappedCount, compatibility.unmappedCount), error = true)
        }
        val fatal = workspace.dryRun?.errors.orEmpty()
        val errors = compatibility.errors
        if (errors.isNotEmpty() || fatal.isNotEmpty()) {
            SectionTitle(stringResource(R.string.player_diagnostic_errors, errors.size + fatal.size))
        }
        DiagnosticRows(workspace.songId, errors.size + fatal.size) { i ->
            val message = if (i < errors.size) errors[i] else messageText(fatal[i - errors.size])
            SupportingText(musicDiagnostic(message), error = true)
        }
        val plannedWarnings = workspace.dryRun?.notices.orEmpty()
        val totalWarnings = report.warnings.size + plannedWarnings.size
        if (totalWarnings > 0) SectionTitle(stringResource(R.string.player_diagnostic_warnings, totalWarnings))
        DiagnosticRows(workspace.songId, totalWarnings) { i ->
            SupportingText(if (i < report.warnings.size) report.warnings[i] else messageText(plannedWarnings[i - report.warnings.size]))
        }
        workspace.dryRun?.let { plan ->
            SupportingText(stringResource(R.string.player_switch_counts, plan.regionSwitches, plan.semitoneSwitches, plan.extendedNotes))
            DiagnosticRows(workspace.songId, plan.events.size) { i ->
                val event = plan.events[i]
                SupportingText(
                    stringResource(
                        R.string.player_event_line,
                        event.sourceIndex + 1,
                        event.event.noteKeyId,
                        event.event.startTimeMs,
                        event.predictedStartMs,
                        event.predictedEndMs,
                    ),
                )
                timings[event.sourceIndex]?.let { actual ->
                    SupportingText(
                        stringResource(
                            R.string.player_event_actual,
                            actual.dispatchMs,
                            actual.callbackMs?.let { musicNumber(it) } ?: "—",
                            actual.result,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun MillisecondControl(title: String, value: Long, limits: LongRange, enabled: Boolean, onChange: (Long) -> Unit) {
    QuantityControl(
        title,
        stringResource(R.string.player_ms_control, title, value),
        enabled && value > limits.first,
        enabled && value < limits.last,
        { onChange((value - 10).coerceIn(limits)) },
        { onChange((value + 10).coerceIn(limits)) },
    )
}

internal class DiagnosticPage(size: Int, requested: Int) {
    private val pageSize = 50
    val last = (size - 1).coerceAtLeast(0) / pageSize
    val index = requested.coerceIn(0, last)
    private val start = index * pageSize
    val indices = start until start + minOf(pageSize, size - start)
}

@Composable
private fun DiagnosticRows(song: String?, count: Int, row: @Composable (Int) -> Unit) {
    var requested by rememberSaveable(song, count) { mutableIntStateOf(0) }
    val page = DiagnosticPage(count, requested)
    if (page.last > 0) {
        FlowRow(verticalArrangement = Arrangement.Center, horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()) {
            TextAction({ requested = page.index - 1 }, enabled = page.index > 0) {
                Text(stringResource(R.string.player_prev_page))
            }
            Text(stringResource(R.string.player_page_count, page.index + 1, page.last + 1),
                Modifier.align(Alignment.CenterVertically), style = StudioTypography.value)
            TextAction({ requested = page.index + 1 }, enabled = page.index < page.last) {
                Text(stringResource(R.string.player_next_page))
            }
        }
    }
    for (index in page.indices) row(index)
}
