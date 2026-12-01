package com.aifei.agent.service

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.aifei.agent.net.ConnectionPhase
import com.aifei.agent.net.ReceiverPairing
import com.aifei.agent.net.ReconnectBackoffPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.roundToInt

internal data class SharingState(
    val connected: Boolean = false,
    val sharing: Boolean = false,
    val phase: ConnectionPhase = ConnectionPhase.IDLE,
    val message: String = "未共享",
    val detail: String? = null
)

class AiFeiAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val screenshotExecutor = Executors.newSingleThreadExecutor()
    private val controls by lazy { SharingNotification(this) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var sharingJob: Job? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "Screen capture service connected")
        stopSharing()
        instance = this
        status.value = SharingState(connected = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) {
            stopSharing()
            instance = null
            status.value = SharingState()
        }
        scope.cancel()
        screenshotExecutor.shutdown()
        super.onDestroy()
    }

    internal fun canShowControls(): Boolean = controls.isEnabled()

    internal fun startSharing(pairing: ReceiverPairing) {
        if (sharingJob != null || !canShowControls()) return
        controls.show()
        status.value = SharingState(
            connected = true,
            sharing = true,
            phase = ConnectionPhase.CONNECTING,
            message = "正在连接接收端…"
        )
        sharingJob = scope.launch(start = CoroutineStart.LAZY) {
            val wifiNetworks = linkedSetOf<Network>()
            val wifiCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    wifiNetworks.add(network)
                }

                override fun onLost(network: Network) {
                    wifiNetworks.remove(network)
                }
            }
            val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            connectivity.registerNetworkCallback(request, wifiCallback, Handler(mainLooper))
            val throttle = FrameThrottlePolicy()
            val backoff = ReconnectBackoffPolicy()
            var sent = 0
            var lastSuccessTime: String? = null
            try {
                while (isActive) {
                    if (!canShowControls()) {
                        stopSharing("通知已关闭，共享停止")
                        return@launch
                    }
                    val wifi = wifiNetworks.lastOrNull()
                    if (!canCapture()) {
                        throttle.reset()
                        backoff.reset()
                        report(ConnectionPhase.PAUSED, "屏幕已锁定或熄屏，暂停共享")
                        delay(IDLE_POLL_INTERVAL_MS)
                        continue
                    }
                    if (wifi == null) {
                        throttle.reset()
                        backoff.reset()
                        report(ConnectionPhase.PAUSED, "等待连接 Wi-Fi")
                        delay(IDLE_POLL_INTERVAL_MS)
                        continue
                    }

                    val captured = withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { captureBitmap() }
                    if (!canCapture()) {
                        captured?.bitmap?.recycle()
                        throttle.reset()
                        backoff.reset()
                        report(ConnectionPhase.PAUSED, "屏幕已锁定或熄屏，暂停共享")
                        delay(IDLE_POLL_INTERVAL_MS)
                        continue
                    }
                    if (captured == null) {
                        report(ConnectionPhase.PAUSED, "当前画面无法捕获，等待下一帧")
                        delay(IDLE_POLL_INTERVAL_MS)
                        continue
                    }

                    val nextDelayMs = try {
                        val nowMs = SystemClock.elapsedRealtime()
                        val decision = throttle.evaluate(
                            fingerprint = captured.fingerprint,
                            nowMs = nowMs,
                            forceSend = backoff.consecutiveFailures > 0
                        )
                        if (!decision.shouldSend) {
                            val text = SharingStatusFormatter.connected(sent, decision.isThrottled, lastSuccessTime)
                            report(ConnectionPhase.CONNECTED, text.message, text.detail)
                            decision.nextDelayMs
                        } else {
                            val frame = encode(captured.bitmap)
                            if (frame == null) {
                                report(ConnectionPhase.PAUSED, "当前画面编码失败，等待下一帧")
                                IDLE_POLL_INTERVAL_MS
                            } else {
                                try {
                                    pairing.sendFrame(wifi, frame.jpeg, frame.screenWidth, frame.screenHeight)
                                    throttle.markSent(captured.fingerprint, nowMs)
                                    backoff.onSuccess()
                                    sent++
                                    lastSuccessTime = LocalTime.now().format(TIME_FORMATTER)
                                    val text = SharingStatusFormatter.connected(
                                        sentCount = sent,
                                        isThrottled = decision.isThrottled,
                                        lastSuccessTime = lastSuccessTime
                                    )
                                    report(ConnectionPhase.CONNECTED, text.message, text.detail)
                                    decision.nextDelayMs
                                } catch (e: IOException) {
                                    val failure = backoff.onFailure(e.message)
                                    val text = SharingStatusFormatter.failure(failure)
                                    report(failure.phase, text.message, text.detail)
                                    failure.delayMs
                                }
                            }
                        }
                    } finally {
                        if (!captured.bitmap.isRecycled) {
                            captured.bitmap.recycle()
                        }
                    }
                    delay(nextDelayMs)
                }
            } finally {
                connectivity.unregisterNetworkCallback(wifiCallback)
                if (sharingJob === coroutineContext.job) stopSharing()
            }
        }
        sharingJob?.start()
    }

    internal fun stopSharing(message: String = "未共享") {
        val job = sharingJob
        sharingJob = null
        job?.cancel()
        controls.hide()
        status.value = SharingState(
            connected = instance === this,
            phase = ConnectionPhase.IDLE,
            message = message,
            detail = null
        )
    }

    private fun report(phase: ConnectionPhase, message: String, detail: String? = null) {
        status.value = status.value.copy(phase = phase, message = message, detail = detail)
    }

    private fun canCapture(): Boolean = power.isInteractive && !keyguard.isKeyguardLocked

    private suspend fun captureBitmap(): CapturedBitmap? = suspendCancellableCoroutine { continuation ->
        takeScreenshot(Display.DEFAULT_DISPLAY, screenshotExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val captured = result.hardwareBuffer.use { buffer ->
                    if (!continuation.isActive) return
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
                continuation.resume(captured)
            }

            override fun onFailure(errorCode: Int) {
                continuation.resume(null)
            }
        })
    }

    private fun computeFingerprint(bitmap: Bitmap): FrameFingerprint {
        val thumb = Bitmap.createScaledBitmap(bitmap, FINGERPRINT_SIZE, FINGERPRINT_SIZE, true)
        return try {
            val samples = IntArray(FINGERPRINT_SIZE * FINGERPRINT_SIZE)
            thumb.getPixels(samples, 0, FINGERPRINT_SIZE, 0, 0, FINGERPRINT_SIZE, FINGERPRINT_SIZE)
            FrameFingerprint(samples)
        } finally {
            if (thumb !== bitmap) thumb.recycle()
        }
    }

    private fun encode(bitmap: Bitmap): JpegFrame? {
        val ratio = (1_600f / maxOf(bitmap.width, bitmap.height)).coerceAtMost(1f)
        val scaled = if (ratio < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).roundToInt().coerceAtLeast(1),
                (bitmap.height * ratio).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        return try {
            val jpeg = ByteArrayOutputStream()
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, 75, jpeg)) return null
            JpegFrame(jpeg.toByteArray(), bitmap.width, bitmap.height)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private data class CapturedBitmap(val bitmap: Bitmap, val fingerprint: FrameFingerprint)

    private data class JpegFrame(val jpeg: ByteArray, val screenWidth: Int, val screenHeight: Int)

    companion object {
        private const val TAG = "AiFeiScreen"
        private const val IDLE_POLL_INTERVAL_MS = 1_000L
        private const val CAPTURE_TIMEOUT_MS = 4_000L
        private const val FINGERPRINT_SIZE = 32
        private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss")
        private val status = MutableStateFlow(SharingState())
        internal val state = status.asStateFlow()
        internal var instance: AiFeiAccessibilityService? = null
            private set
    }
}
