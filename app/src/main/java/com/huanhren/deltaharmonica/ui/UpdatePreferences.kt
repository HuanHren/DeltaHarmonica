package com.huanhren.deltaharmonica.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.ui.theme.LocalAppearance
import com.huanhren.deltaharmonica.ui.theme.PrimaryButton
import com.huanhren.deltaharmonica.ui.theme.Spacing
import com.huanhren.deltaharmonica.ui.theme.SupportingText
import com.huanhren.deltaharmonica.update.InstallerLaunch
import com.huanhren.deltaharmonica.update.ReleaseUpdateController
import com.huanhren.deltaharmonica.update.UpdateCheck
import com.huanhren.deltaharmonica.update.UpdateDownload
import com.huanhren.deltaharmonica.update.UpdateProblem
import com.huanhren.deltaharmonica.update.openVerifiedInstaller
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import com.huanhren.deltaharmonica.ui.theme.StudioSwitchPreference
import java.text.DateFormat
import java.util.Date

@Composable
internal fun UpdatePreferences(activity: Activity, updates: ReleaseUpdateController) {
    val rowInsets = PaddingValues(horizontal = Spacing.card, vertical = Spacing.item)
    if (!updates.enabled) {
        PreferenceGroup {
            BasicComponent(
                title = versionSummary(),
                summary = stringResource(R.string.update_disabled_build),
                insideMargin = rowInsets,
            )
        }
        return
    }
    val settings by updates.settings.collectAsStateWithLifecycle()
    val settingsError by updates.settingsError.collectAsStateWithLifecycle()
    val check by updates.check.collectAsStateWithLifecycle()
    val download by updates.download.collectAsStateWithLifecycle()
    val busy = check is UpdateCheck.Checking || download is UpdateDownload.InProgress
    val animate = !LocalAppearance.current.reducedEffects && ValueAnimator.areAnimatorsEnabled()
    val checkMessage = when (val result = check) {
        UpdateCheck.Idle, is UpdateCheck.Available -> null
        UpdateCheck.Checking -> R.string.update_checking
        UpdateCheck.Current -> R.string.update_current
        UpdateCheck.NoRelease -> R.string.update_no_release
        is UpdateCheck.Failed -> result.reason.updateMessage()
    }

    PreferenceGroup {
        BasicComponent(
            title = versionSummary(),
            summary = stringResource(R.string.update_stable_channel),
            insideMargin = rowInsets,
        )
        PreferenceRule(Modifier.padding(horizontal = Spacing.card))
        StudioSwitchPreference(
            checked = settings?.automatic ?: true,
            onCheckedChange = updates::setAutomatic,
            title = stringResource(R.string.update_automatic),
            summary = stringResource(R.string.update_automatic_summary),
            enabled = settings != null,
            modifier = Modifier.settingsAnchor(SettingsEntry.AUTO_UPDATE),
            insideMargin = rowInsets,
        )
        PreferenceRule(Modifier.padding(horizontal = Spacing.card))
        val lastChecked = settings?.lastCheckedAtMs?.let { updateDate(it) }
            ?: stringResource(R.string.update_never_checked)
        ArrowPreference(
            title = stringResource(R.string.update_check),
            summary = stringResource(R.string.update_last_checked, lastChecked),
            enabled = !busy,
            modifier = Modifier.settingsAnchor(SettingsEntry.CHECK_UPDATE),
            insideMargin = rowInsets,
            onClick = updates::checkManually,
        )
        if (checkMessage != null || settingsError) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.card).padding(bottom = Spacing.card)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                if (checkMessage != null) SupportingText(
                    stringResource(checkMessage),
                    error = check is UpdateCheck.Failed,
                )
                if (check is UpdateCheck.Checking && animate) LinearProgressIndicator()
                if (settingsError) SupportingText(stringResource(R.string.update_storage), error = true)
            }
        }
    }

    val release = (check as? UpdateCheck.Available)?.release ?: return
    val size = Formatter.formatShortFileSize(activity, release.asset.size)
    var launchResult by remember(release.tag) { mutableStateOf<InstallerLaunch?>(null) }
    PreferenceGroup {
        BasicComponent(
            title = stringResource(R.string.update_latest, release.tag),
            summary = stringResource(R.string.update_release_details, updateDate(release.published.toEpochMilli()), size),
            insideMargin = rowInsets,
        )
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.card).padding(bottom = Spacing.card),
            verticalArrangement = Arrangement.spacedBy(Spacing.item),
        ) {
            if (release.notes.isNotBlank()) SelectionContainer { SupportingText(release.notes) }
            when (val activityState = download) {
                UpdateDownload.Idle, is UpdateDownload.Failed -> {
                    if (activityState is UpdateDownload.Failed) {
                        SupportingText(stringResource(activityState.reason.updateMessage()), error = true)
                    }
                    val label = if (activityState is UpdateDownload.Failed) R.string.update_retry_download else R.string.update_download
                    PrimaryButton(stringResource(label), updates::download, Modifier.testTag("updates/download"))
                }
                is UpdateDownload.InProgress -> {
                    val verifying = activityState.bytes >= release.asset.size
                    val fraction = (activityState.bytes.toDouble() / release.asset.size).coerceIn(0.0, 1.0)
                    val percent = (fraction * 100).toInt().coerceAtMost(99)
                    SupportingText(if (verifying) stringResource(R.string.update_verifying)
                        else stringResource(R.string.update_downloading, percent))
                    if (verifying && animate) LinearProgressIndicator()
                    else LinearProgressIndicator(progress = { fraction.toFloat() })
                }
                is UpdateDownload.Ready -> {
                    if (launchResult == InstallerLaunch.FAILED && !activityState.file.isFile) {
                        SupportingText(stringResource(R.string.update_apk_missing), error = true)
                        PrimaryButton(stringResource(R.string.update_retry_download), {
                            launchResult = null
                            updates.download()
                        }, Modifier.testTag("updates/download"))
                    } else {
                        SupportingText(stringResource(R.string.update_verified))
                        val installLabel = if (launchResult == InstallerLaunch.FAILED) R.string.update_retry_install else R.string.update_install
                        PrimaryButton(stringResource(installLabel), {
                            launchResult = openVerifiedInstaller(activity, activityState.file)
                        }, Modifier.testTag("updates/install"))
                        when (launchResult) {
                            InstallerLaunch.PERMISSION_SETTINGS -> SupportingText(stringResource(R.string.update_allow_return))
                            InstallerLaunch.FAILED -> SupportingText(stringResource(R.string.update_install_error), error = true)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun updateDate(time: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(time, locale) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(time))
    }
}

private fun UpdateProblem.updateMessage() = when (this) {
    UpdateProblem.NETWORK -> R.string.update_network
    UpdateProblem.ACCESS_DENIED -> R.string.update_access
    UpdateProblem.RATE_LIMIT -> R.string.update_rate_limit
    UpdateProblem.UNAVAILABLE -> R.string.update_unavailable
    UpdateProblem.RELEASE_METADATA -> R.string.update_metadata
    UpdateProblem.APK_SIZE -> R.string.update_bad_size
    UpdateProblem.APK_DIGEST -> R.string.update_bad_digest
    UpdateProblem.APK_INVALID -> R.string.update_bad_apk
    UpdateProblem.APK_PACKAGE -> R.string.update_bad_package
    UpdateProblem.APK_SIGNATURE -> R.string.update_bad_signature
    UpdateProblem.APK_VERSION -> R.string.update_bad_version
    UpdateProblem.STORAGE -> R.string.update_storage
}
