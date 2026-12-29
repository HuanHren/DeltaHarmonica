package com.huanhren.deltaharmonica

import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.*
import com.huanhren.deltaharmonica.ui.theme.DeltaTheme
import com.huanhren.deltaharmonica.ui.theme.ThemeMode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VisualPreviewDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun performanceSwitchReplansSelectionWithoutPlayingOrInjecting() = withIsolatedActivity {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as IsolatedTestApplication
        val w = app.model.midiWorkspace
        val layout = DefaultLayouts.create()
        val report = ScriptConverter.convertTrack(List(10) { MidiNote(it * 400L, 400, 62, 90, 0) },
            "repeat.mid", 0, MonophonyPolicy.HIGHEST_NOTE, 0, layout.profile!!, layout,
            ScriptTiming(480, emptyList(), emptyList()))
        val state = w.preview.state
        val prior = w.report
        val priorId = w.songId
        val priorSpeed = w.speed
        val priorRange = w.range
        val priorTiming = w.optimizeRoot
        val priorSimulation = w.simulatePerformance
        try {
            instrumentation.runOnMainSync {
                w.songId = "repeat"
                w.report = report
                w.speed = 1.0
                w.range = PlaybackRange.FIRST_8
                w.simulatePerformance = false
                w.optimizeRoot = true
                w.invalidatePreview()
            }
            compose.waitForTag("nav/player").performClick()
            compose.waitForTag("preview/open").performScrollTo().performClick()
            compose.waitUntil(5000) { state.value.score?.duration == 4000L }
            val simulation = compose.waitForTag("preview/performance").performScrollTo()
            val rootTiming = compose.waitForTag("preview/root-timing").performScrollTo()
            assertTrue(simulation.fetchSemanticsNode().positionInRoot.y < rootTiming.fetchSemanticsNode().positionInRoot.y)
            simulation.performScrollTo().performClick()
            compose.waitUntil(5000) { state.value.score?.simulation != null }
            val score = requireNotNull(state.value.score)
            assertTrue(score.assumedSetup)
            assertEquals(8, score.notes.size)
            assertEquals(350L, score.notes.first().durationMs)
            compose.waitForTag("preview/roll").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("preview/roll").performSemanticsAction(SemanticsActions.SetProgress) {
                assertTrue(it(400f))
            }
            assertEquals(1, score.plannedAt(state.value.position)?.sourceIndex)
            instrumentation.runOnMainSync { app.model.changePlan { speed = 2.0 } }
            compose.waitUntil(5000) { state.value.score?.duration == 1600L }
            assertEquals(200L, state.value.position)
            assertEquals(150L, state.value.score!!.notes.first().durationMs)
            compose.waitForTag("preview/root-timing").performScrollTo().performClick()
            compose.waitUntil(5000) { state.value.score?.simulation?.optimized == false }
            assertEquals(146L, state.value.score!!.notes.first().durationMs)
            assertEquals(PreviewMode.IDLE, state.value.mode)
            compose.waitForTag("preview/performance").performScrollTo().performClick()
            compose.waitUntil(5000) { state.value.score?.duration == 4000L }
            assertEquals(10, state.value.score!!.notes.size)
            assertNull(app.model.playback.pending)
        } finally {
            instrumentation.runOnMainSync {
                w.songId = priorId
                w.report = prior
                w.range = priorRange
                w.speed = priorSpeed
                w.simulatePerformance = priorSimulation
                w.optimizeRoot = priorTiming
                w.invalidatePreview()
            }
        }
    }

    @Test fun skipSwitchRetunesEveryNoteAndRestoresTheOriginalPitch() {
        requireIsolatedTestHost()
        startIsolatedMainActivity()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as IsolatedTestApplication
        val w = app.model.midiWorkspace
        val layout = DefaultLayouts.create()
        val priorReport = w.report
        val priorSkip = w.skipSemitone
        val priorId = w.songId
        val priorFold = w.equivalentOctave
        fun load(vararg pitches: Int) {
            val notes = pitches.mapIndexed { i, pitch -> MidiNote(i * 500L, 400, pitch, 90, 0) }
            val report = ScriptConverter.convertTrack(notes, "switch.mid", 0, MonophonyPolicy.HIGHEST_NOTE,
                0, layout.profile!!, layout, ScriptTiming(480, emptyList(), emptyList()), equivalentOctave = true)
            instrumentation.runOnMainSync {
                w.songId = "switch-test"
                w.report = report
                w.invalidatePreview()
            }
        }
        fun toggleSkip() {
            compose.waitForTag("preview/skip-semitone").performScrollTo().performClick()
        }
        val state = w.preview.state
        try {
            instrumentation.runOnMainSync { app.model.setSkipSemitone(true) }
            load(60, 61, 62)
            compose.waitForTag("nav/player").performClick()
            compose.waitForTag("preview/open").performScrollTo().performClick()
            compose.waitForTag("preview/roll")
            assertEquals(listOf(60, 60, 62), state.value.score!!.notes.map { it.midiNote })
            assertEquals(listOf(0L, 500L, 1000L), state.value.score!!.notes.map { it.startTimeMs })
            assertTrue(state.value.score!!.notes.none { it.semitoneEnabled })
            assertEquals(1000L, state.value.score!!.notes.last().startTimeMs)
            assertEquals(1, state.value.score!!.plan.adjustedSemitoneNotes)
            toggleSkip()
            compose.waitUntil(5000) { state.value.score?.notes?.map { it.midiNote } == listOf(60, 61, 62) }
            assertFalse(w.skipSemitone)
            assertFalse(PlayerPreferences(app).skipSemitone)
            assertEquals(priorFold, w.equivalentOctave)
            load(61)
            compose.waitUntil(5000) { state.value.score?.notes?.size == 1 }
            toggleSkip()
            compose.waitUntil(5000) { w.skipSemitone && state.value.score?.notes?.singleOrNull()?.midiNote == 60 }
            assertEquals(400L, state.value.score!!.duration)
            assertEquals(61, state.value.score!!.script.events.single().midiNote)
            compose.waitForTag("preview/roll").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("C♯4 → C4", substring = true).performScrollTo().assertIsDisplayed()
            captureStudioFrame(compose, "preview-semitone-retuned")
            compose.waitForTag("preview/octave").performScrollTo().assertIsDisplayed()
            toggleSkip()
            compose.waitUntil(5000) { state.value.score?.notes?.singleOrNull()?.midiNote == 61 }
            assertEquals(PreviewMode.IDLE, state.value.mode)
        } finally {
            instrumentation.runOnMainSync {
                w.songId = priorId
                w.report = priorReport
                app.model.setSkipSemitone(priorSkip)
            }
            closeIsolatedActivities()
        }
    }

    @Test fun playerOpensRollSeeksAndRestoresFullRange() {
        requireIsolatedTestHost()
        startIsolatedMainActivity()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as IsolatedTestApplication
        val w = app.model.midiWorkspace
        val layout = DefaultLayouts.create()
        val melody = listOf(60, 64, 67, 69, 72, 71, 67, 64, 61, 62, 65, 69, 70, 67, 64, 60)
        val notes = List(96) { i ->
            MidiNote(i * 320L, if (i % 4 == 3) 312 else 235,
                melody[i % melody.size] + (if (i % 7 == 0) 36 else 0), 90, 0)
        }
        val report = ScriptConverter.convertTrack(notes, "晨光.mid", 0, MonophonyPolicy.HIGHEST_NOTE,
            0, layout.profile!!, layout, ScriptTiming(480, listOf(ScriptTempo(0, 640000)), emptyList()),
            equivalentOctave = true)
        val prior = w.report
        val priorId = w.songId
        val priorName = w.name
        val priorFold = w.equivalentOctave
        try {
            instrumentation.runOnMainSync {
                w.songId = "tour"
                w.name = "晨光"
                w.report = report
                w.equivalentOctave = true
                w.invalidatePreview()
            }
            compose.waitForTag("nav/player").performClick()
            compose.waitForTag("preview/open").performScrollTo().performClick()
            compose.waitForTag("preview/overview").performTouchInput { click(center) }
            val s = w.preview.state
            assertTrue(s.value.position in 15000..15500)
            val priorPosition = s.value.position
            compose.onNodeWithTag("preview/roll").performTouchInput {
                down(center)
                moveBy(Offset(width * .25f, 0f))
                cancel()
            }
            assertEquals(priorPosition, s.value.position)
            compose.onNodeWithTag("preview/overview").performSemanticsAction(SemanticsActions.SetProgress) {
                assertTrue(it(15200f))
            }
            assertEquals(15200L, s.value.position)
            compose.onNodeWithTag("preview/roll").performTouchInput { swipeRight() }
            assertTrue(s.value.position > 16000)
            compose.onNodeWithTag("preview/end").performScrollTo().performClick()
            assertTrue(s.value.end in 16000..20000)
            compose.onNodeWithTag("preview/reset").performScrollTo().performClick()
            assertEquals(0L, s.value.start)
            assertEquals(s.value.score!!.duration, s.value.end)
            compose.onNodeWithTag("preview/roll").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(2480f)) }
            compose.onNodeWithTag("preview/overview").performScrollTo()
            captureStudioFrame(compose, "visual-preview-idle")
            // Use an in-memory waiting session. No runner, overlay or privileged backend is started.
            val initial = PlaybackPreparation.progress.value
            var cancelled = 0
            lateinit var waiting: com.huanhren.deltaharmonica.playback.PlaybackSessionManager.Session
            instrumentation.runOnMainSync {
                waiting = checkNotNull(PlaybackPreparation.beginSession { cancelled++ })
                PlaybackPreparation.progress.value = PlaybackProgress(phase = PlaybackStatus.WAITING_FOR_GAME)
            }
            try {
                compose.waitForTag("player/emergency-stop", displayed = true)
                compose.onNodeWithTag("preview/stop").assertDoesNotExist()
                captureStudioFrame(compose, "player-live-stop")
                compose.onNodeWithTag("player/emergency-stop").performClick()
                compose.runOnIdle {
                    assertEquals(1, cancelled)
                    assertEquals(PlaybackStatus.STOPPING, PlaybackPreparation.progress.value.phase)
                    assertEquals(2480L, s.value.position)
                }
            } finally {
                instrumentation.runOnMainSync { PlaybackPreparation.finishSession(waiting, initial) }
            }
            compose.onNodeWithTag("player/collapse").performClick()
            compose.waitForTag("preview/open")
            assertEquals(PreviewMode.IDLE, s.value.mode)
            assertEquals(2480L, s.value.position)
        } finally {
            instrumentation.runOnMainSync {
                w.report = prior
                w.songId = priorId
                w.name = priorName
                w.equivalentOctave = priorFold
                w.invalidatePreview()
            }
            closeIsolatedActivities()
        }
    }

    @Test fun realOutputSurvivesCollapseAndSeekWithoutStartingGameInput() {
        requireIsolatedTestHost()
        startIsolatedMainActivity()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as IsolatedTestApplication
        val w = app.model.midiWorkspace
        val preview = w.preview
        val original = PlaybackPreparation.progress.value
        val compact = mutableStateOf(false)
        val layout = DefaultLayouts.create()
        val script = PerformanceScript(2, layout.profile!!.id, ScriptConverter.fingerprint(layout.profile!!, layout),
            "studio.mid", 0, MonophonyPolicy.HIGHEST_NOTE, false, List(30) {
                ScriptEvent(it * 1000L, 980, 69, "NOTE_6", Region.NATURAL, false)
            }, provenance = ScriptProvenance("CLEAN", emptyList(), 0, 0))
        val prior = w.report
        val priorId = w.songId
        try {
            instrumentation.runOnMainSync {
                w.songId = "preview-device"
                w.report = ConversionReport(script, emptyList(), 0)
                w.invalidatePreview()
                resumedIsolatedActivity().setContent {
                    DeltaTheme(if (compact.value) ThemeMode.DARK else ThemeMode.LIGHT) {
                        if (compact.value) MiniPlayer(w, onOpen = { compact.value = false })
                        else androidx.compose.foundation.layout.Column(
                            androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())
                        ) { VisualPreview(app.model, "Studio", true) }
                    }
                }
            }
            compose.waitForTag("preview/roll").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(2000f)) }
            compose.onNodeWithTag("preview/start").performScrollTo().performClick()
            compose.onNodeWithTag("preview/play").performScrollTo().performClick()
            compose.waitUntil(5000) { preview.state.value.position > 2100 && preview.state.value.spectrum.peakHz > 0 }
            compose.runOnIdle { compact.value = true }
            compose.waitForTag("mini/control").performClick()
            compose.waitUntil(3000) { preview.state.value.mode == PreviewMode.PAUSED }
            val pausedAt = preview.state.value.position
            compose.onNodeWithTag("mini/open").performClick()
            compose.waitForTag("preview/roll")
            assertEquals(pausedAt, preview.state.value.position)
            compose.onNodeWithTag("preview/play").performScrollTo().performClick()
            compose.waitUntil(5000) { preview.state.value.position > pausedAt }
            compose.onNodeWithTag("preview/stop").performScrollTo().performClick()
            assertEquals(2000L, preview.state.value.position)
            assertEquals(original, PlaybackPreparation.progress.value)
            assertNull(PlaybackPreparation.activeRunner)
        } finally {
            instrumentation.runOnMainSync {
                w.report = prior
                w.songId = priorId
                w.invalidatePreview()
            }
            closeIsolatedActivities()
        }
    }
}
