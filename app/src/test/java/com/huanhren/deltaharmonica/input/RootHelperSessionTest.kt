package com.huanhren.deltaharmonica.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.io.PrintStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class RootHelperSessionTest {
    @Test fun untypedMultiTouchIsRejectedBeforeAnyNativeDispatch() {
        val actions = LinkedBlockingQueue<RootTouchKind>()
        Helper(inject = actions::offer).use { helper ->
            helper.send(1, "PLAY 10,20,0,44;30,40,10,1000")
            assertEquals("DONE FAILED -1 -1", helper.receive().payload)
            assertTrue(actions.isEmpty())
            helper.send(0, "PING")
            assertEquals("PONG", helper.receive().payload)
        }
    }

    @Test fun orphanedIdleHelperQuitsEvenWithStdinStillOpen() {
        Helper(leaseMs = 50, shutdownMs = 0) { error("Idle helper must never inject") }.use { helper ->
            helper.time.set(50)
            assertEquals("CLOSED", helper.receive().payload)
            assertTrue(helper.terminated.await(2, TimeUnit.SECONDS))
        }
    }

    @Test fun orphanedHelperReleasesAnOwnedDownBeforeItsCleanupReceipt() {
        val actions = LinkedBlockingQueue<RootTouchKind>()
        Helper(leaseMs = 50, shutdownMs = 100, inject = actions::offer).use { helper ->
            helper.send(1, "PLAY 10,20,0,1000")
            assertEquals(RootTouchKind.DOWN, actions.poll(2, TimeUnit.SECONDS))
            helper.time.set(50)
            assertEquals(RootTouchKind.UP, actions.poll(2, TimeUnit.SECONDS))
            assertEquals("DONE TRANSPORT 0 50", helper.receive().payload)
            helper.time.set(150)
            assertEquals("CLOSED", helper.receive().payload)
            assertTrue(helper.terminated.await(2, TimeUnit.SECONDS))
        }
    }

    @Test fun absentUpAndCancelProofRetainsTheAffectedPointerThroughEof() {
        val actions = LinkedBlockingQueue<RootTouchKind>()
        Helper { kind ->
            actions.offer(kind)
            kind == RootTouchKind.DOWN
        }.use { helper ->
            helper.send(1, "PLAY 10,20,0,20")
            assertEquals(RootTouchKind.DOWN, actions.poll(2, TimeUnit.SECONDS))
            helper.time.set(20)
            assertEquals(RootTouchKind.UP, actions.poll(2, TimeUnit.SECONDS))
            assertEquals(RootTouchKind.CANCEL, actions.poll(2, TimeUnit.SECONDS))
            assertEquals("DONE UNCONFIRMED 0 -1", helper.receive().payload)
            helper.endCommands()
            assertEquals("UNCONFIRMED POINTERS 0", helper.receive().payload)
        }
    }

    private class Helper(
        leaseMs: Long = 4_000,
        shutdownMs: Long = 1_000,
        inject: (RootTouchKind) -> Boolean,
    ) : AutoCloseable {
        val time = AtomicLong()
        val terminated = CountDownLatch(1)
        private val commands = PipedInputStream(4_096)
        private val peer = PipedOutputStream(commands)
        private val replies = LinkedBlockingQueue<String>()
        private val stdout = PrintStream(object : OutputStream() {
            private val line = StringBuilder()
            override fun write(byte: Int) {
                if (byte == '\n'.code) {
                    replies.offer(line.toString().trimEnd('\r'))
                    line.clear()
                } else line.append(byte.toChar())
            }
        }, true)
        private val helper = RootHelperSession(
            SESSION, time::get, commands.bufferedReader(), stdout,
            inject = { kind, _, _, _, _ -> inject(kind) },
            terminate = {
                terminated.countDown()
                endCommands()
            },
            watchdog = RootDispatcherWatchdog(time::get, transportBudgetMs = shutdownMs, leaseBudgetMs = leaseMs, sessionId = SESSION),
        )
        private val job = FutureTask { helper.run(RootHelperIdentity(77, 108), watchVolume = false) }
        private val dispatcherId: String

        init {
            Thread(job, "LoopbackRootHelper").apply { isDaemon = true; start() }
            val ready = receive()
            assertEquals("READY ${RootSequenceProtocol.VERSION} 77 108", ready.payload)
            dispatcherId = ready.dispatcherId
            send(0, "PING")
            assertEquals("PONG", receive().payload)
        }

        fun send(operation: Long, payload: String) {
            peer.write((RootSequenceProtocol.encodeFrame(SESSION, dispatcherId, operation, payload) + "\n").toByteArray())
            peer.flush()
        }

        fun receive(): RootProtocolFrame = checkNotNull(RootSequenceProtocol.decodeFrame(
            checkNotNull(replies.poll(3, TimeUnit.SECONDS)) { "No helper reply" }, SESSION,
        ))

        fun endCommands() = peer.close()

        override fun close() {
            endCommands()
            try { job.get(3, TimeUnit.SECONDS) }
            finally { stdout.close() }
        }
    }

    private companion object {
        const val SESSION = "2a1e96c6-c578-4f21-92ed-b4dcbbe13caa"
    }
}
