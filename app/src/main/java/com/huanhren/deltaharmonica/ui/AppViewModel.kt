package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.message.*
import com.huanhren.deltaharmonica.message.MessageCode.*

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.data.DocumentTransfer
import com.huanhren.deltaharmonica.data.ImportCoordinator
import com.huanhren.deltaharmonica.data.ImportPhase
import com.huanhren.deltaharmonica.data.OnlineSongOrigin
import com.huanhren.deltaharmonica.data.SongLibraryItem
import com.huanhren.deltaharmonica.data.SongLibraryRepository
import com.huanhren.deltaharmonica.data.SongSourceType
import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.accessibility.AccessibilityConnection
import com.huanhren.deltaharmonica.data.LayoutRepository
import com.huanhren.deltaharmonica.input.*
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.online.DfhsDecoder
import com.huanhren.deltaharmonica.online.OnlineEntry
import com.huanhren.deltaharmonica.online.OnlineLibraryRepository
import com.huanhren.deltaharmonica.online.OnlineScore
import com.huanhren.deltaharmonica.online.OnlineSource
import com.huanhren.deltaharmonica.online.OnlineSongConverter
import com.huanhren.deltaharmonica.overlay.MusicCenterPreferences
import com.huanhren.deltaharmonica.overlay.OverlayGeometry
import com.huanhren.deltaharmonica.overlay.toOnlineFavoriteEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive

internal enum class OnlineSongStage { DOWNLOADING, CONVERTING, SAVING, ACTIVATING }

internal data class OnlineConversionOptions(val policy: MonophonyPolicy, val transpose: Int)

internal class OnlineSongException(val code: MessageCode, cause: Exception? = null) : IllegalStateException(code.name, cause), HasAppError {
    override val error = failure(code)
}

private const val SCORE_TIMING_TAG = "DeltaScore"

private fun logScoreTiming(operation: String, startedNs: Long) {
    if (Log.isLoggable(SCORE_TIMING_TAG, Log.DEBUG))
        Log.println(Log.DEBUG, SCORE_TIMING_TAG, "$operation ms=${(System.nanoTime() - startedNs) / 1_000_000}")
}

data class AppUiState(
    val loading: Boolean = true,
    val loadError: AppError? = null,
    val draft: InstrumentLayout? = null,
    val saved: InstrumentLayout? = null,
    val selectedId: String? = null,
    val saving: Boolean = false,
    val draftChanged: Boolean = false,
    val draftConflict: Boolean = false,
    val calibrationMessage: AppMessage? = null,
    val backends: List<Pair<String, BackendStatus>> = emptyList(),
    val selectedBackend: String = "Root",
    val preferredBackend: String = selectedBackend,
    val checkingRoot: Boolean = false,
    val enablingAccessibility: Boolean = false,
    val accessibilityGrantMessage: AppMessage? = null,
    val testing: Boolean = false,
    val testMessage: AppMessage = Notice(TOUCH_TEST_NOT_RUN),
    val hitMessage: AppMessage = Notice(TOUCH_TEST_NO_TOUCH),
    val hitTarget: String? = null,
    val canTestSelectedInput: Boolean = false,
) {
    val dirty: Boolean get() = draft != saved
    val selected: TouchTarget? get() = draft?.targets?.find { it.id == selectedId }
    val selectedBackendStatus: BackendStatus? get() = backends.firstOrNull { it.first == selectedBackend }?.second
}

