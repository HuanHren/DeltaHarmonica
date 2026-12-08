package com.huanhren.deltaharmonica.ui

import androidx.annotation.StringRes
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.input.BackendAvailability

internal enum class AccessibilitySetting(
    @StringRes val status: Int,
    @StringRes val reason: Int,
    val problem: Boolean = false,
) {
    UNSUPPORTED(R.string.settings_build_unsupported, R.string.settings_accessibility_build_reason),
    DISABLED(R.string.settings_permission_required, R.string.settings_accessibility_permission_reason, true),
    CONNECTED(R.string.settings_permission_granted, R.string.settings_accessibility_connected),
    DISCONNECTED(R.string.settings_permission_disconnected, R.string.settings_accessibility_reconnect_reason, true),
    UNCHECKED(R.string.settings_permission_unchecked, R.string.settings_accessibility_unknown),
}

internal fun accessibilitySetting(supported: Boolean, availability: BackendAvailability?): AccessibilitySetting =
    if (!supported || availability == BackendAvailability.NOT_IMPLEMENTED) AccessibilitySetting.UNSUPPORTED
    else when (availability) {
        BackendAvailability.AVAILABLE -> AccessibilitySetting.CONNECTED
        BackendAvailability.NOT_ENABLED -> AccessibilitySetting.DISABLED
        BackendAvailability.NOT_CONNECTED -> AccessibilitySetting.DISCONNECTED
        else -> AccessibilitySetting.UNCHECKED
    }

internal fun AppUiState.accessibilityAvailability(): BackendAvailability? =
    backends.firstOrNull { it.first == "Accessibility" }?.second?.availability
