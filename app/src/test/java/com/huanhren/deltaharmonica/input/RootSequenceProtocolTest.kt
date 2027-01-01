package com.huanhren.deltaharmonica.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootSequenceProtocolTest {
    private val note = RootSequenceStep(80, listOf(RootStroke(1f, 2f, 0, 45)))

    @Test fun readyMustIdentifyTheMatchingSessionAndVersion() {
        val sessionId = "2a1e96c6-c578-4f21-92ed-b4dcbbe13caa"
        assertTrue(RootSequenceProtocol.validSessionId(sessionId))
        assertFalse(RootSequenceProtocol.validSessionId("1-1-1-1-1"))
        val dispatcherId = "72024017-6f2f-4cc5-b52e-44d78d12a3f7"
        val reply = RootSequenceProtocol.decodeFrame("DELTA $sessionId $dispatcherId 0 READY ${RootSequenceProtocol.VERSION} 73 190892", sessionId)
        assertEquals(0L, reply?.operation)
        assertEquals(dispatcherId, reply?.dispatcherId)
        assertEquals(RootHelperIdentity(73, 190_892), reply?.payload?.let(RootSequenceProtocol::decodeReady))
        assertNull(RootSequenceProtocol.decodeReady("READY 7 73 190892"))
        assertNull(RootSequenceProtocol.decodeFrame("DELTA wrong-token $dispatcherId 0 READY ${RootSequenceProtocol.VERSION} 73 190892", sessionId))
        assertNull(RootSequenceProtocol.decodeReady("READY ${RootSequenceProtocol.VERSION} 1 190892"))
        assertNull(RootSequenceProtocol.decodeReady("READY ${RootSequenceProtocol.VERSION} 73 0"))
    }

    @Test fun recoveryRequestsAreRestrictedToBoundedPartsOfSustains() {
        val valid = "0,0,40,2,8,30|1.0,2.0,0,300,0,-1"
        assertEquals(30L, RootSequenceProtocol.decodeChunk(valid)?.single()?.recoverableHoldMs)
        for (v in listOf("31", "-1", "30,1")) {
            assertNull(RootSequenceProtocol.decodeChunk(valid.replace(",30|", ",$v|")))
        }
        assertNull(RootSequenceProtocol.decodeChunk(valid.replace(",300,", ",150,")))
    }

    @Test fun processStartTicksSurviveSpacesAndParensInCommandName() {
        val middle = List(18) { "0" }.joinToString(" ")
        assertEquals(
            RootHelperIdentity(73, 190_892),
            RootSequenceProtocol.decodeProcessStat("73 (one ) two (three) S $middle 190892 0 0"),
        )
        assertNull(RootSequenceProtocol.decodeProcessStat("73 (truncated) S 0 0"))
    }

    @Test fun commitRequiresEveryIndexExactlyOnce() {
        val upload = RootSequenceUpload(2)
        assertFalse(upload.append(1, RootSequenceProtocol.encode(note)))
        assertTrue(upload.append(0, RootSequenceProtocol.encode(note)))
        assertNull(upload.commit())
        assertFalse(upload.append(0, RootSequenceProtocol.encode(note)))
        assertTrue(upload.append(1, RootSequenceProtocol.encode(note)))
        assertEquals(listOf(note, note), upload.commit())
        assertFalse(upload.append(2, RootSequenceProtocol.encode(note)))
    }

    @Test fun chunkIsAtomicAndRejectsOversizeCorruptAndUnsortedInput() {
        val upload = RootSequenceUpload(100)
        val same = RootSequenceProtocol.encode(note)
        assertFalse(upload.append(0, List(RootSequenceProtocol.CHUNK_SIZE + 1) { same }.joinToString("~")))
        assertFalse(upload.append(0, "$same~corrupt"))
        assertFalse(upload.append(0, "$same~${RootSequenceProtocol.encode(note.copy(noteAtMs = 70))}"))
        assertEquals(0, upload.received)
        assertTrue(upload.append(0, same))
        assertEquals(1, upload.received)
    }

    @Test fun sequenceCanUseWholeNoteDurationAfterControls() {
        val step = RootSequenceStep(100, listOf(
            RootStroke(0f, 1f, 0, 45),
            RootStroke(0f, 2f, 60, MAX_GESTURE_DURATION_MS)
        ))
        val input = RootSequenceProtocol.encode(step)
        assertTrue(RootSequenceUpload(1).append(0, input))
        assertNull(RootSequenceProtocol.decodeStrokes(input.substringAfter('|')))
        assertNotNull(RootSequenceProtocol.decodeStrokes(input.substringAfter('|'), sequence = true))
    }

    @Test fun acceptsOneHundredThousandNotesInBoundedChunks() {
        val upload = RootSequenceUpload(100_000)
        val encoded = RootSequenceProtocol.encode(note)
        val full = List(RootSequenceProtocol.CHUNK_SIZE) { encoded }.joinToString("~")
        var index = 0
        while (index + RootSequenceProtocol.CHUNK_SIZE <= 100_000) {
            assertTrue(upload.append(index, full))
            index += RootSequenceProtocol.CHUNK_SIZE
        }
        if (index < 100_000) assertTrue(upload.append(index, List(100_000 - index) { encoded }.joinToString("~")))
        assertEquals(100_000, upload.commit()?.size)
    }

    @Test fun typedSequencePermitsIndependentNoteAndControlToOverlap() {
        // Type 0 is a note and type 8 is LOW. -1 means no release dependency.
        val simultaneous = "0,0,40|1.0,2.0,0,45,8,-1;3.0,4.0,0,90,0,-1"
        assertNotNull(RootSequenceProtocol.decodeChunk(simultaneous))
    }

    @Test fun typedUploadRejectsUntypedStepsAndOverlappingBoundariesAtomically() {
        val upload = RootSequenceUpload(2, requireTyped = true)
        val first = "0,0,40,2|1.0,2.0,0,80,0,-1"
        val tooEarly = "82,18,40,5|2.0,2.0,0,25,1,-1"
        val safe = "98,18,40,5|2.0,2.0,0,25,1,-1"
        assertFalse(upload.append(0, RootSequenceProtocol.encode(note)))
        assertFalse(upload.append(0, "$first~$tooEarly"))
        assertEquals(0, upload.received)
        assertTrue(upload.append(0, first))
        assertFalse(upload.append(1, tooEarly))
        assertFalse(upload.append(1, safe.replace(",5|", ",2|")))
        assertTrue(upload.append(1, safe))
        assertEquals(listOf(2, 5), upload.commit()?.map { it.sourceIndex })
    }

    @Test fun invalidDependenciesAndExclusiveControlOverlapNeverReachAWorker() {
        val first = "1.0,2.0,0,44,8,-1"
        val noteStroke = "3.0,4.0,90,45,0,1"
        assertNull(RootSequenceProtocol.decodeChunk("90,0,40|$first;2.0,3.0,43,20,11,0;$noteStroke"))
        assertNull(RootSequenceProtocol.decodeChunk("90,0,40|$first;2.0,3.0,44,20,11,2;$noteStroke"))
        assertNull(RootSequenceProtocol.decodeChunk("90,0,40|$first;2.0,3.0,44,20,11,0;3.0,4.0,90,45,0,9"))
        assertNotNull(RootSequenceProtocol.decodeChunk("90,0,40|$first;2.0,3.0,44,20,11,0;$noteStroke"))
    }
}
