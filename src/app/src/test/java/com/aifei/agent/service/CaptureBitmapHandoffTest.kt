package com.aifei.agent.service

import android.graphics.Bitmap
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CaptureBitmapHandoffTest {

    private suspend fun awaitSink(assigned: () -> Boolean) {
        while (!assigned()) yield()
    }

    @Test
    fun `bitmap finished after cancellation is recycled once`() = runBlocking {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        var sink: CaptureSink<Bitmap>? = null
        val job = launch {
            captureWithHandoff<Bitmap>(1_000, { it.recycle() }) { started -> sink = started }
        }
        awaitSink { sink != null }
        job.cancelAndJoin()

        sink!!.deliver(bitmap)

        assertTrue(bitmap.isRecycled)
    }

    @Test
    fun `successful bitmap stays usable until the owner recycles it`() = runBlocking {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        var sink: CaptureSink<Bitmap>? = null
        val pending = async {
            captureWithHandoff<Bitmap>(1_000, { it.recycle() }) { started -> sink = started }
        }
        yield()
        sink!!.deliver(bitmap)
        val result = pending.await()

        assertNotNull(result)
        assertFalse(bitmap.isRecycled)
        bitmap.recycle()
        assertTrue(bitmap.isRecycled)
    }
}

@RunWith(RobolectricTestRunner::class)
class CapturedBitmapHandoffTest {

    private suspend fun awaitSink(assigned: () -> Boolean) {
        while (!assigned()) yield()
    }

    private fun captured(): CapturedBitmap {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        return CapturedBitmap(bitmap, computeFingerprint(bitmap))
    }

    @Test
    fun `cancelled capture recycles the produced bitmap`() = runBlocking {
        var sink: CaptureSink<CapturedBitmap>? = null
        val job = launch {
            captureBitmapWithHandoff(1_000) { started -> sink = started }
        }
        awaitSink { sink != null }
        job.cancelAndJoin()

        val frame = captured()
        sink!!.deliver(frame)

        assertTrue(frame.bitmap.isRecycled)
    }

    @Test
    fun `successful capture keeps the bitmap until the caller recycles it`() = runBlocking {
        var sink: CaptureSink<CapturedBitmap>? = null
        val pending = async {
            captureBitmapWithHandoff(1_000) { started -> sink = started }
        }
        awaitSink { sink != null }
        val frame = captured()
        sink!!.deliver(frame)
        val result = pending.await()

        assertNotNull(result)
        assertFalse(result!!.bitmap.isRecycled)
        assertTrue(result.bitmap.compress(Bitmap.CompressFormat.JPEG, 75, java.io.ByteArrayOutputStream()))
        result.bitmap.recycle()
        assertTrue(result.bitmap.isRecycled)
    }
}

@RunWith(RobolectricTestRunner::class)
class CaptureScreenshotIntoTest {

    private fun captured(): CapturedBitmap {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        return CapturedBitmap(bitmap, computeFingerprint(bitmap))
    }

    @Test
    fun `production wiring delivers the captured frame to the caller`() = runBlocking {
        val frame = captured()
        val width = withCapturedScreenshot(1_000, take = { active, deliver ->
            assertTrue(active())
            deliver(frame)
        }) { it.bitmap.width }

        assertEquals(4, width)
        assertTrue(frame.bitmap.isRecycled)
    }

    @Test
    fun `production wiring releases a frame that arrives after the timeout`() = runBlocking {
        var deliver: ((CapturedBitmap?) -> Unit)? = null
        val result = withCapturedScreenshot(20, take = { _, sinkDeliver ->
            deliver = sinkDeliver
        }) { it.bitmap.width }

        assertNull(result)
        val frame = captured()
        deliver!!(frame)
        assertTrue(frame.bitmap.isRecycled)
    }

    @Test
    fun `consume recycles the bitmap even when the frame work throws`() = runBlocking {
        val frame = captured()

        runCatching { frame.consume { throw IllegalStateException("encode failed") } }

        assertTrue(frame.bitmap.isRecycled)
    }

    @Test
    fun `consume releases the bitmap exactly once after the frame work`() = runBlocking {
        val frame = captured()

        val value = frame.consume { it.bitmap.width }

        assertEquals(4, value)
        assertTrue(frame.bitmap.isRecycled)
    }
}
