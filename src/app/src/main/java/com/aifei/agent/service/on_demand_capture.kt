package com.aifei.agent.service

import com.aifei.agent.agent.AgentFrame
import com.aifei.agent.agent.FrameSource
import com.aifei.agent.agent.HardStopController
import java.util.concurrent.atomic.AtomicLong

/** 单次按需无障碍截图结果，显式区分系统冷却限频与 FLAG_SECURE 防截屏窗口。 */
internal sealed class CaptureShotResult {
    data class Success(
        val jpegBase64: String,
        val digest: String,
        val capturedAtMs: Long,
        val width: Int = 1080,
        val height: Int = 2400,
    ) : CaptureShotResult()

    object RateLimited : CaptureShotResult()
    object SecureBlocked : CaptureShotResult()
    data class Failed(val reason: String) : CaptureShotResult()
}

/**
 * 平时闭眼休眠、任务期按需取屏画面源：
 * - 空闲待命期绝不启动定时轮询，captureCount 保持 0；
 * - 仅在 latest() / waitNewerThan() 被任务步显式调用时触发单次无障碍截图；
 * - 内置 >=360ms 最小节拍（d005 实测魅族 20 冷却约 333ms）与限频码 3 有界退避重试；
 * - 急停或锁屏时立即返回 null，不产生额外截图。
 */
internal class OnDemandFrameSource(
    private val captureOneShot: () -> CaptureShotResult,
    private val canCapture: () -> Boolean,
    private val stop: HardStopController,
    private val clockMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val rateLimitBackoffMs: Long = DEFAULT_RATE_LIMIT_BACKOFF_MS,
    private val maxRateLimitRetries: Int = DEFAULT_MAX_RATE_LIMIT_RETRIES,
) : FrameSource {
    private val seqGenerator = AtomicLong(0L)
    private val captures = AtomicLong(0L)
    @Volatile
    private var lastShotMs: Long = -1L

    @Volatile
    var lastFrameSecure: Boolean = false
        private set

    val captureCount: Long
        get() = captures.get()

    override fun latest(): AgentFrame? = captureWithPacing(timeoutMs = DEFAULT_SINGLE_SHOT_TIMEOUT_MS)

    override fun waitNewerThan(seq: Long, timeoutMs: Long): AgentFrame? {
        val frame = captureWithPacing(timeoutMs) ?: return null
        return if (frame.seq > seq) frame else null
    }

    private fun captureWithPacing(timeoutMs: Long): AgentFrame? {
        if (stop.isStopped() || !canCapture()) return null
        val deadline = clockMs() + timeoutMs.coerceAtLeast(minIntervalMs)
        waitMinimumInterval(deadline)
        if (stop.isStopped() || !canCapture()) return null

        var backoff = rateLimitBackoffMs
        for (attempt in 0..maxRateLimitRetries) {
            if (stop.isStopped() || !canCapture()) return null
            lastShotMs = clockMs()
            when (val result = captureOneShot()) {
                is CaptureShotResult.Success -> {
                    lastFrameSecure = false
                    captures.incrementAndGet()
                    val nextSeq = seqGenerator.incrementAndGet()
                    return AgentFrame(
                        seq = nextSeq,
                        jpegBase64 = result.jpegBase64,
                        digest = result.digest,
                        capturedAtMs = result.capturedAtMs,
                        width = result.width,
                        height = result.height,
                    )
                }
                CaptureShotResult.SecureBlocked -> {
                    lastFrameSecure = true
                    return null
                }
                CaptureShotResult.RateLimited -> {
                    if (attempt >= maxRateLimitRetries) return null
                    val remaining = deadline - clockMs()
                    if (remaining <= 0L) return null
                    sleepInterruptibly(minOf(backoff, remaining))
                    backoff = (backoff * 2).coerceAtMost(MAX_RATE_LIMIT_BACKOFF_MS)
                }
                is CaptureShotResult.Failed -> return null
            }
        }
        return null
    }

    private fun waitMinimumInterval(deadline: Long) {
        val previous = lastShotMs
        if (previous < 0L) return
        val elapsed = clockMs() - previous
        val needWait = minIntervalMs - elapsed
        if (needWait <= 0L) return
        val remaining = deadline - clockMs()
        if (remaining > 0L) {
            sleepInterruptibly(minOf(needWait, remaining))
        }
    }

    private fun sleepInterruptibly(ms: Long) {
        var remaining = ms.coerceAtLeast(0L)
        while (remaining > 0L && !stop.isStopped()) {
            val slice = minOf(remaining, SLEEP_SLICE_MS)
            sleeper(slice)
            remaining -= slice
        }
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 360L
        const val DEFAULT_RATE_LIMIT_BACKOFF_MS = 400L
        const val MAX_RATE_LIMIT_BACKOFF_MS = 1_100L
        const val DEFAULT_MAX_RATE_LIMIT_RETRIES = 2
        const val DEFAULT_SINGLE_SHOT_TIMEOUT_MS = 3_000L
        private const val SLEEP_SLICE_MS = 50L
    }
}
