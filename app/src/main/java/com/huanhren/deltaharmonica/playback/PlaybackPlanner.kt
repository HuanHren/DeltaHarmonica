package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.message.*

import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.input.MAX_GESTURE_DURATION_MS

data class PlannedEvent(val sourceIndex: Int, val requestedStartMs: Long, val predictedStartMs: Long, val predictedEndMs: Long,
    val regionSwitch: Boolean, val semitoneSwitch: Boolean, val event: ScriptEvent, val noteKeyIndex: Int? = null,
    val recoverableHoldMs: Long = 0) {
    internal fun sourcePitch(script: PerformanceScript): Int {
        val source = script.events[sourceIndex]
        return (source.beforeOctave ?: source.midiNote) - script.transpose
    }
}
data class PlaybackPlan(val events: List<PlannedEvent>, val regionSwitches: Int, val semitoneSwitches: Int,
    val estimatedTotalMs: Long, val warnings: List<String>, val fatalErrors: List<String>, val controlGestureMs: Long, val settlingMs: Long, val combined: Boolean = false,
    val minimumTouchMs: Long = 1, val extendedNotes: Int = 0, val combinedLeadMs: Long = 40, val gestureOverheadMs: Long = 30,
    val rootTiming: RootPlaybackTiming? = null, val shortenedNotes: Int = 0, val rootPreRollMs: Long = 0,
    val rootTimingConflicts: List<RootTimingConflict> = emptyList(), val skipSemitone: Boolean = false,
    val adjustedSemitoneNotes: Int = 0,
    val errors: List<AppError> = emptyList(),
    val notices: List<AppMessage> = emptyList()) {
    // Evaluate while planning on the worker, not while arming the overlay on the main thread.
    internal val hasConcurrentControls = combined && events.any { it.regionSwitch && it.semitoneSwitch }

    internal fun isPlayableSelection(sourceCount: Int): Boolean =
        !hasConcurrentControls && events.isNotEmpty() && fatalErrors.isEmpty() && events.size == sourceCount &&
            adjustedSemitoneNotes in 0..sourceCount &&
            (if (skipSemitone) semitoneSwitches == 0 else adjustedSemitoneNotes == 0)
}

/** A note whose score timing had to change to fit the physical Root touch constraints. */
data class RootTimingConflict(
    val sourceIndex: Int,
    val availableMs: Long,
    val requiredMs: Long,
    val constraint: Constraint,
    val repeatedKey: Boolean = false,
    val controlSetupMs: Long = 0,
) {
    enum class Constraint { NOTE_HOLD, TRANSITION }

    internal val deficitMs: Long get() = requiredMs - availableMs
}

object PlaybackPlanner {
    /** Real input must never overlap region and semitone controls. Recalculate the full timing
     * budget before confirmation so the user's estimate matches the actual dispatch mode. */
    internal fun planForPerformance(
        script: PerformanceScript, layout: InstrumentLayout, initialRegion: Region?, initialSemitone: Boolean?,
        start: Int, count: Int, speed: Double, controlMs: Long = 150, settleMs: Long = 100,
        combined: Boolean = false, minimumTouchMs: Long = 1, combinedLeadMs: Long = 40,
        gestureOverheadMs: Long = 30, rootTiming: RootPlaybackTiming? = null,
        skipSemitone: Boolean = false, checkActive: () -> Unit = {},
    ): PlaybackPlan {
        fun build(useCombined: Boolean) = plan(script, layout, initialRegion, initialSemitone, start, count,
            speed, controlMs, settleMs, useCombined, minimumTouchMs, combinedLeadMs, gestureOverheadMs,
            rootTiming, skipSemitone, checkActive)
        val requested = build(combined)
        if (!requested.hasConcurrentControls || requested.fatalErrors.isNotEmpty()) return requested
        val separate = build(false)
        return separate.copy(notices = listOf(Notice(MessageCode.PLAN_SPLIT)) + separate.notices, warnings =
            listOf("曲中需要同时切换音区和半音，已按分离手势重新计算本次演奏时间") + separate.warnings)
    }