class AppViewModel(
    private val repository: LayoutRepository,
    private val rootBackend: RootBackend,
    private val accessibilityBackend: AccessibilityBackend,
    private val allBackends: List<InputBackend>,
    val songs: SongLibraryRepository,
    private val resolver: ContentResolver,
    val preferences: PlayerPreferences? = null,
    val rootUiAllowed: Boolean = true,
    val onlineLibrary: OnlineLibraryRepository,
    val musicPreferences: MusicCenterPreferences? = null,
    val playback: PlaybackSessionManager = PlaybackPreparation,
) : ViewModel() {
    val midiWorkspace = MidiWorkspace().apply {
        preferences?.let {
            speed = it.speed.value
            range = it.range.value
            equivalentOctave = it.equivalentOctave
            skipSemitone = it.skipSemitone
        }
    }
    private val mutableLibraryLoading = MutableStateFlow(true)
    val libraryLoading = mutableLibraryLoading.asStateFlow()
    private val mutableLibraryError = MutableStateFlow<AppError?>(null)
    val libraryError = mutableLibraryError.asStateFlow()
    private val mutableLibraryBusy = MutableStateFlow(false)
    val libraryBusy = mutableLibraryBusy.asStateFlow()
    var backupResult by androidx.compose.runtime.mutableStateOf<AppMessage?>(null)
        private set

    internal fun transferBackup(app: com.huanhren.deltaharmonica.DeltaHarmonicaApp, uri: android.net.Uri, restore: Boolean) {
        backupResult = null
        libraryAction({ problem ->
            if (problem != null) backupResult = if (problem.code == OPERATION_BUSY) problem
                else failure(if (restore) BACKUP_INVALID else BACKUP_FAILED)
        }) {
            check(app.songs === songs && !state.value.saving && !state.value.draftChanged)
            val count = withContext(Dispatchers.IO) {
                val settings = com.huanhren.deltaharmonica.data.BackupPreferences(app)
                if (restore) checkNotNull(app.contentResolver.openInputStream(uri)).use {
                    songs.restoreBackup(it, settings::restore)
                } else checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).use {
                    com.huanhren.deltaharmonica.data.LibraryBackup.write(it, songs, settings.snapshot())
                }
            }
            if (restore) load()
            backupResult = Notice(if (restore) BACKUP_RESTORED else BACKUP_SAVED, listOf(count))
        }
    }

    fun refreshLibrary() {
        if (libraryRefresh?.isActive == true) return
        libraryRefresh = viewModelScope.launch {
            mutableLibraryLoading.value = true
            mutableLibraryError.value = null
            try {
                songs.cleanupExpiredCandidates(System.currentTimeMillis())
                songs.openIndex()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableLibraryError.value = e.asAppError() }
            finally { mutableLibraryLoading.value = false }
        }
    }

    private var libraryRefresh: Job? = null

    fun activateSong(id: String, onFinished: (AppError?) -> Unit) = libraryAction(onFinished) {
        loadLibrarySong(songs, id, midiWorkspace, state.value.saved)
    }

    internal suspend fun inspectOnlineSong(
        score: OnlineScore,
        layout: InstrumentLayout?,
        options: OnlineConversionOptions = OnlineConversionOptions(midiWorkspace.candidatePolicy, midiWorkspace.candidateTranspose),
    ): SongCompatibilityReport {
        val conversionLayout = state.value.saved ?: layout ?: state.value.draft ?: DefaultLayouts.create()
        return try {
            convertOnlineScore(score, options, conversionLayout).second.compatibility
        } catch (e: IllegalArgumentException) {
            SongCompatibilityAnalyzer.failed(ScoreFormat.DFHS1, e.localizedMessage ?: "曲谱损坏或无法转换")
        }
    }

    private suspend fun convertOnlineScore(
        score: OnlineScore,
        options: OnlineConversionOptions,
        layout: InstrumentLayout,
    ): Pair<ByteArray, ConversionReport> = withContext(Dispatchers.Default) {
        val started = System.nanoTime()
        val bytes = DfhsDecoder.decodeBase64(score.payload)
        val report = OnlineSongConverter.convertCompressed(bytes, "${score.entry.title}.dfhs",
            options.policy, options.transpose, layout.profile ?: DefaultProfiles.delta(), layout, midiWorkspace.equivalentOctave) { ensureActive() }
        require(report.compatibility.sourceNoteCount == score.entry.noteCount) { "曲谱与详情中的音符数不一致" }
        logScoreTiming("online_decode_convert", started)
        bytes to report
    }

    internal suspend fun prepareOnlineSong(
        entry: OnlineEntry,
        score: OnlineScore?,
        layout: InstrumentLayout?,
        play: Boolean,
        onStage: (OnlineSongStage) -> Unit,
        onProgress: (Long, Long?) -> Unit,
        update: Boolean = false,
        options: OnlineConversionOptions? = null,
    ): SongLibraryItem {
        if ((play && (!currentPlaybackControls().canStart || midiWorkspace.stateDialog || midiWorkspace.confirmPlayback)) ||
            imports.state.value.active ||
            !mutableLibraryBusy.compareAndSet(expect = false, update = true)) {
            throw OnlineSongException(OPERATION_BUSY)
        }
        try {
            val defaultOptions = OnlineConversionOptions(midiWorkspace.candidatePolicy, midiWorkspace.candidateTranspose)
            val conversionLayout = state.value.saved ?: layout ?: state.value.draft ?: DefaultLayouts.create()
            val existing = songs.findOnline(entry.id)
            val item = if (existing != null && !update) existing else {
                val storedPolicy = MonophonyPolicy.entries.firstOrNull { it.name == existing?.monophonyPolicy }
                val policy = options?.policy ?: storedPolicy ?: defaultOptions.policy
                val userTranspose = options?.transpose ?: existing?.online?.userTranspose ?: defaultOptions.transpose
                // Only the explicit download action in either UI can spend Azure quota.
                val selected = if (OnlineSource.fromId(entry.id) == OnlineSource.AZURE) {
                    score?.takeIf { it.entry.id == entry.id } ?: throw OnlineSongException(AZURE_OFFLINE_UNREADABLE)
                } else {
                    onStage(OnlineSongStage.DOWNLOADING)
                    score?.takeIf { !update && it.entry.id == entry.id }
                        ?: onlineLibrary.detail(entry, force = update, onProgress = onProgress)
                }
                if (update && selected.stale) throw OnlineSongException(SCORE_OUTDATED)
                onStage(OnlineSongStage.CONVERTING)
                val (original, report) = try {
                    convertOnlineScore(selected, OnlineConversionOptions(policy, userTranspose), conversionLayout)
                } catch (e: IllegalArgumentException) {
                    throw OnlineSongException(SCORE_BROKEN, e)
                }
                val meta = selected.entry
                val origin = OnlineSongOrigin(meta.id, meta.updatedAt, source = requireNotNull(OnlineSource.storedSourceKey(meta.id)),
                    composer = meta.composer, uploader = meta.uploader,
                    tags = meta.tags, bpm = meta.bpm, difficulty = meta.difficulty, remoteDurationMs = meta.durationMs,
                    noteCount = meta.noteCount, sourceTranspose = report.script.transpose - userTranspose, userTranspose = userTranspose)
                onStage(OnlineSongStage.SAVING)
                try {
                    songs.addOnline(meta.title, original, report.script, report.warnings, origin, allowNewRevision = update)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw OnlineSongException(SCORE_SAVE_FAILED, e)
                }
            }
            if (play) {
                onStage(OnlineSongStage.ACTIVATING)
                try {
                    loadLibrarySong(songs, item.id, midiWorkspace, state.value.saved ?: layout, options)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IllegalArgumentException) {
                    throw OnlineSongException(SCORE_CHECK_LAYOUT, e)
                } catch (e: Exception) {
                    throw OnlineSongException(SCORE_SAVED_RETRY, e)
                }
            }
            return item
        } finally {
            mutableLibraryBusy.value = false
        }
    }

    fun renameSong(id: String, name: String, onFinished: (AppError?) -> Unit) = libraryAction(onFinished) {
        val item = songs.rename(id, name)
        if (midiWorkspace.songId == id) midiWorkspace.name = item.displayName
    }

    fun toggleLocalFavorite(id: String, onFinished: (AppError?) -> Unit) = libraryAction(onFinished) {
        songs.toggleLocalFavorite(id)
    }

    fun isSongFavorite(item: SongLibraryItem, onlineFavorites: Map<String, OnlineEntry>): Boolean =
        item.online?.remoteIds?.any(onlineFavorites::containsKey) ?: item.favorite

    fun toggleSongFavorite(
        item: SongLibraryItem,
        prefs: MusicCenterPreferences? = musicPreferences,
        onFinished: (AppError?) -> Unit = {},
    ) {
        val origin = item.online
        if (origin == null) {
            toggleLocalFavorite(item.id, onFinished)
        } else if (prefs != null) {
            val changed = prefs.toggleFavorite(item.toOnlineFavoriteEntry(origin), origin.remoteIds)
            onFinished(if (changed) null else failure(LIBRARY_OPERATION_FAILED))
        } else {
            onFinished(failure(LIBRARY_OPERATION_FAILED))
        }
    }

    fun deleteSong(id: String, onFinished: (AppError?) -> Unit) = libraryAction(onFinished) {
        removeLibrarySong(songs, id, midiWorkspace)
        preferences?.removeHistory(id)
    }

    private fun libraryAction(onFinished: (AppError?) -> Unit, action: suspend () -> Unit) {
        if (mutableLibraryBusy.value || imports.state.value.active || !currentPlaybackControls().canStart) {
            onFinished(failure(OPERATION_BUSY))
            return
        }
        mutableLibraryBusy.value = true
        viewModelScope.launch {
            val error = try {
                action()
                null
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { e.asAppError() }
            finally { mutableLibraryBusy.value = false }
            onFinished(error)
        }
    }

    private var checkedLayout: InstrumentLayout? = null
    private var checkedRuntime: InstrumentRuntimeState? = null

    suspend fun startPreflight(layout: InstrumentLayout?, overlayAllowed: Boolean): Boolean {
        if (!currentPlaybackControls().canStart || imports.state.value.active || mutableLibraryBusy.value ||
            state.value.testing || overlayTesting || state.value.saving || state.value.enablingAccessibility) return false
        val workspace = midiWorkspace
        val script = workspace.report?.script ?: return false
        workspace.preview.stop()
        val count = workspace.range.count(script.events.size)
        playback.clearCompletedHistory()
        workspace.dryRun = null
        playback.pending = null
        val checking = PlaybackProgress(count, state = "正在检查脚本", phase = PlaybackStatus.CHECKING)
        playback.progress.value = checking
        return try {
            require(rootUiAllowed) { "隔离测试宿主不执行演奏" }
            if (!overlayAllowed) throw BusinessException(failure(PLAYER_ERROR_OVERLAY_PERMISSION))
            val backend = accessibilityBackend.status()
            if (rootBackend.releaseUncertain && !rootBackend.preferred) throw BusinessException(failure(PLAYER_ERROR_RELEASE))
            if (!rootBackend.preferred && !backend.available) throw BusinessException(failure(backend.code ?: MUSIC_BACKEND_UNAVAILABLE))
            val runtime = playback.runtimeState.value
            if (runtime.syncStatus != SyncStatus.USER_CONFIRMED) throw BusinessException(failure(PLAYER_ERROR_SYNC))
            val calibratedLayout = layout ?: throw BusinessException(failure(PLAYER_LAYOUT_MISSING))
            val savedLayout = state.value.saved
            val settings = workspace.performanceSettings(rootBackend.preferred, runtime.pitchRegion, runtime.semitoneEnabled)
            val planStarted = System.nanoTime()
            val plan = withContext(Dispatchers.Default) {
                settings.plan(script, calibratedLayout, 0, count) { ensureActive() }
            }
            logScoreTiming("playback_plan", planStarted)
            if (playback.progress.value !== checking) return false
            require(workspace.report?.script === script && state.value.saved === savedLayout &&
                playback.runtimeState.value == runtime && workspace.range.count(script.events.size) == count &&
                workspace.performanceSettings(rootBackend.preferred, runtime.pitchRegion, runtime.semitoneEnabled) == settings) {
                "曲谱、布局或游戏状态已变化，请重新预检"
            }
            workspace.dryRun = plan
            if (!plan.isPlayableSelection(count)) throw BusinessException(
                plan.errors.firstOrNull() ?: failure(PLAYER_ERROR_NO_EVENTS))
            checkedLayout = calibratedLayout
            checkedRuntime = runtime
            playback.progress.value = PlaybackProgress(count, state = "等待确认演奏", phase = PlaybackStatus.CONFIRMING)
            true
        } catch (e: CancellationException) {
            if (playback.progress.value === checking) playback.progress.value = PlaybackProgress()
            throw e
        } catch (e: Exception) {
            if (playback.progress.value === checking)
                playback.progress.value = PlaybackProgress(count, error = AppError.Context(PLAYER_ERROR_PREFLIGHT, e.asAppError()), phase = PlaybackStatus.FAILED)
            false
        }
    }

    fun confirmPreflight(onArmed: () -> Unit) {
        val progress = playback.progress.value
        if (progress.phase != PlaybackStatus.CONFIRMING) return
        val workspace = midiWorkspace
        val script = workspace.report?.script ?: return
        val plan = workspace.dryRun ?: return
        val runtime = playback.runtimeState.value
        if (runtime != checkedRuntime || checkedLayout == null || state.value.testing || overlayTesting) {
            playback.pending = null
            playback.progress.value = progress.copy(error = failure(PLAYER_ERROR_ENVIRONMENT), phase = PlaybackStatus.FAILED)
            return
        }
        val region = runtime.pitchRegion ?: return
        val semitone = runtime.semitoneEnabled ?: return
        val sourceCount = plan.events.size
        playback.pending = PreparedPlayback(script, plan, region, semitone, 0, sourceCount, workspace.speed, true,
            songId = workspace.songId, calibratedLayout = checkedLayout)
        playback.controlsConfirmed = true
        playback.progress.value = PlaybackProgress.waitingForGame(plan)
        try { onArmed() } catch (e: Exception) {
            playback.pending = null
            playback.progress.value = progress.copy(error = AppError.Context(PLAYER_ERROR_OVERLAY_START, e.asAppError()), phase = PlaybackStatus.FAILED)
        }
    }

    fun cancelPreflight() {
        if (playback.progress.value.phase == PlaybackStatus.CONFIRMING) {
            playback.pending = null
            playback.progress.value = PlaybackProgress()
        }
    }

    fun changePlan(change: MidiWorkspace.() -> Unit) {
        if (!currentPlaybackControls().canStart) return
        midiWorkspace.change()
        if (!midiWorkspace.simulatePerformance) midiWorkspace.preview.speed(midiWorkspace.speed)
        midiWorkspace.dryRun = null
        playback.pending = null
    }

    fun setDefaultRange(range: PlaybackRange) {
        preferences?.setRange(range)
        changePlan { this.range = range }
    }

    fun setDefaultSpeed(speed: Double) {
        preferences?.setSpeed(speed)
        changePlan { this.speed = speed }
    }

    var octaveFailure by androidx.compose.runtime.mutableStateOf<AppError?>(null)
        private set

    fun setEquivalentOctave(enabled: Boolean) {
        val w = midiWorkspace
        if (enabled == w.equivalentOctave) return
        octaveFailure = null
        libraryAction({ octaveFailure = it }) {
            val id = w.songId
            if (id != null) loadLibrarySong(songs, id, w, state.value.saved, w.onlineOptions, enabled, preserveCandidate = true)
            else w.equivalentOctave = enabled
            preferences?.equivalentOctave = enabled
        }
    }

    fun setSkipSemitone(enabled: Boolean) = changePlan {
        skipSemitone = enabled
        invalidatePreview()
        preferences?.skipSemitone = enabled
    }
    val imports = ImportCoordinator(viewModelScope)

    private val importPipeline = ImportPipeline(songs, midiWorkspace, imports,
        activate = { loadLibrarySong(songs, it, midiWorkspace, state.value.saved) },
        selectedLayout = { state.value.saved }, recordTiming = ::logScoreTiming)
    fun importDocument(uri: Uri): Boolean = !libraryBusy.value &&
        importPipeline.importDocument { DocumentTransfer.read(resolver, uri) }
    fun convertMidi(layout: InstrumentLayout?): Boolean = !libraryBusy.value && importPipeline.convertMidi(layout)
    private var preferredBackend = if (rootUiAllowed && preferences?.inputBackend?.value == "Root") "Root" else "Accessibility"
    internal val rootAuthorization get() = rootBackend.authorization.state
    internal val rootSession get() = rootBackend.sessionState
    private val mutableState = MutableStateFlow(AppUiState(selectedBackend = preferredBackend))
    val state = mutableState.asStateFlow()
    private var testJob: Job? = null
    // All input ownership changes run on Main. An overlay test includes its release/restore phase.
    internal var overlayTesting = false

    override fun onCleared() { midiWorkspace.preview.release() }

    private data class PreviewRequest(
        val revision: Long, val skip: Boolean, val range: PlaybackRange = PlaybackRange.ALL,
        val settings: PerformanceSettings? = null, val layout: InstrumentLayout? = null,
        val assumed: Boolean = false,
    )

    init {
        viewModelScope.launch {
            val w = midiWorkspace
            val options = snapshotFlow {
                if (w.simulatePerformance) PreviewRequest(w.previewRevision, w.skipSemitone, w.range,
                    w.performanceSettings(root = true, region = null, semi = null))
                else PreviewRequest(w.previewRevision, w.skipSemitone)
            }
            combine(options, state, playback.runtimeState) { request, app, runtime ->
                val settings = request.settings ?: return@combine request.copy(layout = app.saved)
                val confirmed = runtime.syncStatus == SyncStatus.USER_CONFIRMED
                val available = app.selectedBackendStatus?.available == true
                // With no usable input, simulate the measured Root configuration offline.
                request.copy(layout = app.saved, assumed = !confirmed || !available, settings = settings.copy(
                    root = !available || app.selectedBackend == "Root",
                    region = if (confirmed) runtime.pitchRegion else Region.NATURAL,
                    semitone = if (confirmed) runtime.semitoneEnabled else false))
            }.distinctUntilChanged().collectLatest { request ->
                val script = w.report?.script
                if (script == null) {
                    w.preview.clear()
                    return@collectLatest
                }
                val score = withContext(Dispatchers.Default) {
                    if (request.settings == null) PreviewScore.prepare(script, request.layout, request.skip) { ensureActive() }
                    else PreviewScore.performance(script, request.layout, request.settings,
                        count = request.range.count(script.events.size), assumedSetup = request.assumed) { ensureActive() }
                }
                if (w.previewRevision == request.revision && w.report?.script === script)
                    w.preview.load(score, request.settings?.speed ?: w.speed)
            }
        }
        refreshBackends()
        load()
        refreshLibrary()
        viewModelScope.launch { AccessibilityConnection.connected.collect { refreshBackends() } }
        if (rootUiAllowed) {
            viewModelScope.launch { rootAuthorization.collect { refreshBackends() } }
            viewModelScope.launch { rootSession.collect { refreshBackends() } }
        }
    }

    fun refreshBackends() {
        val useRoot = rootUiAllowed && rootBackend.supportsContinuousTouch && preferredBackend == "Root" &&
            (rootAuthorization.value.canAttemptUse || rootBackend.releaseUncertain)
        val active = if (useRoot) "Root" else "Accessibility"
        val backends = allBackends.map { backend -> backend.name to backend.status() }
        rootBackend.preferred = useRoot
        mutableState.update {
            it.copy(
                backends = backends,
                selectedBackend = active,
                preferredBackend = preferredBackend,
                canTestSelectedInput = if (useRoot) !rootAuthorization.value.checking && !rootBackend.releaseUncertain
                else backends.any { (name, status) -> name == active && status.available },
            )
        }
    }

    fun selectBackend(name: String) {
        val backend = allBackends.firstOrNull { it.name == name } ?: return
        if ((name != "Root" && name != "Accessibility") || name == "Root" && !rootUiAllowed ||
            backend.status().availability == BackendAvailability.NOT_IMPLEMENTED || state.value.testing || overlayTesting ||
            !currentPlaybackControls().canStart
        ) return
        preferredBackend = name
        preferences?.setInputBackend(name)
        refreshBackends()
        if (name == "Root" &&
            rootAuthorization.value.authorization in setOf(RootAuthorizationState.UNKNOWN, RootAuthorizationState.NOT_AUTHORIZED)
        ) launchRootCheck(rootBackend::checkAccessForUse)
    }

    fun checkRoot() = launchRootCheck(rootBackend::checkAccess)

    internal fun recoverRootInput() = launchRootCheck(rootBackend::recover)

    internal fun rootDiagnosticReport(): String = rootBackend.diagnosticReport()

    internal fun detectRootEnvironment() {
        if (!rootUiAllowed || state.value.checkingRoot) return
        viewModelScope.launch { rootBackend.authorization.refreshEnvironment() }
    }

    private fun launchRootCheck(check: suspend () -> BackendStatus) {
        if (!rootUiAllowed || state.value.checkingRoot || overlayTesting || state.value.testing) return
        mutableState.update { it.copy(checkingRoot = true) }
        viewModelScope.launch {
            try {
                val _ = check()
            } finally {
                mutableState.update { it.copy(checkingRoot = false) }
                refreshBackends()
            }
        }
    }

    fun enableAccessibilityWithRoot() {
        if (!rootUiAllowed || state.value.enablingAccessibility || state.value.testing || overlayTesting || state.value.checkingRoot ||
            !currentPlaybackControls().canStart || !rootBackend.status().available) return
        mutableState.update { it.copy(enablingAccessibility = true, accessibilityGrantMessage = Notice(GRANT_PENDING)) }
        viewModelScope.launch {
            try {
                val existing = accessibilityBackend.configuredServices()
                val reconnect = !accessibilityBackend.status().available
                when (val result = rootBackend.enableAccessibility(existing, accessibilityBackend.componentName, reconnect,
                    accessibilityBackend.isSystemUser)) {
                    is RootCommandResult.Success -> {
                        selectBackend("Accessibility")
                        repeat(20) {
                            refreshBackends()
                            if (accessibilityBackend.status().available) {
                                mutableState.update { state -> state.copy(accessibilityGrantMessage = Notice(GRANT_CONNECTED)) }
                                return@launch
                            }
                            delay(250)
                        }
                        mutableState.update { it.copy(accessibilityGrantMessage = Notice(GRANT_WAIT)) }
                    }
                    is RootCommandResult.Failure -> mutableState.update { it.copy(accessibilityGrantMessage = Notice(GRANT_FAILED)) }
                    RootCommandResult.TimedOut -> mutableState.update { it.copy(accessibilityGrantMessage = Notice(GRANT_TIMEOUT)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(accessibilityGrantMessage = Notice(GRANT_FAILED)) }
            } finally {
                mutableState.update { it.copy(enablingAccessibility = false) }
                refreshBackends()
            }
        }
    }

    private var layoutRead: Job? = null

    fun load() {
        if (layoutRead?.isActive == true || state.value.saving) return
        layoutRead = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, loadError = null) }
            try {
                val saved = repository.load()
                val draft = saved ?: DefaultLayouts.create()
                mutableState.update {
                    when {
                        it.draftChanged -> it.copy(loading = false, saved = saved,
                            draftConflict = it.draftConflict || it.saved != saved)
                        it.draft != null && it.saved == saved -> it.copy(loading = false)
                        else -> it.copy(loading = false, saved = saved, draft = draft, selectedId = draft.targets.first().id)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(loading = false, loadError = AppError.Context(CALIBRATION_LOAD_ERROR, e.asAppError())) }
            }
        }
    }

    fun beginCalibration() {
        if (state.value.saving) return
        val draft = state.value.saved ?: DefaultLayouts.create()
        mutableState.update { it.copy(draft = draft, selectedId = draft.targets.first().id, calibrationMessage = null, draftChanged = false, draftConflict = false) }
    }

    fun select(id: String) { mutableState.update { it.copy(selectedId = id) } }

    fun move(id: String, position: NormalizedPoint) {
        if (state.value.saving) return
        mutableState.update { current ->
            current.copy(draft = current.draft?.let { layout ->
                layout.copy(targets = layout.targets.map { if (it.id == id) it.copy(position = position) else it })
            }, selectedId = id, calibrationMessage = Notice(CALIBRATION_UNSAVED), draftChanged = true)
        }
    }

    fun nudge(id: String, screenSize: ScreenSize, dx: Int, dy: Int) {
        if (state.value.saving) return
        val target = state.value.draft?.targets?.firstOrNull { it.id == id } ?: return
        move(id, OverlayGeometry.nudgeTarget(target.position, screenSize, dx, dy))
    }

    fun reset(orientation: LayoutOrientation? = null) {
        if (state.value.saving) return
        mutableState.update { current ->
            current.copy(draft = current.draft?.let {
                it.copy(targets = DefaultLayouts.arrange(it.targets), orientation = orientation ?: it.orientation, referenceDisplay = if (orientation != null && orientation != it.orientation) null else it.referenceDisplay)
            }, calibrationMessage = Notice(CALIBRATION_DEFAULT_DRAFT), draftChanged = true)
        }
    }

    fun save(screenSize: ScreenSize) {
        val current = state.value
        if (current.loading || current.loadError != null || current.draftConflict || current.saving ||
            current.testing || overlayTesting || !currentPlaybackControls().canStart) return
        val draft = current.draft ?: return
        if (screenSize.orientation != draft.orientation) return
        val saved = draft.copy(updatedAt = maxOf(System.currentTimeMillis(), draft.createdAt), referenceDisplay = ReferenceDisplay(screenSize.width, screenSize.height))
        mutableState.update { it.copy(saving = true, calibrationMessage = Notice(CALIBRATION_SAVING)) }
        viewModelScope.launch {
            try {
                repository.saveDraft(saved, current.saved)
                playback.controlsConfirmed = false
                mutableState.update { it.copy(saved = saved, draft = saved, saving = false, calibrationMessage = Notice(CALIBRATION_SAVED), draftChanged = false, draftConflict = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(saving = false, calibrationMessage = AppError.Context(CALIBRATION_SAVE_ERROR, e.asAppError())) }
            }
        }
    }

    fun test(targetId: String, before: DisplaySnapshot, currentDisplay: () -> DisplaySnapshot) {
        if (state.value.testing || overlayTesting || state.value.saving || state.value.enablingAccessibility || !currentPlaybackControls().canStart) return
        val layout = state.value.saved ?: return
        val target = layout.targets.find { it.id == targetId } ?: return
        if (rootBackend.releaseUncertain) {
            mutableState.update { it.copy(testMessage = failure(rootBackend.status().code ?: TOUCH_TEST_FAILED)) }
            return
        }
        val requested = allBackends.firstOrNull { it.name == state.value.selectedBackend } ?: return
        if (requested !== rootBackend && !requested.status().available) {
            mutableState.update { it.copy(testMessage = failure(requested.status().code ?: TOUCH_TEST_FAILED)) }
            return
        }
        if (!before.supported || before.size.orientation != layout.orientation) {
            mutableState.update { it.copy(testMessage = Notice(TOUCH_TEST_ORIENTATION)) }
            return
        }
        mutableState.update { it.copy(testing = true, hitTarget = null, hitMessage = Notice(TOUCH_TEST_WAIT)) }
        testJob = viewModelScope.launch {
            try {
                val inputBackend = if (requested === rootBackend && !rootBackend.checkAccessForUse().available) {
                    if (!accessibilityBackend.status().available) {
                        mutableState.update { it.copy(testMessage = failure(rootBackend.status().code ?: TOUCH_TEST_FAILED)) }
                        return@launch
                    }
                    accessibilityBackend
                } else requested
                for (seconds in 3 downTo 1) {
                    mutableState.update { it.copy(testMessage = Notice(TOUCH_TEST_COUNTDOWN, listOf(seconds, target.label))) }
                    delay(1_000)
                }
                if (repository.load() != layout || rootBackend.releaseUncertain || overlayTesting ||
                    !currentPlaybackControls().canStart || state.value.selectedBackend != requested.name) {
                    mutableState.update { it.copy(testMessage = failure(TOUCH_TEST_CHANGED)) }
                    return@launch
                }
                if (currentDisplay() != before) {
                    mutableState.update { it.copy(testMessage = Notice(TOUCH_TEST_DISPLAY_CHANGED)) }
                    return@launch
                }
                val result = inputBackend.tap(Coordinates.toScreen(target.position, before.size))
                refreshBackends()
                mutableState.update { it.copy(testMessage = when (result) {
                    TapResult.Completed -> if (inputBackend.name == "Root") Notice(TOUCH_TEST_ROOT_DISPATCHED)
                        else Notice(TOUCH_TEST_SYSTEM_DONE)
                    TapResult.Cancelled -> Notice(TOUCH_TEST_SYSTEM_CANCELLED)
                    TapResult.Rejected -> Notice(TOUCH_TEST_SYSTEM_REJECTED)
                    TapResult.TimedOut -> Notice(TOUCH_TEST_SYSTEM_TIMEOUT)
                    TapResult.Busy -> Notice(TOUCH_TEST_SYSTEM_BUSY)
                    is TapResult.Unavailable -> failure(TOUCH_TEST_FAILED)
                    is TapResult.InvalidPoint -> failure(TOUCH_TEST_FAILED)
                }) }
                // Leave the receiving canvas unobstructed through the UP event.
                delay(350)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(testMessage = failure(TOUCH_TEST_FAILED)) }
            } finally {
                mutableState.update { it.copy(testing = false) }
            }
        }
    }

    fun recordHit(targetId: String?) {
        if (state.value.testing) mutableState.update {
            it.copy(hitTarget = targetId, hitMessage = Notice(TOUCH_TEST_MISSED))
        }
    }

    fun cancelTest() {
        if (state.value.testing) {
            testJob?.cancel()
            mutableState.update { it.copy(testMessage = Notice(TOUCH_TEST_CANCELLED)) }
        }
        testJob = null
    }
}

