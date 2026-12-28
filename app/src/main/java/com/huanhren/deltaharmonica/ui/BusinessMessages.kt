package com.huanhren.deltaharmonica.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.message.AppMessage
import com.huanhren.deltaharmonica.message.MessageCode

@Composable
internal fun messageText(value: AppMessage) = LocalResources.current.messageText(value)

internal fun Resources.messageText(value: AppMessage): String {
    val args = value.arguments.map { if (it is AppMessage) messageText(it) else it }.toTypedArray()
    val id = when (value.code) {
        MessageCode.MUSIC_UNKNOWN -> R.string.music_unknown
        MessageCode.LIBRARY_OPERATION_FAILED -> R.string.library_operation_failed
        MessageCode.MUSIC_ERROR_LIBRARY_MISSING -> R.string.music_error_library_missing
        MessageCode.MUSIC_ERROR_PLAYBACK_BUSY -> R.string.music_error_playback_busy
        MessageCode.MUSIC_ERROR_EXPIRED_ACTIVATION -> R.string.music_error_expired_activation
        MessageCode.IMPORT_ERROR_JSON -> R.string.import_error_json
        MessageCode.IMPORT_ERROR_CHOOSE_MIDI -> R.string.import_error_choose_midi
        MessageCode.IMPORT_ERROR_CANDIDATE_MISSING -> R.string.import_error_candidate_missing
        MessageCode.IMPORT_ERROR_EMPTY -> R.string.import_error_empty
        MessageCode.IMPORT_ERROR_FILE_SIZE -> R.string.import_error_file_size
        MessageCode.IMPORT_ERROR_ZIP -> R.string.import_error_zip
        MessageCode.IMPORT_ERROR_WEBSITE -> R.string.import_error_website
        MessageCode.IMPORT_ERROR_FORMAT -> R.string.import_error_format
        MessageCode.IMPORT_ERROR_TYPE2 -> R.string.import_error_type2
        MessageCode.IMPORT_ERROR_SMPTE -> R.string.import_error_smpte
        MessageCode.IMPORT_WARNING_NO_END -> R.string.import_warning_no_end
        MessageCode.IMPORT_WARNING_SHORTENED -> R.string.import_warning_shortened
        MessageCode.IMPORT_WARNING_UNMAPPED -> R.string.import_warning_unmapped
        MessageCode.IMPORT_ERROR_CORRUPT -> R.string.import_error_corrupt
        MessageCode.SCORE_MUSICXML_UNSUPPORTED -> R.string.score_musicxml_unsupported
        MessageCode.PLAYER_LAYOUT_MISSING -> R.string.player_layout_missing
        MessageCode.PLAYER_ERROR_OVERLAY_PERMISSION -> R.string.player_error_overlay_permission
        MessageCode.PLAYER_ERROR_OVERLAY_PERMISSION_SETTINGS -> R.string.player_error_overlay_permission_settings
        MessageCode.PLAYER_ERROR_SYNC -> R.string.player_error_sync
        MessageCode.PLAYER_ERROR_NO_EVENTS -> R.string.player_error_no_events
        MessageCode.PLAYER_ERROR_GAME_FOCUS -> R.string.player_error_game_focus
        MessageCode.PLAYER_ERROR_LAYOUT_DISPLAY -> R.string.player_error_layout_display
        MessageCode.PLAYER_ERROR_LAYOUT_REFERENCE -> R.string.player_error_layout_reference
        MessageCode.PLAYER_ERROR_PROFILE -> R.string.player_error_profile
        MessageCode.PLAYER_ERROR_SEMITONE -> R.string.player_error_semitone
        MessageCode.PLAYER_ERROR_SKIP_SEMITONE_SYNC -> R.string.player_error_skip_semitone_sync
        MessageCode.PLAYER_ERROR_DELAY -> R.string.player_error_delay
        MessageCode.PLAYER_ERROR_ENVIRONMENT -> R.string.player_error_environment
        MessageCode.PLAYER_ERROR_RELEASE -> R.string.player_error_release
        MessageCode.PLAYER_ERROR_MAPPING_UNVERIFIED -> R.string.player_error_mapping_unverified
        MessageCode.PLAYER_ERROR_COMBINED_UNVERIFIED -> R.string.player_error_combined_unverified
        MessageCode.PLAYER_ERROR_LEGACY_SCRIPT -> R.string.player_error_legacy_script
        MessageCode.PLAYER_ERROR_LEGACY_MAPPING -> R.string.player_error_legacy_mapping
        MessageCode.PLAYER_ERROR_SCRIPT_VERSION -> R.string.player_error_script_version
        MessageCode.PLAYER_ERROR_SCRIPT_DATA -> R.string.player_error_script_data
        MessageCode.PLAYER_ERROR_PREFLIGHT -> R.string.player_error_preflight
        MessageCode.PLAYER_ERROR_OVERLAY_START -> R.string.player_error_overlay_start
        MessageCode.PLAYER_ERROR_DETAIL -> R.string.player_error_detail
        MessageCode.CALIBRATION_SAVE_ERROR -> R.string.calibration_save_error
        MessageCode.CALIBRATION_LOAD_ERROR -> R.string.calibration_load_error
        MessageCode.MUSIC_BACKEND_ACCESSIBILITY_OFF -> R.string.music_backend_accessibility_off
        MessageCode.MUSIC_BACKEND_ACCESSIBILITY_WAIT -> R.string.music_backend_accessibility_wait
        MessageCode.MUSIC_BACKEND_ACCESSIBILITY_READY -> R.string.music_backend_accessibility_ready
        MessageCode.MUSIC_BACKEND_ROOT_UNCHECKED -> R.string.music_backend_root_unchecked
        MessageCode.MUSIC_BACKEND_ROOT_CHECK -> R.string.music_backend_root_check
        MessageCode.MUSIC_BACKEND_ROOT_AVAILABLE -> R.string.music_backend_root_available
        MessageCode.MUSIC_BACKEND_ROOT_UID -> R.string.music_backend_root_uid
        MessageCode.MUSIC_BACKEND_ROOT_TIMEOUT -> R.string.music_backend_root_timeout
        MessageCode.MUSIC_BACKEND_ROOT_CANCELLED -> R.string.music_backend_root_cancelled
        MessageCode.MUSIC_BACKEND_ROOT_RELEASE -> R.string.music_backend_root_release
        MessageCode.MUSIC_BACKEND_UNAVAILABLE -> R.string.music_backend_unavailable
        MessageCode.TOUCH_TEST_NOT_RUN -> R.string.touch_test_not_run
        MessageCode.TOUCH_TEST_ORIENTATION -> R.string.touch_test_orientation
        MessageCode.TOUCH_TEST_DISPLAY_CHANGED -> R.string.touch_test_display_changed
        MessageCode.TOUCH_TEST_ROOT_DISPATCHED -> R.string.touch_test_root_dispatched
        MessageCode.TOUCH_TEST_SYSTEM_DONE -> R.string.touch_test_system_done
        MessageCode.TOUCH_TEST_SYSTEM_CANCELLED -> R.string.touch_test_system_cancelled
        MessageCode.TOUCH_TEST_SYSTEM_REJECTED -> R.string.touch_test_system_rejected
        MessageCode.TOUCH_TEST_SYSTEM_TIMEOUT -> R.string.touch_test_system_timeout
        MessageCode.TOUCH_TEST_SYSTEM_BUSY -> R.string.touch_test_system_busy
        MessageCode.TOUCH_TEST_CANCELLED -> R.string.touch_test_cancelled
        MessageCode.TOUCH_TEST_NO_TOUCH -> R.string.touch_test_no_touch
        MessageCode.TOUCH_TEST_WAIT -> R.string.touch_test_wait
        MessageCode.TOUCH_TEST_MISSED -> R.string.touch_test_missed
        MessageCode.TOUCH_TEST_DETECTED -> R.string.touch_test_detected
        MessageCode.CALIBRATION_UNSAVED -> R.string.calibration_unsaved
        MessageCode.CALIBRATION_SAVED -> R.string.calibration_saved
        MessageCode.CALIBRATION_DEFAULT_DRAFT -> R.string.calibration_default_draft
        MessageCode.CALIBRATION_SAVING -> R.string.calibration_saving
        MessageCode.ONLINE_ERROR_INVALID_ID -> R.string.online_error_invalid_id
        MessageCode.ONLINE_ERROR_GONE -> R.string.online_error_gone
        MessageCode.ONLINE_ERROR_REFUSED -> R.string.online_error_refused
        MessageCode.ONLINE_ERROR_UNAUTHORIZED -> R.string.online_error_unauthorized
        MessageCode.ONLINE_ERROR_INSTALLATION_STORAGE -> R.string.online_error_installation_storage
        MessageCode.HYDRA_RECONNECT_HINT -> R.string.hydra_reconnect_hint
        MessageCode.AZURE_QUOTA -> R.string.azure_quota
        MessageCode.AZURE_UNAVAILABLE -> R.string.azure_unavailable
        MessageCode.ONLINE_ERROR_RATE_LIMIT -> R.string.online_error_rate_limit
        MessageCode.ONLINE_ERROR_SERVER -> R.string.online_error_server
        MessageCode.ONLINE_ERROR_NETWORK -> R.string.online_error_network
        MessageCode.ONLINE_ERROR_TIMEOUT -> R.string.online_error_timeout
        MessageCode.ONLINE_ERROR_PROTOCOL -> R.string.online_error_protocol
        MessageCode.GRANT_PENDING -> R.string.grant_pending
        MessageCode.GRANT_CONNECTED -> R.string.grant_connected
        MessageCode.GRANT_WAIT -> R.string.grant_wait
        MessageCode.GRANT_FAILED -> R.string.grant_failed
        MessageCode.GRANT_TIMEOUT -> R.string.grant_timeout
        MessageCode.TOUCH_TEST_CHANGED -> R.string.touch_test_changed
        MessageCode.TOUCH_TEST_FAILED -> R.string.touch_test_failed
        MessageCode.OPERATION_BUSY -> R.string.operation_busy
        MessageCode.SCORE_OUTDATED -> R.string.score_outdated
        MessageCode.SCORE_BROKEN -> R.string.score_broken
        MessageCode.SCORE_SAVE_FAILED -> R.string.score_save_failed
        MessageCode.SCORE_CHECK_LAYOUT -> R.string.score_check_layout
        MessageCode.AZURE_OFFLINE_UNREADABLE -> R.string.azure_offline_unreadable
        MessageCode.SCORE_SAVED_RETRY -> R.string.score_saved_retry
        MessageCode.ROOT_RECOVERING -> R.string.root_recovering
        MessageCode.ROOT_NOT_AVAILABLE -> R.string.root_not_available
        MessageCode.ROOT_PREVIOUS -> R.string.root_previous
        MessageCode.ROOT_MANAGER_UNAVAILABLE -> R.string.root_manager_unavailable
        MessageCode.ROOT_CHECK_FAILED -> R.string.root_check_failed
        MessageCode.IO_PROBLEM -> R.string.io_problem
        MessageCode.INVALID_DATA -> R.string.invalid_data
        MessageCode.UNEXPECTED_ERROR -> R.string.unexpected_error
        MessageCode.PLAN_EVENT -> R.string.plan_event
        MessageCode.PLAN_COINCIDENT -> R.string.plan_coincident
        MessageCode.PLAN_DURATION -> R.string.plan_duration
        MessageCode.PLAN_TIME -> R.string.plan_time
        MessageCode.PLAN_MISSING -> R.string.plan_missing
        MessageCode.PLAN_BUDGET -> R.string.plan_budget
        MessageCode.PLAN_ROOT -> R.string.plan_root
        MessageCode.PLAN_STATUS -> R.string.plan_status
        MessageCode.PLAN_PREROLL -> R.string.plan_preroll
        MessageCode.PLAN_STRETCH -> R.string.plan_stretch
        MessageCode.PLAN_OVERHEAD -> R.string.plan_overhead
        MessageCode.PLAN_SPLIT -> R.string.plan_split
        MessageCode.BACKUP_INVALID -> R.string.backup_invalid
        MessageCode.BACKUP_FAILED -> R.string.backup_failed
        MessageCode.SCORE_UNMAPPED -> return getQuantityString(R.plurals.score_unmapped, (args.first() as Number).toInt(), *args)
        MessageCode.HYDRA_LOADED -> return getQuantityString(R.plurals.hydra_loaded, (args.first() as Number).toInt(), *args)
        MessageCode.DOWNLOAD_KEPT -> return getQuantityString(R.plurals.download_kept, (args.first() as Number).toInt(), *args)
        MessageCode.TOUCH_TEST_COUNTDOWN -> return getQuantityString(R.plurals.touch_test_countdown, (args.first() as Number).toInt(), *args)
        MessageCode.PLAN_ADVANCED -> return getQuantityString(R.plurals.plan_advanced, (args.first() as Number).toInt(), *args)
        MessageCode.PLAN_DELAYED -> return getQuantityString(R.plurals.plan_delayed, (args.first() as Number).toInt(), *args)
        MessageCode.PLAN_SHORTENED -> return getQuantityString(R.plurals.plan_shortened, (args.first() as Number).toInt(), *args)
        MessageCode.PLAN_EXTENDED -> return getQuantityString(R.plurals.plan_extended, (args.first() as Number).toInt(), *args)
        MessageCode.PLAN_UNVERIFIED -> return getQuantityString(R.plurals.plan_unverified, (args.first() as Number).toInt(), *args)
        MessageCode.PLAN_CONFLICTS -> return getQuantityString(R.plurals.plan_conflicts, (args.first() as Number).toInt(), *args)
        MessageCode.BACKUP_SAVED -> return getQuantityString(R.plurals.backup_saved, (args.first() as Number).toInt(), *args)
        MessageCode.BACKUP_RESTORED -> return getQuantityString(R.plurals.backup_restored, (args.first() as Number).toInt(), *args)
    }
    return if (args.isEmpty()) getString(id) else getString(id, *args)
}
