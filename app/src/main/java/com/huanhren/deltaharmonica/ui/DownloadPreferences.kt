package com.huanhren.deltaharmonica.ui

import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.data.SongLibraryRepository
import com.huanhren.deltaharmonica.ui.theme.ProductDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun DownloadPreferences(songs: SongLibraryRepository) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val items by songs.items.collectAsStateWithLifecycle()
    val count = items.count { it.online != null }
    var current by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    // The empty string represents the private default. Null means no pending change.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var move by rememberSaveable { mutableStateOf(false) }
    val default = songs.defaultDownloadDirectory
    val device = stringResource(R.string.download_device)
    fun label(tree: String?): String {
        if (tree.isNullOrEmpty()) return default
        val uri = tree.toUri()
        val path = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return tree
        return if (path.startsWith("primary:")) "$device/${path.removePrefix("primary:")}"
            else "${uri.authority}/$path"
    }
    LaunchedEffect(songs) {
        try {
            current = songs.downloadDirectory()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failure = true
        } finally {
            loading = false
        }
    }
    val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
        if (uri != null) {
            move = false
            pending = uri.toString()
        }
    }
    PreferenceGroup(R.string.download_folder) {
        ArrowPreference(stringResource(R.string.download_choose), modifier = Modifier.settingsAnchor(SettingsEntry.DOWNLOADS),
            summary = when {
                saving -> stringResource(R.string.download_busy)
                loading -> stringResource(R.string.studio_library_wait)
                current == null -> stringResource(R.string.download_use_default)
                else -> label(current)
            },
            enabled = !loading && !saving, onClick = {
                try {
                    picker.launch(current?.toUri())
                } catch (_: Exception) {
                    failure = true
                }
            })
        BasicComponent(title = stringResource(R.string.download_default), summary = default)
        if (current != null) ArrowPreference(stringResource(R.string.download_restore), enabled = !saving,
            onClick = { move = false; pending = "" })
        if (count > 0) ArrowPreference(stringResource(R.string.download_gather), enabled = !loading && !saving,
            onClick = { move = true; pending = current.orEmpty() })
        if (failure) BasicComponent(title = stringResource(R.string.download_error),
            summary = stringResource(R.string.download_error_hint))
    }
    pending?.let { target ->
        val same = target == current.orEmpty()
        ProductDialog(stringResource(if (same) R.string.download_gather else R.string.download_confirm),
            onClose = { pending = null },
            confirm = stringResource(if (move && count > 0) R.string.download_move else R.string.download_apply),
            onConfirm = {
                pending = null
                saving = true
                failure = false
                val destination = target.ifEmpty { null }
                scope.launch {
                    try {
                        val kept = songs.changeDownloadDirectory(destination, move && count > 0)
                        current = destination
                        val message = if (kept == 0) resources.getString(R.string.download_done)
                            else resources.getQuantityString(R.plurals.download_kept, kept, kept)
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failure = true
                    } finally {
                        saving = false
                    }
                }
            }) {
            Text(label(target), Modifier.testTag("downloads/target"))
            if (count > 0) SwitchPreference(move, { move = it }, stringResource(R.string.download_move_existing),
                summary = stringResource(if (move) R.string.download_move_hint else R.string.download_keep_hint))
            Text(stringResource(R.string.download_scope))
        }
    }
}
