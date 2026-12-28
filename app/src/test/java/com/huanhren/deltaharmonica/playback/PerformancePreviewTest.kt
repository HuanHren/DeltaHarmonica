package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlin.math.sqrt

class PerformancePreviewTest {
    private val layout = DefaultLayouts.create(1)
    private val script = PerformanceScript(2, layout.profile!!.id, ScriptConverter.fingerprint(layout.profile, layout),
        "preview", 0, MonophonyPolicy.HIGHEST_NOTE, false,
        List(3) { ScriptEvent(100L + 400L * it, 400, 62, "NOTE_2", Region.NATURAL, false) },
        provenance = ScriptProvenance("CLEAN", emptyList(), 0, 0))

    private fun performance(speed: Double) = requireNotNull(PreviewScore.performance(script, null,
        PerformanceSettings(speed, Region.LOW, true, root = true, optimized = true), start = 1, count = 2))

    @Test fun selectedSourceIndicesAndActualKeyWindowsUseTheSameDeviceClockAsAudio() {
        val score = performance(2.0)
        assertEquals(listOf(1,2), score.plan.events.map { it.sourceIndex })
        assertEquals(listOf(176L,376L), score.notes.map { it.startTimeMs })
        assertEquals(listOf(150L,200L), score.notes.map { it.durationMs })
        assertEquals(576L, score.duration)
        assertNull(score.at(175))
        assertEquals(Region.NATURAL, score.controlAt(0)?.region)
        assertNull(score.controlAt(44))
        assertEquals(false, score.controlAt(88)?.semitone)
        assertNull(score.controlAt(132))
        assertNull(score.controlAt(326))
        assertEquals(1, score.plannedAt(176)?.sourceIndex)
        assertNull(score.at(326))
        assertEquals(2, score.plannedAt(376)?.sourceIndex)
        assertNull(score.at(576))
        val pcm = ReedPcm(score, 0, score.duration, 40)
        assertEquals(27648L, pcm.scoreFrames)
        assertEquals(376L, pcm.position(18048L + LOOKAHEAD))
        val data = ShortArray(pcm.frames.toInt())
        pcm.render(data, 0)
        assertTrue(data.indexOfFirst { it.toInt() != 0 } in 8736..8784)
        assertTrue(data.indexOfLast { it.toInt() != 0 } > 27648 + LOOKAHEAD + 400 * 48)
        val segment = ReedPcm(score, 200, 326, 40)
        assertEquals(6048L, segment.scoreFrames)
        assertEquals(326L, segment.position(segment.frames))
        val original = requireNotNull(PreviewScore.prepare(script, null, false))
        assertEquals(1300L, original.duration)
        assertEquals(31200L, ReedPcm(original, 0, original.duration, 40).scoreFrames)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun replanKeepsTheSameNoteAndSelectionAndResumeRestoresRelease() = runTest {
        class Output : PreviewOutput {
            override var head = 0L
            var count = 0
            var sounded = false
            override fun write(pcm: ShortArray, offset: Int, size: Int): Int {
                sounded = sounded || (count < 1440 && (offset until offset + size).any { pcm[it].toInt() != 0 })
                count += size
                return size
            }
            override fun start(short: Boolean) = Unit
            override fun close() = Unit
        }
        val outputs = mutableListOf<Output>()
        val player = PreviewPlayer({ Output().also(outputs::add) }, StandardTestDispatcher(testScheduler))
        try {
            player.load(performance(2.0), 2.0)
            player.select(176, 576)
            player.seek(251)
            player.toggle()
            runCurrent()
            player.load(performance(1.0), 1.0)
            runCurrent()
            val s = player.state.value
            assertEquals(PreviewMode.PLAYING, s.mode)
            assertEquals(176L, s.start)
            assertEquals(976L, s.end)
            assertEquals(351L, s.position)
            player.seek(540)
            runCurrent()
            assertTrue(outputs.last().sounded)
            player.seek(956)
            runCurrent()
            val last = outputs.last()
            repeat(3) { last.head = last.count.toLong(); advanceTimeBy(10) }
            assertEquals(976L, player.state.value.position)
            player.pause()
            player.toggle()
            runCurrent()
            assertEquals(976L, player.state.value.position)
            assertTrue(outputs.last().sounded)
            repeat(8) { outputs.last().head = outputs.last().count.toLong(); advanceTimeBy(10) }
            assertTrue(outputs.last().count < 350 * 48)
            assertEquals(PreviewMode.IDLE, player.state.value.mode)
        } finally {
            player.release()
        }
    }

    @Test fun uncalibratedDefaultMappingIsAudibleWithoutAcceptingForeignLayouts() {
        val unmappedLayout = script.copy(profileFingerprint = ScriptConverter.fingerprint(layout.profile!!))
        val settings = PerformanceSettings(1.0, Region.NATURAL, false, root = true, optimized = true)
        val preview = requireNotNull(PreviewScore.performance(unmappedLayout, null, settings))
        assertTrue(preview.assumedSetup)
        assertFalse(preview.plan.isPlayableSelection(3))
        assertEquals(listOf(350L, 350L, 400L), preview.notes.map { it.durationMs })
        assertNull(PreviewScore.performance(script.copy(profileFingerprint = "other"), null, settings))
        assertNull(PreviewScore.performance(script, null, settings.copy(semitone = true, skipSemitone = true)))
        assertNull(PreviewScore.performance(script, null, settings, count = 0))
    }

    @Test fun accessibilitySimulationReflectsSerialFallbackAndMinimumTouch() {
        val source = script.copy(events = listOf(
            ScriptEvent(0, 20, 75, "NOTE_2", Region.HIGH, true),
            ScriptEvent(60, 120, 75, "NOTE_2", Region.HIGH, true)))
        val settings = PerformanceSettings(1.0, Region.NATURAL, false, root = false,
            optimized = true, minimumTouchMs = 90, combined = true)
        val preview = requireNotNull(PreviewScore.performance(source, layout, settings))
        assertFalse(preview.plan.combined)
        assertEquals(listOf(560L, 680L), preview.notes.map { it.startTimeMs })
        assertEquals(listOf(90L, 120L), preview.notes.map { it.durationMs })
        assertEquals(800L, preview.duration)
    }

    @Test fun heldNotesRisePromptlyButVeryShortStrokesHaveLessEnergyAfterRelease() {
        fun render(pitch: Int, ms: Int): DoubleArray {
            val engine = MelodicaAudioEngine(12345)
            engine.noteOn(pitch, hold = ms * 48L)
            repeat(LOOKAHEAD) { engine.sample() }
            return DoubleArray(310 * 48) { engine.sample() }
        }
        fun DoubleArray.rms(start: Int, end: Int) =
            sqrt((start*48 until end*48).sumOf { this[it] * this[it] } / ((end-start)*48))
        val long = (48..85).map { render(it, 500) }
        val short = (48..85).map { render(it, 50) }
        val attacks = long.map { it.rms(0, 20) / it.rms(140, 200) }.sorted()
        val releases = short.indices.map { short[it].rms(60, 100) / long[it].rms(140, 200) }.sorted()
        assertTrue("attack=" + attacks[19], attacks[19] in .21.. .40)
        assertTrue("release=" + releases[19], releases[19] in .29.. .49)
    }

    @Test fun performanceFadesBeforeRestrikeButKeepsLastDecayAndSelectionTail() {
        val score = performance(1.0)
        val second = score.notes.last().startTimeMs
        fun render(from: Long, until: Long): ShortArray {
            val pcm = ReedPcm(score, from, until, 20, selectionStart = 0)
            return ShortArray(pcm.frames.toInt()).also { pcm.render(it, 0) }
        }
        fun ShortArray.level(start: Long, end: Long) =
            sqrt((start.toInt() * 48 until end.toInt() * 48).map {
                val sample = this[it + LOOKAHEAD].toDouble()
                sample * sample
            }.average())
        val full = render(0, score.duration)
        val isolated = render(0, second)
        val steady = full.level(second - 125, second - 85)
        assertTrue(steady > 150)
        val before = full.level(second - 30, second - 5)
        assertTrue("retrigger level ${before / steady}", before < .15 * steady)
        assertTrue(isolated.level(second - 30, second - 5) > .5 * steady)
        assertTrue(full.level(second + 70, second + 120) > .6 * steady)
        assertTrue(full.level(score.duration + 70, score.duration + 120) > .4 * steady)
        val seek = render(second - 38, score.duration)
        assertTrue(seek.level(10, 30) < .2 * steady)
        assertTrue(seek.level(100, 160) > .5 * steady)
    }
}
