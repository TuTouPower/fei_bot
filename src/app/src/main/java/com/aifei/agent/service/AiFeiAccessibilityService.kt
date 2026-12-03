package com.aifei.agent.service

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.util.Base64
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

internal enum class StandbyMode { NONE, STANDALONE, MAC_SHARE }

internal data class SharingState(
    val connected: Boolean = false,
    val sharing: Boolean = false,
    val standbyMode: StandbyMode = StandbyMode.NONE,
    val phase: ConnectionPhase = ConnectionPhase.IDLE,
    val message: String = "未待命",
    val detail: String? = null,
    val onDemandCaptures: Long = 0L,
)

class AiFeiAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val screenshotExecutor = Executors.newSingleThreadExecutor()
    private val controls by lazy { SharingNotification(this) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val onDemandCaptureCounter = AtomicLong(0L)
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

    internal fun canCaptureNow(): Boolean = canCapture()

    internal fun isDeviceLocked(): Boolean = keyguard.isKeyguardLocked || !power.isInteractive

    internal fun onDemandCaptureCount(): Long = onDemandCaptureCounter.get()

    /**
     * 独立助手低功耗待命（闭眼休眠）：
     * 无需电脑配对、无需局域网 Wi-Fi，不启动任何定时截图协程，空闲期严格零截图。
     */
    internal fun startStandaloneStandby() {
        if (!canShowControls()) return
        val existingJob = sharingJob
        sharingJob = null
        existingJob?.cancel()
        showForeground(standalone = true)
        status.value = SharingState(
            connected = true,
            sharing = true,
            standbyMode = StandbyMode.STANDALONE,
            phase = ConnectionPhase.CONNECTED,
            message = "独立待命中（闭眼休眠）",
            detail = "空闲零截图；收到任务时按需实时看屏",
            onDemandCaptures = onDemandCaptureCounter.get(),
        )
    }

    internal var onDemandShotHook: (((CaptureShotResult) -> Unit) -> Unit)? = null

    /** 仅在本地任务步内显式调用的单次按需截图，完成后立即释放 Bitmap，不做轮询。 */
    internal fun captureOnDemandShot(timeoutMs: Long = CAPTURE_TIMEOUT_MS): CaptureShotResult {
        if (!canCapture()) return CaptureShotResult.Failed("屏幕已锁定或熄屏")
        val latch = CountDownLatch(1)
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        var outcome: CaptureShotResult = CaptureShotResult.Failed("截图超时")
        val hook = onDemandShotHook
        if (hook != null) {
            hook { result ->
                if (!timedOut.get()) {
                    if (result is CaptureShotResult.Success) {
                        val count = onDemandCaptureCounter.incrementAndGet()
                        status.update { it.copy(onDemandCaptures = count) }
                    }
                    outcome = result
                }
                latch.countDown()
            }
        } else {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val captured = captureFromScreenshot(result, active = !timedOut.get())
                        outcome = if (captured == null) {
                            CaptureShotResult.Failed("当前画面无法解码")
                        } else {
                            try {
                                val encoded = encode(captured.bitmap)
                                if (encoded == null) {
                                    CaptureShotResult.Failed("当前画面编码失败")
                                } else {
                                    val count = onDemandCaptureCounter.incrementAndGet()
                                    status.update { it.copy(onDemandCaptures = count) }
                                    CaptureShotResult.Success(
                                        jpegBase64 = Base64.encodeToString(encoded.jpeg, Base64.NO_WRAP),
                                        digest = sha256Hex(encoded.jpeg),
                                        capturedAtMs = SystemClock.elapsedRealtime(),
                                        width = encoded.screenWidth,
                                        height = encoded.screenHeight,
                                    )
                                }
                            } finally {
                                if (!captured.bitmap.isRecycled) captured.bitmap.recycle()
                            }
                        }
                        latch.countDown()
                    }

                    override fun onFailure(errorCode: Int) {
                        outcome = classifyScreenshotError(errorCode)
                        latch.countDown()
                    }
                },
            )
        }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            timedOut.set(true)
            return CaptureShotResult.Failed("无障碍截图超时")
        }
        return outcome
    }

    internal fun classifyScreenshotError(errorCode: Int): CaptureShotResult = when (errorCode) {
        ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> CaptureShotResult.RateLimited
        ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> CaptureShotResult.SecureBlocked
        else -> CaptureShotResult.Failed("无障碍截图失败($errorCode)")
    }

    internal fun startSharing(pairing: ReceiverPairing) {
        if (sharingJob != null || !canShowControls()) return
        showForeground(standalone = false)
        status.value = SharingState(
            connected = true,
            sharing = true,
            standbyMode = StandbyMode.MAC_SHARE,
            phase = ConnectionPhase.CONNECTING,
            message = "正在连接接收端…",
            onDemandCaptures = onDemandCaptureCounter.get(),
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

                    val nextDelayMs = withCapturedScreenshot(
                        timeoutMs = CAPTURE_TIMEOUT_MS,
                        take = screenshotTaker(
                            take = ::takeScreenshot,
                            executor = screenshotExecutor
                        )
                    ) { captured ->
                        if (!canCapture()) {
                            throttle.reset()
                            backoff.reset()
                            report(ConnectionPhase.PAUSED, "屏幕已锁定或熄屏，暂停共享")
                            IDLE_POLL_INTERVAL_MS
                        } else {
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
                        }
                    } ?: run {
                        report(ConnectionPhase.PAUSED, "当前画面无法捕获，等待下一帧")
                        IDLE_POLL_INTERVAL_MS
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

    internal fun stopSharing(message: String = "未待命") {
        val job = sharingJob
        sharingJob = null
        job?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        controls.hide()
        status.value = SharingState(
            connected = instance === this,
            sharing = false,
            standbyMode = StandbyMode.NONE,
            phase = ConnectionPhase.IDLE,
            message = message,
            detail = null,
            onDemandCaptures = onDemandCaptureCounter.get(),
        )
    }

    private fun showForeground(standalone: Boolean) {
        val notification = controls.build(standalone)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                SharingNotification.ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(SharingNotification.ID, notification)
        }
    }

    private fun report(phase: ConnectionPhase, message: String, detail: String? = null) {
        status.update { it.copy(phase = phase, message = message, detail = detail) }
    }

    private fun canCapture(): Boolean =
        CaptureGate.shouldCapture(power.isInteractive, keyguard.isKeyguardLocked)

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

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private data class JpegFrame(val jpeg: ByteArray, val screenWidth: Int, val screenHeight: Int)

    companion object {
        private const val TAG = "AiFeiScreen"
        private const val IDLE_POLL_INTERVAL_MS = 1_000L
        private const val CAPTURE_TIMEOUT_MS = 4_000L
        private const val ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT = 3
        private const val ERROR_TAKE_SCREENSHOT_SECURE_WINDOW = 6
        private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss")
        private val status = MutableStateFlow(SharingState())
        internal val state = status.asStateFlow()
        internal var instance: AiFeiAccessibilityService? = null
            private set
    }
}
