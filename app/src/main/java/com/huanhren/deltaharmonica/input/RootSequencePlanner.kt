package com.huanhren.deltaharmonica.input

import com.huanhren.deltaharmonica.model.ScreenPoint
import com.huanhren.deltaharmonica.playback.PlaybackPlan
import com.huanhren.deltaharmonica.playback.ROOT_STROKE_DISPATCH_MARGIN_MS

/** Builds the whole input timeline before the first finger goes down. */
internal object RootSequencePlanner {
    fun build(
        plan: PlaybackPlan,
        points: Map<String, ScreenPoint>,
        checkActive: () -> Unit = {},
    ): List<RootSequenceStep> {
        val timing = requireNotNull(plan.rootTiming)
        require(plan.fatalErrors.isEmpty() && plan.events.isNotEmpty())
        var previous: RootSequenceStep? = null
        return plan.events.mapIndexed { index, item ->
            if (index % 1024 == 0) checkActive()
            val note = requireNotNull(points[item.event.noteKeyId]) { "音键校准缺失" }
            val key = item.noteKeyIndex ?: item.event.noteKeyId.removePrefix("NOTE_").toIntOrNull()?.minus(1)
            val strokes = buildList {
                fun control(id: String, target: RootInputTarget) {
                    val point = requireNotNull(points[id]) { "$id 校准缺失" }
                    add(RootStroke(point.x, point.y, size * timing.controlSlotMs, timing.controlHoldMs,
                        target, lastIndex.takeIf { it >= 0 }))
                }
                if (item.regionSwitch) control("REGION_${item.event.pitchRegion.name}",
                    RootInputTarget.region(item.event.pitchRegion))
                if (item.semitoneSwitch) control("SEMITONE_TOGGLE", RootInputTarget.SEMITONE)
                add(RootStroke(note.x, note.y, size * timing.controlSlotMs, item.predictedEndMs - item.predictedStartMs,
                    RootInputTarget.note(requireNotNull(key) { "音键槽位缺失" }), lastIndex.takeIf { it >= 0 }))
            }
            val setup = strokes.last().startMs
            val gap = if (index == 0) 0L else timing.gapBeforeControls(
                plan.events[index - 1].event.noteKeyId == item.event.noteKeyId,
                setup - strokes.lastIndex * ROOT_STROKE_DISPATCH_MARGIN_MS,
            )
            RootSequenceStep(item.predictedStartMs, strokes, gap, timing.maxDownLatenessMs, item.sourceIndex).also {
                require(RootInputConstraints.accepts(strokes) && RootInputConstraints.follows(it, previous)) {
                    "Root 触控时间线冲突（音符 ${item.sourceIndex + 1}）"
                }
                previous = it
            }
        }
    }
}