    // On Android 16 the game samples for these pitches were consistently weaker at 45 ms.
    private val measuredDeltaHoldMs = mapOf(50 to 65L, 51 to 65L, 53 to 90L)

    fun mappedEventCount(script: PerformanceScript, layout: InstrumentLayout): Int {
        val profile=layout.profile ?: return 0
        if (!ScriptConverter.matchesProfile(script,profile,layout)) return 0
        val keys = PlaybackMapping.noteKeys(layout)
        return script.events.count { PlaybackMapping.isMapped(it, profile, keys) }
    }
    /** Conservative placeholders, not measured device latency. Explicitly stretch, never silently skip notes. */
    fun plan(script: PerformanceScript, layout: InstrumentLayout, initialRegion: Region?, initialSemitone: Boolean?,
             start: Int, count: Int, speed: Double, controlMs: Long = 150, settleMs: Long = 100, combined: Boolean = false,
             minimumTouchMs: Long = 1, combinedLeadMs: Long = 40, gestureOverheadMs: Long = 30,
             rootTiming: RootPlaybackTiming? = null, skipSemitone: Boolean = false,
             checkActive: () -> Unit = {}): PlaybackPlan {
        checkActive()
        require(count in 1..100_000 && start >= 0 && start.toLong() + count <= script.events.size)
        val speedStep = PlaybackSpeed.step(speed)
        require(controlMs in 1..2000 && settleMs in 0..2000)
        require(minimumTouchMs in 1..500)
        require(combinedLeadMs in 0..79)
        require(gestureOverheadMs in 0..500)
        require(rootTiming == null || !combined)
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val notices = mutableListOf<AppMessage>()
        val failures = mutableListOf<AppError>()
        fun warn(log: String, code: MessageCode, vararg args: Any) {
            warnings.add(log)
            notices.add(Notice(code, args.toList()))
        }
        fun reject(log: String, code: MessageCode, vararg args: Any) {
            errors.add(log)
            failures.add(failure(code, *args))
        }
        val profile = layout.profile
        if (script.schemaVersion !in 1..2) reject("不支持的脚本版本", MessageCode.PLAYER_ERROR_SCRIPT_VERSION)
        if (profile == null || !ScriptConverter.matchesProfile(script,profile,layout)) reject("乐器配置或键位映射不匹配", MessageCode.PLAYER_ERROR_PROFILE)
        if (initialSemitone == null) reject("半音状态未知，请先确认游戏中的半音开关", MessageCode.PLAYER_ERROR_SEMITONE)
        if (skipSemitone && initialSemitone == true) reject("请在游戏内关闭半音并重新同步", MessageCode.PLAYER_ERROR_SKIP_SEMITONE_SYNC)
        if (layout.referenceDisplay == null) reject("布局没有已校准的参考屏幕", MessageCode.PLAYER_ERROR_LAYOUT_REFERENCE)
        if (script.schemaVersion == 1 || script.provenance == null) { warn("旧脚本的转换历史未知，需重新转换", MessageCode.PLAYER_ERROR_LEGACY_SCRIPT); reject("无法验证旧脚本是否存在未映射音符", MessageCode.PLAYER_ERROR_LEGACY_MAPPING) }
        script.provenance?.let { p ->
            warnings.addAll(p.warnings)
            if (p.importStatus != "CLEAN") warn("MIDI 导入状态：${p.importStatus}；请检查来源警告", MessageCode.PLAN_STATUS, p.importStatus)
            if (p.discardedMs > 0) warn("单音化裁剪 ${p.discardedMs} ms", MessageCode.IMPORT_WARNING_SHORTENED, p.discardedMs)
            if (p.unmappedCount > 0) reject("脚本有 ${p.unmappedCount} 个未映射音符，不能真实播放", MessageCode.SCORE_UNMAPPED, p.unmappedCount)
        }
        if (!script.mappingVerified) warn("音高映射未经实机验证", MessageCode.PLAYER_ERROR_MAPPING_UNVERIFIED)
        if (combined) warn("组合触摸的游戏生效顺序尚需实机验证；请先试听并核对音高", MessageCode.PLAYER_ERROR_COMBINED_UNVERIFIED)
        if (rootTiming != null) warn("Root 连续触控使用待实测的 Android 时序，请先试听并核对音高与节奏", MessageCode.PLAN_ROOT)
        val validScript = runCatching { ScriptCodec.validate(script) }.isSuccess
        if (!validScript) reject("脚本数据无效", MessageCode.PLAYER_ERROR_SCRIPT_DATA)
        checkActive()
        // Reject extreme values before subtraction, scaling, or accumulating durations can overflow.
        // The bound reserves ample headroom for all 100,000 control and gesture durations.
        val timeLimit = Long.MAX_VALUE / 8
        val unsafeTime = validScript && (script.events.any { it.startTimeMs > timeLimit || it.durationMs > timeLimit } ||
            PlaybackSpeed.scale(script.events.last().startTimeMs, speedStep) > timeLimit)
        if (unsafeTime) reject("脚本时间超出安全计算范围，请重新转换", MessageCode.PLAN_TIME)
        if (unsafeTime || !validScript)
            return PlaybackPlan(emptyList(),0,0,0,warnings.distinct(),errors.distinct(),controlMs,settleMs,combined,minimumTouchMs,0,combinedLeadMs,gestureOverheadMs,rootTiming,
                skipSemitone = skipSemitone, errors = failures.distinct(), notices = notices.distinct())
        val targetById = layout.targets.associateBy { it.id }
        val noteKeys = PlaybackMapping.noteKeys(layout)
        val firstInvalid = script.events.indexOfFirst { !PlaybackMapping.isMapped(it, profile, noteKeys) }
        if (firstInvalid >= 0) reject("脚本第 ${firstInvalid+1} 个事件的目标或音高映射无效", MessageCode.PLAN_EVENT, firstInvalid + 1)
        val original = script.events.subList(start, start + count)
        val naturalPitches = if (skipSemitone && profile != null) {
            profile.pitches.values.flatMap { pitches -> noteKeys.values.mapNotNull(pitches::getOrNull) }.toSet()
        } else emptySet()
        var adjusted = 0
        val pitches = original.mapIndexed { index, event ->
            if (index % 1024 == 0) checkActive()
            // A mapped semitone raises its base key by exactly one. Prefer an exact natural
            // fingering anywhere on the layout, otherwise use that same key without the toggle.
            if (skipSemitone && event.semitoneEnabled && event.midiNote !in naturalPitches &&
                event.midiNote - 1 in naturalPitches && PlaybackMapping.isMapped(event, profile, noteKeys)) {
                adjusted++
                event.midiNote - 1
            } else event.midiNote
        }
        val base = original.first().startTimeMs
        val planningSemitone = if (skipSemitone) false else initialSemitone
        var currentRegion = initialRegion; var currentSemi = planningSemitone; var cursor=0L; var nr=0; var ns=0
        val requestedStarts = LongArray(original.size) {
            PlaybackSpeed.scale(original[it].startTimeMs - base, speedStep)
        }
        // Rounding both edges on one clock preserves a shared note-off/next note-on boundary.
        val requestedHolds = LongArray(original.size) { index ->
            val event = original[index]
            PlaybackSpeed.scale(event.startTimeMs - base + event.durationMs, speedStep) - requestedStarts[index]
        }
        val baseMinimumHold = rootTiming?.minNoteHoldMs ?: minimumTouchMs
        val useMeasuredHolds = rootTiming != null && profile != null && DefaultProfiles.delta().let {
            it.id == profile.id && it.pitches == profile.pitches
        }
        fun minimumHoldAt(index: Int): Long = if (useMeasuredHolds) {
            maxOf(baseMinimumHold, measuredDeltaHoldMs[pitches[index]] ?: baseMinimumHold)
        } else baseMinimumHold

        val keys = noteKeys.toSortedMap().entries.distinctBy { it.value }.associate { (id, key) -> key to id }
        val rootTransition: ((Int?, Int, PitchChoice?, PitchChoice) -> Long)? = rootTiming?.let { timing ->
            { previousIndex, index, previous, next ->
                val previousRegion = previous?.region ?: initialRegion
                val previousSemi = previous?.semitone ?: planningSemitone
                val setup = (if (previousRegion != next.region) timing.controlSlotMs else 0L) +
                    (if (previousSemi != next.semitone) timing.controlSlotMs else 0L)
                // An exact-pitch alternative may move a switch from a short note into a sustain.
                // Even all ties combined must never outweigh one millisecond of the primary cost.
                val scale = if (timing.optimized) count + 1L else 1L
                if (previousIndex == null) setup * scale else {
                    val available = requestedStarts[index] - requestedStarts[previousIndex]
                    val availableHold = available - setup - timing.plannedGap(previous?.keyIndex == next.keyIndex, setup)
                    val minimumHold = minimumHoldAt(previousIndex)
                    val preferredHold = requestedHolds[previousIndex]
                        .coerceIn(minimumHold, MAX_GESTURE_DURATION_MS)
                    val delay = (minimumHold - availableHold).coerceAtLeast(0L)
                    val clipped = (preferredHold - maxOf(availableHold, minimumHold)).coerceAtLeast(0L)
                    val severe = timing.optimized && clipped * 2 > preferredHold
                    (delay * 2 + clipped) * scale + if (severe) 1 else 0
                }
            }
        }
        val choices = profile?.let {
            PitchMapper.optimize(it, pitches, initialRegion, planningSemitone,
                keys.keys, checkActive, allowSemitone = !skipSemitone, transitionDelayMs = rootTransition)
        }
        var extendedNotes = 0
        var preRoll = 0L
        var blockedTransitions = 0
        var blockedRepeats = 0
        var blockedControlChanges = 0
        val rootConflicts = mutableListOf<RootTimingConflict>()
        var largestDeficit: RootTimingConflict? = null
        val plans = ArrayList<PlannedEvent>(original.size)
        original.forEachIndexed { index, event ->
            if (index % 1024 == 0) checkActive()
            val sourceIndex = start + index
            val choice = choices?.get(index)
            val keyId = choice?.let { keys.getValue(it.keyIndex) }
            val e = if (choice == null || (event.midiNote == pitches[index] && event.noteKeyId == keyId && event.pitchRegion == choice.region &&
                    event.semitoneEnabled == choice.semitone)) event
                else event.copy(midiNote = pitches[index], noteKeyId = requireNotNull(keyId),
                    pitchRegion = choice.region, semitoneEnabled = choice.semitone)
            val target = targetById[e.noteKeyId]
            if ((skipSemitone && e.semitoneEnabled) || !PlaybackMapping.isMapped(e, profile, noteKeys))
                reject("事件 ${sourceIndex+1} 的目标或音高映射无效", MessageCode.PLAN_EVENT, sourceIndex + 1)
            val changeRegion=currentRegion != e.pitchRegion; val changeSemi=currentSemi != e.semitoneEnabled
            val regionTarget = if (changeRegion) targetById["REGION_${e.pitchRegion.name}"] else null
            val semiTarget = if (changeSemi) targetById["SEMITONE_TOGGLE"] else null
            if (changeRegion) {
                nr++
                if (regionTarget?.type != TargetType.REGION) reject("音区目标缺失：${e.pitchRegion}", MessageCode.PLAN_MISSING)
            }
            if (changeSemi) {
                ns++
                if (semiTarget?.type != TargetType.TOGGLE) reject("半音目标缺失", MessageCode.PLAN_MISSING)
            }
            // Rechecking a serial fallback must retain the same calibration checks.
            if (target != null && (target.position == regionTarget?.position ||
                    target.position == semiTarget?.position ||
                    (regionTarget != null && regionTarget.position == semiTarget?.position))) {
                reject("事件 ${sourceIndex+1} 的触摸目标重合，请重新校准", MessageCode.PLAN_COINCIDENT, sourceIndex + 1)
            }
            val requested = requestedStarts[index]
            val minHold = minimumHoldAt(index)
            val scaledDuration = requestedHolds[index]
            if (scaledDuration < minHold) {
                extendedNotes++
                if (rootTiming != null) {
                    rootConflicts.add(RootTimingConflict(sourceIndex, scaledDuration, minHold,
                        RootTimingConflict.Constraint.NOTE_HOLD))
                }
            }
            val duration=scaledDuration.coerceAtLeast(minHold)
            val maxDuration=MAX_GESTURE_DURATION_MS - if(combined && (changeRegion || changeSemi)) combinedLeadMs else 0
            if (duration !in 1..maxDuration) reject("事件 ${sourceIndex+1} 时长 $duration ms 超出手势范围，最大 $maxDuration ms", MessageCode.PLAN_DURATION, sourceIndex + 1, duration, maxDuration)
            val before = when {
                rootTiming != null -> (if (changeRegion) rootTiming.controlSlotMs else 0L) +
                    (if (changeSemi) rootTiming.controlSlotMs else 0L)
                combined -> if (changeRegion || changeSemi) combinedLeadMs else 0L
                else -> (if (changeRegion) controlMs + settleMs + gestureOverheadMs else 0L) +
                    (if (changeSemi) controlMs + settleMs + gestureOverheadMs else 0L)
            }
            if (rootTiming != null && index == 0) preRoll = (before - requested).coerceAtLeast(0L)
            val desired = requested + preRoll
            if (rootTiming != null && index > 0) {
                val previous = plans.last()
                val sameKey = previous.event.noteKeyId == e.noteKeyId
                val gap = rootTiming.plannedGap(sameKey, before)
                val available = requested - previous.requestedStartMs
                val previousMinHold = minimumHoldAt(index - 1)
                val required = previousMinHold + before + gap
                if (available < required) {
                    val conflict = RootTimingConflict(sourceIndex, available, required,
                        RootTimingConflict.Constraint.TRANSITION, repeatedKey = sameKey, controlSetupMs = before)
                    rootConflicts.add(conflict)
                    blockedTransitions++
                    if (sameKey) blockedRepeats++
                    if (before > 0L) blockedControlChanges++
                    if (conflict.deficitMs > (largestDeficit?.deficitMs ?: 0L)) {
                        largestDeficit = conflict
                    }
                }
                val end = minOf(previous.predictedEndMs, maxOf(previous.predictedStartMs + previousMinHold, desired - before - gap))
                if (end < previous.predictedEndMs) {
                    plans[index - 1] = previous.copy(predictedEndMs = end)
                }
                cursor = end + gap
            }
            val begin=maxOf(desired,cursor+before); val end=begin+duration.coerceAtMost(MAX_GESTURE_DURATION_MS)
            cursor = if (rootTiming != null) end
                else (if (combined && (changeRegion || changeSemi)) maxOf(end,begin+80-combinedLeadMs) else end) + gestureOverheadMs
            currentRegion=e.pitchRegion; currentSemi=e.semitoneEnabled
            plans.add(PlannedEvent(sourceIndex,requested,begin,end,changeRegion,changeSemi,e,noteKeys[e.noteKeyId]))
        }
        // Missing calibration can still yield an offline projection. Keep all preflight
        // errors intact and avoid multiplying invalid, oversized durations during recovery.
        if (rootTiming?.optimized == true && requestedHolds.all { it <= MAX_GESTURE_DURATION_MS }) {
            RootHoldRecovery.apply(plans, requestedHolds, rootTiming, preRoll, ::minimumHoldAt, checkActive)
        }
        // Derive diagnostics from the final timeline used by both preview and dispatch.
        var advancedCount = 0
        var maxAdvance = 0L
        var delayedCount = 0
        var maxDelay = 0L
        var shortenedNotes = 0
        var shortenedMs = 0L
        plans.forEachIndexed { index, item ->
            if (index % 1024 == 0) checkActive()
            val delay = item.predictedStartMs - preRoll - item.requestedStartMs
            if (delay < 0) {
                advancedCount++
                maxAdvance = maxOf(maxAdvance, -delay)
            }
            if (delay > 0) {
                delayedCount++
                maxDelay = maxOf(maxDelay, delay)
            }
            if (rootTiming != null) {
                val loss = minOf(requestedHolds[index], MAX_GESTURE_DURATION_MS) -
                    (item.predictedEndMs - item.predictedStartMs)
                if (loss > 0) {
                    shortenedNotes++
                    shortenedMs += loss
                }
            }
        }
        if (advancedCount > 0) warn("连续切换前有 $advancedCount 个音提前，最多 $maxAdvance ms",
            MessageCode.PLAN_ADVANCED, advancedCount, maxAdvance)
        if (delayedCount > 0) warn("时间预算不足，$delayedCount 个事件需延迟，最大预计延迟 $maxDelay ms", MessageCode.PLAN_DELAYED, delayedCount, maxDelay)
        if (rootTiming != null) {
            val originalEnd = requestedStarts.last() + requestedHolds.last()
            val stretch = (cursor - preRoll - originalEnd).coerceAtLeast(0L)
            if (preRoll > 0) warn("首音前预留 $preRoll ms 切换控制状态", MessageCode.PLAN_PREROLL, preRoll)
            largestDeficit?.let { worst ->
                warn("Root 有 $blockedTransitions 处起音间隔不足，涉及同键 $blockedRepeats 处、控制切换 $blockedControlChanges 处。" +
                    "第 ${worst.sourceIndex + 1} 个音符的起音间隔最紧，原谱仅给 ${worst.availableMs} ms，至少需要 ${worst.requiredMs} ms", MessageCode.PLAN_CONFLICTS, blockedTransitions, blockedRepeats, blockedControlChanges, worst.sourceIndex + 1, worst.availableMs, worst.requiredMs)
            }
            if (stretch > 0L) warn("Root 预计比所选速度的原谱延长 $stretch ms", MessageCode.PLAN_STRETCH, stretch)
            if (stretch > maxOf(2_000L, originalEnd * 2L)) {
                reject("当前速度的触控量超出时序预算，请降低倍速或换用较稀疏的曲谱", MessageCode.PLAN_BUDGET)
            }
        }
        if (rootTiming == null && gestureOverheadMs > 0) warn("每次手势额外预留 ${gestureOverheadMs} ms（估算，非设备实测）；休止时间可吸收，实际节奏可能变慢", MessageCode.PLAN_OVERHEAD, gestureOverheadMs)
        if (extendedNotes > 0) {
            val holdConflicts = rootConflicts.asSequence().filter { it.constraint == RootTimingConflict.Constraint.NOTE_HOLD }
            val examples = holdConflicts.take(4).joinToString("、") { (it.sourceIndex + 1).toString() }
            val indices = if (examples.isEmpty()) "" else "（音符序号示例：$examples）"
            val limits = holdConflicts.map { it.requiredMs }.toSortedSet().ifEmpty { sortedSetOf(baseMinimumHold) }
                .joinToString("/")
            val floor = if (limits == "$baseMinimumHold") "最短触摸" else "最低按住时长"
            warn("$extendedNotes 个短音按$floor $limits ms 延长$indices；后续音符可能推迟", MessageCode.PLAN_EXTENDED, extendedNotes, limits)
        }
        if (shortenedNotes > 0) warn("$shortenedNotes 个音符为后续控制或重触发缩短，共 $shortenedMs ms", MessageCode.PLAN_SHORTENED, shortenedNotes, shortenedMs)
        val unverifiedShort = plans.count { it.predictedEndMs - it.predictedStartMs < 150L }
        if (unverifiedShort > 0) warn("$unverifiedShort 个音符短于此前已验证的 150 ms，真实响应尚未验证", MessageCode.PLAN_UNVERIFIED, unverifiedShort)
        return PlaybackPlan(plans, nr, ns, cursor, warnings.distinct(), errors.distinct(),
            rootTiming?.controlHoldMs ?: controlMs, rootTiming?.let { it.controlSlotMs - it.controlHoldMs } ?: settleMs,
            combined, baseMinimumHold, extendedNotes, combinedLeadMs, if (rootTiming == null) gestureOverheadMs else 0,
            rootTiming, shortenedNotes, preRoll, rootConflicts, skipSemitone, adjusted, failures.distinct(), notices.distinct())
    }

}
