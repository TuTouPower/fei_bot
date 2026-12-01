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
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.aifei.agent.net.ReceiverPairing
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
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.roundToInt

internal data class SharingState(
    val connected: Boolean = false,
    val sharing: Boolean = false,
    val message: String = "未共享"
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
        status.value = SharingState(connected = true, sharing = true, message = "正在连接接收端…")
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
            var sent = 0
            try {
                while (isActive) {
                    if (!canShowControls()) {
                        stopSharing("通知已关闭，共享停止")
                        return@launch
                    }
                    val wifi = wifiNetworks.lastOrNull()
                    if (!canCapture()) {
                        report("屏幕已锁定或熄屏，暂停共享")
                    } else if (wifi == null) {
                        report("等待连接 Wi-Fi")
                    } else {
                        try {
                            val frame = withTimeoutOrNull(4_000L) { captureFrame() }
                            when {
                                !canCapture() -> report("屏幕已锁定或熄屏，暂停共享")
                                frame == null -> report("当前画面无法捕获，等待下一帧")
                                else -> {
                                    pairing.sendFrame(wifi, frame.jpeg, frame.screenWidth, frame.screenHeight)
                                    sent++
                                    report("正在共享 · 已发送 $sent 帧")
                                }
                            }
                        } catch (e: IOException) {
                            report("等待接收端：${e.message ?: "连接失败"}")
                        }
                    }
                    delay(1_000L)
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
        status.value = SharingState(connected = instance === this, message = message)
    }

    private fun report(message: String) {
        status.value = status.value.copy(message = message)
    }

    private fun canCapture(): Boolean = power.isInteractive && !keyguard.isKeyguardLocked

    private suspend fun captureFrame(): JpegFrame? = suspendCancellableCoroutine { continuation ->
        takeScreenshot(Display.DEFAULT_DISPLAY, screenshotExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val frame = result.hardwareBuffer.use { buffer ->
                    if (!continuation.isActive) return
                    runCatching {
                        val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                            ?: return@runCatching null
                        val bitmap = try {
                            hardware.copy(Bitmap.Config.ARGB_8888, false)
                        } finally {
                            hardware.recycle()
                        }
                        bitmap?.let { encode(it) }
                    }.getOrNull()
                }
                continuation.resume(frame)
            }

            override fun onFailure(errorCode: Int) {
                continuation.resume(null)
            }
        })
    }

    private fun encode(bitmap: Bitmap): JpegFrame? {
        try {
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
            try {
                val jpeg = ByteArrayOutputStream()
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, 75, jpeg)) return null
                return JpegFrame(jpeg.toByteArray(), bitmap.width, bitmap.height)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private data class JpegFrame(val jpeg: ByteArray, val screenWidth: Int, val screenHeight: Int)

    companion object {
        private const val TAG = "AiFeiScreen"
        private val status = MutableStateFlow(SharingState())
        internal val state = status.asStateFlow()
        internal var instance: AiFeiAccessibilityService? = null
            private set
    }
}
