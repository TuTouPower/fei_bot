package com.aifei.agent.service

import kotlin.math.abs

internal enum class SendReason {
    INITIAL,
    CHANGED,
    HEARTBEAT,
    SKIP
}

internal data class ThrottleDecision(
    val shouldSend: Boolean,
    val reason: SendReason,
    val nextDelayMs: Long,
    val isThrottled: Boolean
)

/**
 * Downsampled ARGB pixel fingerprint used to detect screen changes before JPEG encoding.
 */
internal class FrameFingerprint(val samples: IntArray) {

    fun matches(other: FrameFingerprint, channelTolerance: Int = DEFAULT_CHANNEL_TOLERANCE): Boolean {
        if (samples.size != other.samples.size) return false
        for (i in samples.indices) {
            val a = samples[i]
            val b = other.samples[i]
            if (a == b) continue
            val dr = abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF))
            val dg = abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF))
            val db = abs((a and 0xFF) - (b and 0xFF))
            if (dr > channelTolerance || dg > channelTolerance || db > channelTolerance) {
                return false
            }
        }
        return true
    }

    private companion object {
        const val DEFAULT_CHANNEL_TOLERANCE = 6
    }
}

/**
 * Stretches capture intervals on static screens while guaranteeing heartbeat frames before
 * the receiver's 5-second TTL expires, and snaps back to normal cadence on any screen change.
 */
internal class FrameThrottlePolicy(
    private val activeIntervalMs: Long = DEFAULT_ACTIVE_INTERVAL_MS,
    private val throttledIntervalMs: Long = DEFAULT_THROTTLED_INTERVAL_MS,
    private val heartbeatIntervalMs: Long = DEFAULT_HEARTBEAT_INTERVAL_MS,
    private val staticThreshold: Int = DEFAULT_STATIC_THRESHOLD
) {
    private var lastSentFingerprint: FrameFingerprint? = null
    private var lastSentAtMs: Long = 0L
    private var consecutiveStaticFrames: Int = 0

    fun evaluate(
        fingerprint: FrameFingerprint,
        nowMs: Long,
        forceSend: Boolean = false
    ): ThrottleDecision {
        val previous = lastSentFingerprint
        if (forceSend || previous == null) {
            consecutiveStaticFrames = 0
            val reason = if (previous == null) SendReason.INITIAL else SendReason.CHANGED
            return ThrottleDecision(
                shouldSend = true,
                reason = reason,
                nextDelayMs = activeIntervalMs,
                isThrottled = false
            )
        }

        if (!fingerprint.matches(previous)) {
            consecutiveStaticFrames = 0
            return ThrottleDecision(
                shouldSend = true,
                reason = SendReason.CHANGED,
                nextDelayMs = activeIntervalMs,
                isThrottled = false
            )
        }

        consecutiveStaticFrames++
        val isThrottled = consecutiveStaticFrames >= staticThreshold
        val baseDelay = if (isThrottled) throttledIntervalMs else activeIntervalMs
        val elapsedSinceLastSent = (nowMs - lastSentAtMs).coerceAtLeast(0L)

        if (elapsedSinceLastSent >= heartbeatIntervalMs) {
            return ThrottleDecision(
                shouldSend = true,
                reason = SendReason.HEARTBEAT,
                nextDelayMs = minOf(baseDelay, heartbeatIntervalMs),
                isThrottled = isThrottled
            )
        }

        val remainingToHeartbeat = (heartbeatIntervalMs - elapsedSinceLastSent)
            .coerceAtLeast(MIN_POLL_DELAY_MS)
        return ThrottleDecision(
            shouldSend = false,
            reason = SendReason.SKIP,
            nextDelayMs = minOf(baseDelay, remainingToHeartbeat),
            isThrottled = isThrottled
        )
    }

    fun markSent(fingerprint: FrameFingerprint, nowMs: Long) {
        lastSentFingerprint = fingerprint
        lastSentAtMs = nowMs
    }

    fun reset() {
        lastSentFingerprint = null
        lastSentAtMs = 0L
        consecutiveStaticFrames = 0
    }

    private companion object {
        const val DEFAULT_ACTIVE_INTERVAL_MS = 1_000L
        const val DEFAULT_THROTTLED_INTERVAL_MS = 2_500L
        const val DEFAULT_HEARTBEAT_INTERVAL_MS = 3_500L
        const val DEFAULT_STATIC_THRESHOLD = 3
        const val MIN_POLL_DELAY_MS = 200L
    }
}
