package com.aifei.agent.service

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureHandoffTest {

    private suspend fun awaitSink(assigned: () -> Boolean) {
        while (!assigned()) yield()
    }

    @Test
    fun `successful capture delivers resource and owner releases it once`() = runBlocking {
        val releases = AtomicInteger()
        var sink: CaptureSink<String>? = null
        val pending = async {
            captureWithHandoff(1_000, { releases.incrementAndGet() }) { started -> sink = started }
        }
        awaitSink { sink != null }
        val started = requireNotNull(sink)
        assertTrue(started.isActive)

        started.deliver("frame")

        val result = pending.await()
        assertEquals("frame", result)
        assertEquals(0, releases.get())

        releases.incrementAndGet()
        assertEquals(1, releases.get())
    }

    @Test
    fun `resource delivered after cancellation is released exactly once`() = runBlocking {
        val releases = AtomicInteger()
        var sink: CaptureSink<String>? = null
        val job = launch {
            captureWithHandoff(1_000, { releases.incrementAndGet() }) { started -> sink = started }
        }
        awaitSink { sink != null }
        val started = requireNotNull(sink)

        job.cancelAndJoin()
        assertFalse(started.isActive)

        started.deliver("late frame")
        started.deliver("another frame")

        assertEquals(2, releases.get())
    }

    @Test
    fun `resource delivered after timeout is released`() = runBlocking {
        val releases = AtomicInteger()
        var sink: CaptureSink<String>? = null

        val result = captureWithHandoff(20, { releases.incrementAndGet() }) { started -> sink = started }

        assertNull(result)
        val started = requireNotNull(sink)
        assertFalse(started.isActive)
        started.deliver("late frame")
        assertEquals(1, releases.get())
    }

    @Test
    fun `delivering the same instance twice releases it once`() = runBlocking {
        val releases = AtomicInteger()
        var sink: CaptureSink<String>? = null
        val job = launch {
            captureWithHandoff(1_000, { releases.incrementAndGet() }) { started -> sink = started }
        }
        awaitSink { sink != null }
        job.cancelAndJoin()

        val frame = "frame"
        sink!!.deliver(frame)
        sink!!.deliver(frame)

        assertEquals(1, releases.get())
    }

    @Test
    fun `failure result delivers null without releasing a resource`() = runBlocking {
        val releases = AtomicInteger()
        val pending = async {
            captureWithHandoff<String>(1_000, { releases.incrementAndGet() }) { sink ->
                sink.deliver(null)
            }
        }

        assertNull(pending.await())
        assertEquals(0, releases.get())
    }

    @Test
    fun `cancellation before any result never invents a resource`() = runBlocking {
        val releases = AtomicInteger()
        val job = launch {
            captureWithHandoff<String>(1_000, { releases.incrementAndGet() }) { }
        }
        yield()
        job.cancelAndJoin()
        assertEquals(0, releases.get())
    }
}
