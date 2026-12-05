package com.autopilot.obd.obd.commands

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.TimeoutCancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * Serialisation tests for the adapter command queue.
 *
 * A serial ELM327 can only handle one request at a time. If two coroutines are ever allowed inside
 * the block together, responses interleave and every reading after that is wrong.
 */
class CommandQueueTest {

    @Test
    fun `commands never overlap`() = runTest {
        val queue = CommandQueue(defaultTimeoutMs = 5_000)
        val active = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)

        val jobs = (1..12).map {
            async {
                queue.execute("010C") {
                    val now = active.incrementAndGet()
                    maxConcurrent.updateAndGet { previous -> maxOf(previous, now) }
                    delay(5)
                    active.decrementAndGet()
                }
            }
        }
        jobs.forEach { it.await() }

        assertEquals("commands must run one at a time", 1, maxConcurrent.get())
    }

    @Test
    fun `commands execute in submission order`() = runTest {
        val queue = CommandQueue(defaultTimeoutMs = 5_000)
        val order = mutableListOf<Int>()

        (1..6).map { index ->
            async { queue.execute("01%02X".format(index)) { order += index } }
        }.forEach { it.await() }

        assertEquals((1..6).toList(), order)
    }

    @Test
    fun `a slow command times out and is recorded`() = runBlocking {
        val queue = CommandQueue(defaultTimeoutMs = 30)

        try {
            queue.execute("0100") { delay(2_000) }
            fail("expected the queue to time out")
        } catch (expected: TimeoutCancellationException) {
            // expected
        }

        assertEquals(1L, queue.stats.value.timeouts)
        assertEquals(1L, queue.stats.value.failures)
        assertEquals(0, queue.stats.value.queued)
    }

    @Test
    fun `the onTimeout hook fires once per timeout`() = runBlocking {
        var fired = 0
        val queue = CommandQueue(defaultTimeoutMs = 20, onTimeout = { fired++ })

        runCatching { queue.execute("0100") { delay(500) } }

        assertEquals(1, fired)
    }

    @Test
    fun `a failed command does not wedge the queue`() = runTest {
        val queue = CommandQueue(defaultTimeoutMs = 1_000)

        runCatching { queue.execute("01FF") { throw IllegalStateException("adapter said no") } }

        // The next command must still run.
        val result = queue.execute("010C") { 42 }
        assertEquals(42, result)
        assertEquals(1L, queue.stats.value.failures)
    }

    @Test
    fun `latency and completion stats accumulate`() = runTest {
        val queue = CommandQueue(defaultTimeoutMs = 1_000)

        queue.execute("0100") { delay(10) }
        queue.execute("010C") { delay(10) }

        assertEquals(2L, queue.stats.value.completed)
        assertTrue(queue.stats.value.lastLatencyMs >= 0)
    }

    @Test
    fun `timeout is clamped to a sane range`() {
        val queue = CommandQueue(defaultTimeoutMs = 4_000)
        queue.currentTimeoutMs = 10
        assertEquals(500L, queue.currentTimeoutMs)

        queue.currentTimeoutMs = 99_999
        assertEquals(30_000L, queue.currentTimeoutMs)
    }

    @Test
    fun `resetStats clears counters for a new connection`() = runTest {
        val queue = CommandQueue(defaultTimeoutMs = 1_000)
        queue.execute("0100") { Unit }
        assertTrue(queue.stats.value.completed > 0)

        queue.resetStats()

        assertEquals(0L, queue.stats.value.completed)
        assertEquals(0, queue.stats.value.queued)
    }
}
