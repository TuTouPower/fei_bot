package com.aifei.agent.service

import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Executor
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScreenshotCallbackTest {

    private fun buffer(): HardwareBuffer = HardwareBuffer.create(
        4,
        4,
        HardwareBuffer.RGBA_8888,
        1,
        HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE
    )

    private fun result(buffer: HardwareBuffer): ScreenshotResult {
        val constructor = ScreenshotResult::class.java.getDeclaredConstructor(
            HardwareBuffer::class.java,
            ColorSpace::class.java,
            Long::class.javaPrimitiveType
        )
        constructor.isAccessible = true
        return constructor.newInstance(buffer, ColorSpace.get(ColorSpace.Named.SRGB), 0L)
    }

    @Test
    fun `successful callback delivers the converted bitmap exactly once`() {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val captured = CapturedBitmap(bitmap, computeFingerprint(bitmap))
        var delivered: CapturedBitmap? = null
        var calls = 0
        val callback = screenshotCallback({ true }, { delivered = it; calls++ }) { _, _ -> captured }

        callback.onSuccess(result(buffer()))

        assertEquals(1, calls)
        assertTrue(delivered === captured)
        bitmap.recycle()
    }

    @Test
    fun `inactive converter closes the hardware buffer and delivers nothing`() {
        var delivered: CapturedBitmap? = null
        var calls = 0
        val callback = screenshotCallback({ false }, { delivered = it; calls++ })
        val hardware = buffer()

        callback.onSuccess(result(hardware))

        assertEquals(1, calls)
        assertNull(delivered)
        assertTrue(hardware.isClosed)
    }

    @Test
    fun `take wiring passes the caller's active check and delivery into the callback`() {
        var delivered: CapturedBitmap? = null
        var conversionActive: Boolean? = null
        var calls = 0
        var callback: TakeScreenshotCallback? = null

        takeScreenshotInto(
            take = { _, _, handed -> callback = handed },
            display = 0,
            executor = Executor { it.run() },
            active = { false },
            deliver = { delivered = it; calls++ },
            convert = { _, active -> conversionActive = active; null }
        )
        callback!!.onSuccess(result(buffer()))

        assertEquals(false, conversionActive)
        assertEquals(1, calls)
        assertNull(delivered)
    }

    @Test
    fun `screenshot taker forwards the active check and delivery to the default display`() {
        var callback: TakeScreenshotCallback? = null
        var displaySeen = -1
        var conversionActive: Boolean? = null
        var delivered: CapturedBitmap? = null
        var calls = 0
        val executor = Executor { it.run() }

        val taker = screenshotTaker(
            take = { display, seenExecutor, handed ->
                displaySeen = display
                assertTrue(seenExecutor === executor)
                callback = handed
            },
            executor = executor,
            convert = { _, active -> conversionActive = active; null }
        )

        taker({ false }, { delivered = it; calls++ })
        callback!!.onSuccess(result(buffer()))

        assertEquals(Display.DEFAULT_DISPLAY, displaySeen)
        assertEquals(false, conversionActive)
        assertEquals(1, calls)
        assertNull(delivered)
    }

    @Test
    fun `failure callback delivers null`() {
        var delivered: CapturedBitmap? = null
        var calls = 0
        val callback = screenshotCallback({ true }, { delivered = it; calls++ })

        callback.onFailure(7)

        assertEquals(1, calls)
        assertNull(delivered)
    }
}
