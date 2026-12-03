package com.huanhren.deltaharmonica

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huanhren.deltaharmonica.input.RootCleanup
import com.huanhren.deltaharmonica.input.RootDispatcherStatus
import com.huanhren.deltaharmonica.input.RootGestureConnection
import com.huanhren.deltaharmonica.input.RootInputTarget
import com.huanhren.deltaharmonica.input.RootSequenceStep
import com.huanhren.deltaharmonica.input.RootStroke
import com.huanhren.deltaharmonica.input.RootSequencePlanner
import com.huanhren.deltaharmonica.input.RootTouchMain
import com.huanhren.deltaharmonica.input.TapResult
import com.huanhren.deltaharmonica.midi.MonophonyPolicy
import com.huanhren.deltaharmonica.midi.PerformanceScript
import com.huanhren.deltaharmonica.midi.ScriptConverter
import com.huanhren.deltaharmonica.midi.ScriptEvent
import com.huanhren.deltaharmonica.midi.ScriptProvenance
import com.huanhren.deltaharmonica.model.DefaultLayouts
import com.huanhren.deltaharmonica.model.InstrumentLayout
import com.huanhren.deltaharmonica.model.ReferenceDisplay
import com.huanhren.deltaharmonica.model.Region
import com.huanhren.deltaharmonica.model.ScreenPoint
import com.huanhren.deltaharmonica.playback.PlaybackPlan
import com.huanhren.deltaharmonica.playback.PlaybackPlanner
import com.huanhren.deltaharmonica.playback.RootPlaybackMetrics
import com.huanhren.deltaharmonica.playback.RootPlaybackTiming
import com.huanhren.deltaharmonica.playback.RootSequenceTermination
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** Runs the installed isolated APK's production scheduler through the existing shell Root grant. */
@RunWith(AndroidJUnit4::class)
class RootContinuousDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val timing = RootPlaybackTiming()

    @Test fun eightAndSixteenNotesReachTheIsolatedWindowInOrder() = withReceiver { receiver, layout, points, touch ->
        for ((count, speed) in listOf(8 to 1.0, 8 to 2.0, 16 to 1.0, 16 to 2.0)) {
            val states = listOf(
                Region.HIGH to true, Region.HIGH to true, Region.LOW to false, Region.LOW to false,
                Region.NATURAL to true, Region.NATURAL to false, Region.HIGH to false, Region.LOW to true,
            )
            val keys = listOf(1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8)
            val events = List(count) { i ->
                val (region, semitone) = states[i % states.size]
                val sameKeyPair = i % 2 != 0
                val start = (i / 2) * 660L + if (sameKeyPair) 120L else 0L
                val hold = if (sameKeyPair) 130L else 75L
                event(layout, start, hold, keys[i], region, semitone)
            }
            verifyScore(receiver, layout, points, touch, events, speed)
        }
    }

    @Test fun threeHundredSixtyNotesReachTheIsolatedWindowAtBothSpeeds() = withReceiver { receiver, layout, points, touch ->
        val states = listOf(Region.NATURAL to false, Region.HIGH to true, Region.LOW to false, Region.NATURAL to true)
        val keys = listOf(1, 1, 2, 3, 3, 4, 5, 5, 6, 7, 7, 8)
        val intervals = listOf(216L, 182L, 200L, 224L, 190L, 220L)
        val holds = listOf(55L, 125L, 95L, 75L, 135L, 100L)
        var onset = 0L
        val events = List(360) { index ->
            val (region, semitone) = states[(index / 30) % states.size]
            val note = event(layout, onset, holds[index % holds.size], keys[index % keys.size], region, semitone)
            // Reserve room at phrase boundaries for two settled control touches, including at 2×.
            onset += if ((index + 1) % 30 == 0) 620L else intervals[index % intervals.size]
            note
        }
        val firstSpan = verifyScore(receiver, layout, points, touch, events, 1.0)
        val secondSpan = verifyScore(receiver, layout, points, touch, events, 2.0)
        assertTrue("Combined Receiver spans outside the soak budget: $firstSpan + $secondSpan ms",
            firstSpan + secondSpan in 110_000L..125_000L)
    }

    @Test fun pausesAtReleaseResumesAndStopsTheActiveNote() = withReceiver { receiver, layout, points, touch ->
        val events = listOf(
            event(layout, 0L, 420L, 1, Region.NATURAL, false),
            event(layout, 700L, 1_000L, 2, Region.NATURAL, false),
            event(layout, 2_000L, 120L, 3, Region.NATURAL, false),
        )
        val sequence = RootSequencePlanner.build(plan(layout, events, 1.0), points)
        val pause = AtomicBoolean()
        val stop = AtomicBoolean()
        val paused = CompletableDeferred<Unit>()
        val resumed = CompletableDeferred<Unit>()
        withTimeout(9_000) {
            val playing = async {
                touch.playSequence(sequence, { stop.get() || !receiver.focused }, pause::get, { _, _, _ -> },
                    { paused.complete(Unit) }, { resumed.complete(Unit) }, beforeResume = { receiver.focused })
            }
            receiver.awaitCount(1)
            pause.set(true)
            paused.await()
            val first = receiver.awaitCount(2)
            assertContacts(first, listOf(points.getValue("NOTE_1")))
            assertTrue("Pause shortened the active hold", first[1].time - first[0].time >= 420)
            delay(250)
            assertEquals(first, receiver.snapshot())
            pause.set(false)
            resumed.await()
            val secondDown = receiver.awaitCount(3).last()
            assertEquals(MotionEvent.ACTION_DOWN, secondDown.action)
            assertEquals(points.getValue("NOTE_2"), secondDown.point)
            stop.set(true)
            val result = playing.await()
            assertEquals(TapResult.Cancelled, result.result)
            assertEquals(1, result.completed)
            assertContacts(receiver.awaitCount(4), listOf(points.getValue("NOTE_1"), points.getValue("NOTE_2")))
            delay(1_500)
            assertEquals(4, receiver.snapshot().size)
        }
    }

    @Test fun tenShortSessionsOpenAndCloseTheirOwnDispatcher() = withIsolatedReceiver { receiver, layout, points ->
        val events = listOf(
            event(layout, 0L, 80L, 1, Region.NATURAL, false),
            event(layout, 150L, 90L, 2, Region.NATURAL, false),
        )
        val dispatchers = mutableSetOf<String>()
        repeat(10) {
            withHelper(receiver) { touch, _ ->
                assertTrue(dispatchers.add(checkNotNull(touch.dispatcherId)))
                assertEquals(RootDispatcherStatus.READY, touch.dispatcherStatus)
                verifyScore(receiver, layout, points, touch, events, 1.0)
                assertEquals(RootDispatcherStatus.READY, touch.dispatcherStatus)
            }
        }
        assertEquals(10, dispatchers.size)
    }

    @Test fun closesTheInterruptedHelperAndPlaysWithANewHelper() = withIsolatedReceiver { receiver, layout, points ->
        val first = event(layout, 0L, 180L, 1, Region.NATURAL, false)
        val second = event(layout, 4_000L, 120L, 2, Region.NATURAL, false)
        val sequence = RootSequencePlanner.build(plan(layout, listOf(first, second), 1.0), points)
        val firstReceipt = CompletableDeferred<Unit>()
        val oldIdentity = withHelper(receiver) { touch, process ->
            val identity = checkNotNull(touch.helperIdentity)
            withTimeout(6_000) {
                val playback = async {
                    touch.playSequence(sequence, { !receiver.focused }, { false },
                        { index, _, _ -> if (index == 0) firstReceipt.complete(Unit) }, {}, {})
                }
                firstReceipt.await()
                assertContacts(receiver.awaitCount(2), listOf(points.getValue("NOTE_1")))
                // EOF is limited to this test's helper and is sent while its touch is released.
                process.outputStream.close()
                val result = playback.await()
                assertEquals(RootSequenceTermination.TRANSPORT_LOST, result.rootTermination)
                assertEquals(1, result.completed)
                assertEquals(2, receiver.snapshot().size)
            }
            identity
        }
        receiver.clear()
        withHelper(receiver) { replacement, _ ->
            assertNotEquals(oldIdentity, checkNotNull(replacement.helperIdentity))
            verifyScore(receiver, layout, points, replacement, listOf(second.copy(startTimeMs = 0L)), 1.0)
        }
    }

    @Test fun noteOverlapsEachControlAndReleasesBeforeTheNextNote() = withReceiver { receiver, _, points, touch ->
        val controls = listOf(
            "REGION_NATURAL" to RootInputTarget.NATURAL,
            "SEMITONE_TOGGLE" to RootInputTarget.SEMITONE,
            "REGION_HIGH" to RootInputTarget.HIGH,
            "REGION_LOW" to RootInputTarget.LOW,
        )
        val note = points.getValue("NOTE_1")
        val sequence = controls.mapIndexed { index, (key, controlTarget) ->
            val control = points.getValue(key)
            RootSequenceStep(
                noteAtMs = index * 420L + 32,
                strokes = listOf(
                    RootStroke(control.x, control.y, 0, 150, controlTarget),
                    RootStroke(note.x, note.y, 32, 245, RootInputTarget.NOTE_1),
                ),
                minGapMs = timing.sameKeyGapMs,
                sourceIndex = index,
            )
        }
        val receipts = mutableListOf<Triple<Long, Long, Long>>()
        val result = withTimeout(8_000) {
            touch.playSequence(sequence, { !receiver.focused }, { false }, { _, _, _ -> }, {}, {},
                onTiming = { _, planned, down, up -> receipts += Triple(planned, down, up) })
        }
        assertEquals(TapResult.Completed, result.result)
        assertEquals(controls.size, result.completed)
        val signals = receiver.awaitCount(controls.size * 4)
        assertEquals(controls.size * 4, signals.size)
        val expectedActions = listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP)
        for ((index, lifecycle) in signals.chunked(4).withIndex()) {
            val control = points.getValue(controls[index].first)
            val (controlDown, noteDown, controlUp, noteUp) = lifecycle
            assertEquals(expectedActions, lifecycle.map(Signal::action))
            assertEquals(listOf(1, 2, 2, 1), lifecycle.map(Signal::pointerCount))
            assertEquals(listOf(control, note, control, note), lifecycle.map(Signal::point))
            assertEquals(controlDown.pointerId, controlUp.pointerId)
            assertEquals(noteDown.pointerId, noteUp.pointerId)
            assertNotEquals(controlDown.pointerId, noteDown.pointerId)
            assertTrue(noteDown.time < controlUp.time)
            assertTrue(controlUp.time - controlDown.time >= 150)
            assertTrue(noteUp.time - noteDown.time >= 245)
            if (index > 0) assertTrue(controlDown.time > signals[index * 4 - 1].time)
            val (planned, down, up) = receipts[index]
            assertEquals(noteDown.time, down)
            assertEquals(noteUp.time, up)
            Log.i("DeltaRootTest", "dispatcher=${touch.dispatcherId} source=$index plannedNoteDown=$planned " +
                "receiver=${lifecycle.joinToString { "${it.action}:${it.pointerId}:${it.time}" }}")
        }
    }

    @Test fun helperRejectsForbiddenOverlapsBeforeTheWindowReceivesInput() =
        withIsolatedReceiver { receiver, _, points ->
            val high = points.getValue("REGION_HIGH")
            val natural = points.getValue("REGION_NATURAL")
            val semitone = points.getValue("SEMITONE_TOGGLE")
            val first = points.getValue("NOTE_1")
            val second = points.getValue("NOTE_2")
            fun stroke(point: ScreenPoint, target: RootInputTarget, at: Long) =
                RootStroke(point.x, point.y, at, 60, target)
            val note = stroke(first, RootInputTarget.NOTE_1, 160)
            val invalid = listOf(
                listOf(stroke(high, RootInputTarget.HIGH, 0), stroke(natural, RootInputTarget.NATURAL, 30), note),
                listOf(stroke(semitone, RootInputTarget.SEMITONE, 0), stroke(high, RootInputTarget.HIGH, 30), note),
                listOf(stroke(first, RootInputTarget.NOTE_1, 0), stroke(second, RootInputTarget.NOTE_2, 30)),
            )
            for (strokes in invalid) {
                withHelper(receiver) { touch, _ ->
                    val result = withTimeout(5_000) {
                        touch.playSequence(listOf(RootSequenceStep(strokes.last().startMs, strokes, sourceIndex = 0)),
                            { !receiver.focused }, { false }, { _, _, _ -> }, {}, {})
                    }
                    assertEquals(RootSequenceTermination.INPUT_REJECTED, result.rootTermination)
                    assertEquals(0, result.completed)
                }
                assertTrue(receiver.snapshot().isEmpty())
            }
        }

    @Test fun transportLossDuringDownReleasesBeforeAReplacementHelper() = withIsolatedReceiver { receiver, layout, points ->
        val held = event(layout, 0, 2_000, 1, Region.NATURAL, false)
        val next = event(layout, 0, 100, 2, Region.NATURAL, false)
        val interrupted = RootSequencePlanner.build(plan(layout, listOf(held), 1.0), points)
        val oldIdentity = withHelper(receiver) { touch, process ->
            val identity = checkNotNull(touch.helperIdentity)
            withTimeout(8_000) {
                val playback = async {
                    touch.playSequence(interrupted, { !receiver.focused }, { false }, { _, _, _ -> }, {}, {})
                }
                assertEquals(MotionEvent.ACTION_DOWN, receiver.awaitCount(1).single().action)
                process.outputStream.close()
                val result = playback.await()
                assertEquals(RootSequenceTermination.TRANSPORT_LOST, result.rootTermination)
                assertEquals(0, result.completed)
                val released = receiver.awaitCount(2)
                assertContacts(released, listOf(points.getValue("NOTE_1")))
                assertTrue("EOF did not shorten the interrupted hold", released[1].time - released[0].time < 2_000)
                Log.i("DeltaRootTest", "transportLoss dispatcher=${touch.dispatcherId} down=${released[0].time} " +
                    "up=${released[1].time} pointer=${released[0].pointerId} status=${result.rootTermination}")
            }
            identity
        }
        receiver.clear()
        withHelper(receiver) { replacement, _ ->
            assertNotEquals(oldIdentity, checkNotNull(replacement.helperIdentity))
            verifyScore(receiver, layout, points, replacement, listOf(next), 1.0)
        }
    }

    private fun expectedTouches(events: List<ScriptEvent>): List<String> = buildList {
        var region = Region.NATURAL
        var semitone = false
        events.forEach { event ->
            if (region != event.pitchRegion) {
                region = event.pitchRegion
                add("REGION_${region.name}")
            }
            if (semitone != event.semitoneEnabled) {
                semitone = event.semitoneEnabled
                add("SEMITONE_TOGGLE")
            }
            add(event.noteKeyId)
        }
    }

    private suspend fun verifyScore(
        receiver: RecordingView,
        layout: InstrumentLayout,
        points: Map<String, ScreenPoint>,
        touch: RootGestureConnection,
        events: List<ScriptEvent>,
        speed: Double,
    ): Long {
        val expected = expectedTouches(events)
        val plan = plan(layout, events, speed)
        val completed = mutableListOf<Int>()
        val noteTimes = mutableListOf<Pair<Long, Long>>()
        val metrics = RootPlaybackMetrics(timing.maxDownLatenessMs)
        val sequence = RootSequencePlanner.build(plan, points)
        val result = withTimeout(maxOf(15_000L, plan.estimatedTotalMs + 5_000L)) {
            touch.playSequence(sequence, { !receiver.focused }, { false },
                { index, _, _ -> completed.add(index) }, {}, {}, onTiming = { index, planned, down, up ->
                    val item = plan.events[index]
                    noteTimes.add(down to up)
                    metrics.record(planned, down, up, item.predictedEndMs - item.predictedStartMs,
                        item.predictedStartMs - item.requestedStartMs)
                })
        }
        assertEquals(TapResult.Completed, result.result)
        assertEquals(events.size, result.completed)
        assertEquals(events.indices.toList(), completed)
        val signals = receiver.awaitCount(expected.size * 2)
        assertContacts(signals, expected.map(points::getValue))
        val noteContacts = expected.indices.filter { expected[it].startsWith("NOTE_") }
        assertEquals(noteContacts.map { signals[it * 2].time to signals[it * 2 + 1].time }, noteTimes)
        for (i in 1 until noteContacts.size) {
            val previous = noteContacts[i - 1]
            val next = noteContacts[i]
            val gap = signals[next * 2].time - signals[previous * 2 + 1].time
            val required = if (expected[previous] == expected[next]) timing.sameKeyGapMs else timing.differentKeyGapMs
            assertTrue("Note release gap ${expected[previous]} -> ${expected[next]}: $gap < $required", gap >= required)
        }
        expected.indices.forEach { index ->
            val duration = signals[index * 2 + 1].time - signals[index * 2].time
            val minimum = if (expected[index].startsWith("NOTE_")) timing.minNoteHoldMs else timing.controlHoldMs
            assertTrue("Hold for ${expected[index]}: $duration < $minimum", duration >= minimum)
            if (index > 0 && !expected[index - 1].startsWith("NOTE_")) {
                val settle = signals[index * 2].time - signals[index * 2 - 1].time
                assertTrue("Settle after ${expected[index - 1]}: $settle < ${timing.controlSettleMs}",
                    settle >= timing.controlSettleMs)
            }
        }
        val span = signals.last().time - signals.first().time
        Log.i("DeltaRootTest", "notes=${events.size} speed=$speed callbacks=${signals.size} spanMs=$span ${metrics.summary()}")
        receiver.clear()
        return span
    }

    private fun assertContacts(actual: List<Signal>, expected: List<ScreenPoint>) {
        assertEquals("Touch callback count", expected.size * 2, actual.size)
        expected.forEachIndexed { index, point ->
            val down = actual[index * 2]
            val up = actual[index * 2 + 1]
            assertEquals(MotionEvent.ACTION_DOWN, down.action)
            assertEquals(MotionEvent.ACTION_UP, up.action)
            assertEquals(1, down.pointerCount)
            assertEquals(1, up.pointerCount)
            assertEquals(down.pointerId, up.pointerId)
            assertEquals(point, down.point)
            assertEquals(point, up.point)
            assertEquals(down.time, down.downTime)
            assertEquals(down.downTime, up.downTime)
            assertTrue("UP precedes DOWN at $point", up.time >= down.time)
        }
    }

    private fun event(layout: InstrumentLayout, at: Long, hold: Long, key: Int, region: Region, semitone: Boolean): ScriptEvent {
        val pitch = requireNotNull(layout.profile).pitches.getValue(region)[key - 1] + if (semitone) 1 else 0
        return ScriptEvent(at, hold, pitch, "NOTE_$key", region, semitone)
    }

    private fun plan(layout: InstrumentLayout, events: List<ScriptEvent>, speed: Double): PlaybackPlan {
        val profile = requireNotNull(layout.profile)
        val script = PerformanceScript(
            schemaVersion = 2, instrumentProfileId = profile.id,
            profileFingerprint = ScriptConverter.fingerprint(profile, layout),
            sourceMidiName = "Isolated Root test", sourceTrack = 0, monophonyPolicy = MonophonyPolicy.HIGHEST_NOTE,
            mappingVerified = profile.verified, events = events, provenance = ScriptProvenance("CLEAN", emptyList(), 0, 0),
        )
        return PlaybackPlanner.plan(script, layout, Region.NATURAL, false, 0, events.size, speed, rootTiming = timing)
            .also { check(it.fatalErrors.isEmpty()) { it.fatalErrors.toString() } }
    }

    private fun withReceiver(
        test: suspend (RecordingView, InstrumentLayout, Map<String, ScreenPoint>, RootGestureConnection) -> Unit,
    ) = withIsolatedReceiver { receiver, layout, points ->
        withHelper(receiver) { touch, _ -> test(receiver, layout, points, touch) }
    }

    private fun withIsolatedReceiver(
        test: suspend (RecordingView, InstrumentLayout, Map<String, ScreenPoint>) -> Unit,
    ) {
        requireIsolatedTestHost()
        check(InstrumentationRegistry.getArguments().getString("rootContinuous") == "true") {
            "Run Root input tests with the guarded runner's -RootContinuous option"
        }
        val app = instrumentation.targetContext.applicationContext as IsolatedTestApplication
        check(!app.rootUiAllowed)

        withIsolatedActivity {
            val receiver = AtomicReference<RecordingView>()
            instrumentation.runOnMainSync {
                val activity = resumedIsolatedActivity()
                val view = RecordingView(activity)
                view.keepScreenOn = true
                activity.addContentView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                receiver.set(view)
            }
            val view = receiver.get()
            runBlocking {
                val fixture = withTimeout(5_000) {
                    var ready: Pair<InstrumentLayout, Map<String, ScreenPoint>>? = null
                    val geometry = AtomicReference<Pair<InstrumentLayout, Map<String, ScreenPoint>>?>()
                    while (ready == null) {
                        instrumentation.runOnMainSync {
                            view.focused = view.hasWindowFocus() && view.isAttachedToWindow &&
                                view.display?.displayId == Display.DEFAULT_DISPLAY
                            if (view.focused && view.width > 100 && view.height > 100) {
                                val origin = IntArray(2).also(view::getLocationOnScreen)
                                val layout = receiverLayout(view.width, view.height)
                                val points = layout.targets.mapIndexed { index, target ->
                                    val x = origin[0] + view.width * ((index % 4) + 1) / 5
                                    val y = origin[1] + view.height * ((index / 4) + 1) / 4
                                    target.id to ScreenPoint(x.toFloat(), y.toFloat())
                                }.toMap()
                                geometry.set(layout to points)
                            }
                        }
                        ready = geometry.get()
                        if (ready == null) delay(25)
                    }
                    ready
                }
                test(view, fixture.first, fixture.second)
            }
        }
    }

    private suspend fun <T> withHelper(
        receiver: RecordingView,
        test: suspend (RootGestureConnection, ShellProcess) -> T,
    ): T {
        check(receiver.focused)
        val info = instrumentation.targetContext.applicationInfo
        val uid = android.os.Process.myUid()
        check(info.uid == uid && uid in 10_000..19_999)
        val apk = info.sourceDir
        check(info.splitSourceDirs.isNullOrEmpty() && isolatedApk.matches(apk)) { "Unexpected isolated base APK route" }
        // The shell grant drives a helper limited to the isolated UID. The host keeps its disabled Root runner.
        val sessionId = UUID.randomUUID().toString()
        val command = "exec su -c 'CLASSPATH=$apk exec /system/bin/app_process /system/bin " +
            "${RootTouchMain::class.java.name} $uid $sessionId' 2>&1"
        // UiAutomation tokenizes its command using Runtime.exec. Send the quoted launch
        // line to the shell first, then use the same pipe for the helper's protocol.
        return ShellProcess(instrumentation.uiAutomation.executeShellCommandRw("/system/bin/sh -es")).use { process ->
            process.outputStream.write("$command\n".toByteArray(Charsets.US_ASCII))
            process.outputStream.flush()
            val touch = RootGestureConnection(process, null, sessionId, keepHelperAlive = true)
            var failure: Throwable? = null
            try {
                check(touch.awaitReady(sessionId)) { "Isolated shell Root helper did not become ready" }
                check(receiver.focused)
                test(touch, process)
            } catch (problem: Throwable) {
                failure = problem
                throw problem
            } finally {
                try {
                    assertEquals("Helper cleanup acknowledgement", RootCleanup.ACKNOWLEDGED, touch.close())
                } catch (cleanupFailure: Throwable) {
                    val original = failure
                    if (original == null) throw cleanupFailure
                    original.addSuppressed(cleanupFailure)
                }
            }
        }
    }

    private fun receiverLayout(width: Int, height: Int): InstrumentLayout {
        val layout = DefaultLayouts.create()
        val starts = mapOf(Region.LOW to 36, Region.NATURAL to 54, Region.HIGH to 72)
        // Each key has two unique pitches so reoptimizing fingerings cannot swap the test's controls.
        val pitches = starts.mapValues { (_, base) -> List(8) { base + 2 * it } }
        // Model a landscape calibration even when the isolated receiver opens in portrait.
        // The injected points are calculated separately in the receiver's real screen coordinates.
        return layout.copy(referenceDisplay = ReferenceDisplay(maxOf(width, height), minOf(width, height)),
            profile = requireNotNull(layout.profile).copy(pitches = pitches))
    }

    private data class Signal(
        val action: Int,
        val point: ScreenPoint,
        val time: Long,
        val downTime: Long,
        val pointerId: Int,
        val pointerCount: Int,
    )

    private class RecordingView(activity: MainActivity) : View(activity) {
        @Volatile var focused = false
        private val signals = mutableListOf<Signal>()

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            focused = hasWindowFocus
        }

        override fun onDetachedFromWindow() {
            focused = false
            super.onDetachedFromWindow()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val action = event.actionMasked
            if (action != MotionEvent.ACTION_MOVE) synchronized(signals) {
                val index = event.actionIndex
                val screenX = event.getX(index) + (event.rawX - event.x)
                val screenY = event.getY(index) + (event.rawY - event.y)
                signals.add(Signal(action, ScreenPoint(screenX.roundToInt().toFloat(), screenY.roundToInt().toFloat()),
                    event.eventTime, event.downTime, event.getPointerId(index), event.pointerCount))
            }
            return true
        }

        fun snapshot() = synchronized(signals) { signals.toList() }
        fun clear() = synchronized(signals) { signals.clear() }

        suspend fun awaitCount(count: Int): List<Signal> = withTimeout(4_000) {
            var received = snapshot()
            while (received.size < count) {
                delay(10)
                received = snapshot()
            }
            received
        }
    }

    /** UiAutomation pipes implement the parts of Process consumed by RootGestureConnection. */
    private class ShellProcess(descriptors: Array<ParcelFileDescriptor>) : Process(), Closeable {
        private val outputDescriptor = descriptors[0]
        private val output = ParcelFileDescriptor.AutoCloseInputStream(outputDescriptor)
        private val input = ParcelFileDescriptor.AutoCloseOutputStream(descriptors[1])

        override fun getInputStream() = output
        override fun getOutputStream() = input
        override fun getErrorStream() = ByteArrayInputStream(byteArrayOf())
        override fun waitFor(): Int = error("UiAutomation exposes shell pipes, no wait handle")
        override fun exitValue(): Int = throw IllegalThreadStateException("UiAutomation exposes no exit code")
        override fun destroy() = close()

        override fun close() {
            runCatching { input.close() }
            runCatching { output.close() }
        }
    }

    companion object {
        private val isolatedApk = Regex(
            """^/data/app/[~A-Za-z0-9_=.-]+/com\.huanhren\.deltaharmonica\.instrumented-[A-Za-z0-9_=.-]+/base\.apk$""",
        )
    }
}
