package com.aifei.agent.service

import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.graphics.Bitmap
import android.view.Display
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/**
 * Hand-off point for one captured resource.
 *
 * The callback side calls [deliver] at most once. Ownership moves to the caller only when the
 * coroutine resumes with the value; otherwise the resource is released exactly once. Repeated
 * deliveries of the same instance never release it twice.
 */
internal interface CaptureSink<T : Any> {
    val isActive: Boolean

    fun deliver(value: T?)
}

/**
 * Runs [start] under [timeoutMs] and returns the delivered resource, or null on timeout/failure.
 *
 * Resources are released when the coroutine is cancelled before or while handing them over, so a
 * callback that finishes after the sharing loop stopped cannot leak a Bitmap.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T : Any> captureWithHandoff(
    timeoutMs: Long,
    release: (T) -> Unit,
    start: (CaptureSink<T>) -> Unit,
): T? = withTimeoutOrNull(timeoutMs) {
    suspendCancellableCoroutine { continuation ->
        val sink = object : CaptureSink<T> {
            private val finished = java.util.concurrent.atomic.AtomicBoolean(false)
            private var handedOff: T? = null

            override val isActive: Boolean
                get() = continuation.isActive

            override fun deliver(value: T?) {
                if (!finished.compareAndSet(false, true)) {
                    if (value != null && value !== handedOff) release(value)
                    return
                }
                if (value == null) {
                    if (continuation.isActive) continuation.resume(null)
                    return
                }
                handedOff = value
                continuation.resume(value, onCancellation = { release(value) })
            }
        }
        start(sink)
    }
}

internal data class CapturedBitmap(val bitmap: Bitmap, val fingerprint: FrameFingerprint)

internal fun computeFingerprint(bitmap: Bitmap): FrameFingerprint {
    val thumb = Bitmap.createScaledBitmap(bitmap, FINGERPRINT_SIZE, FINGERPRINT_SIZE, true)
    return try {
        val samples = IntArray(FINGERPRINT_SIZE * FINGERPRINT_SIZE)
        thumb.getPixels(samples, 0, FINGERPRINT_SIZE, 0, 0, FINGERPRINT_SIZE, FINGERPRINT_SIZE)
        FrameFingerprint(samples)
    } finally {
        if (thumb !== bitmap) thumb.recycle()
    }
}

/**
 * Converts a screenshot result into an owned software bitmap. The hardware buffer is always
 * closed, even when the sharing coroutine is no longer active.
 */
internal fun captureFromScreenshot(result: ScreenshotResult, active: Boolean): CapturedBitmap? =
    result.hardwareBuffer.use { buffer ->
        if (!active) return@use null
        runCatching {
            val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                ?: return@runCatching null
            val bitmap = try {
                hardware.copy(Bitmap.Config.ARGB_8888, false)
            } finally {
                hardware.recycle()
            }
            if (bitmap == null) {
                null
            } else {
                try {
                    CapturedBitmap(bitmap, computeFingerprint(bitmap))
                } catch (t: Throwable) {
                    bitmap.recycle()
                    throw t
                }
            }
        }.getOrNull()
    }

/** Production screenshot callback: the single place that hands a captured bitmap to the sink. */
internal fun screenshotCallback(
    active: () -> Boolean,
    deliver: (CapturedBitmap?) -> Unit,
    convert: (ScreenshotResult, Boolean) -> CapturedBitmap? = ::captureFromScreenshot,
): TakeScreenshotCallback = object : TakeScreenshotCallback {
    override fun onSuccess(result: ScreenshotResult) {
        deliver(convert(result, active()))
    }

    override fun onFailure(errorCode: Int) {
        deliver(null)
    }
}

/** Builds the capture entry point used by the sharing loop for the default display. */
internal fun screenshotTaker(
    take: (Int, Executor, TakeScreenshotCallback) -> Unit,
    executor: Executor,
    convert: (ScreenshotResult, Boolean) -> CapturedBitmap? = ::captureFromScreenshot,
): (active: () -> Boolean, deliver: (CapturedBitmap?) -> Unit) -> Unit =
    { active, deliver ->
        takeScreenshotInto(take, Display.DEFAULT_DISPLAY, executor, active, deliver, convert)
    }

/** Requests one screenshot and routes its callback through the production wiring. */
internal fun takeScreenshotInto(
    take: (Int, Executor, TakeScreenshotCallback) -> Unit,
    display: Int,
    executor: Executor,
    active: () -> Boolean,
    deliver: (CapturedBitmap?) -> Unit,
    convert: (ScreenshotResult, Boolean) -> CapturedBitmap? = ::captureFromScreenshot,
) {
    take(display, executor, screenshotCallback(active, deliver, convert))
}

/** Runs frame work under the captured bitmap's lifetime and always recycles it afterwards. */
internal suspend fun <T> CapturedBitmap.consume(block: suspend (CapturedBitmap) -> T): T =
    try {
        block(this)
    } finally {
        if (!bitmap.isRecycled) bitmap.recycle()
    }

/**
 * Captures one frame and runs [block] while the bitmap is alive. The bitmap is always recycled
 * afterwards, so callers cannot forget the release path.
 */
internal suspend fun <T> withCapturedScreenshot(
    timeoutMs: Long,
    take: (active: () -> Boolean, deliver: (CapturedBitmap?) -> Unit) -> Unit,
    block: suspend (CapturedBitmap) -> T,
): T? = captureBitmapWithHandoff(timeoutMs) { sink ->
    take({ sink.isActive }, sink::deliver)
}?.consume(block)

internal suspend fun captureBitmapWithHandoff(
    timeoutMs: Long,
    start: (CaptureSink<CapturedBitmap>) -> Unit,
): CapturedBitmap? = captureWithHandoff(timeoutMs, release = { it.bitmap.recycle() }, start = start)

internal const val FINGERPRINT_SIZE = 32
