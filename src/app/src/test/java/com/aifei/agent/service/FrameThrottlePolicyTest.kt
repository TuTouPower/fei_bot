package com.aifei.agent.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameThrottlePolicyTest {

    private fun solidFrame(argb: Int, size: Int = 64): FrameFingerprint =
        FrameFingerprint(IntArray(size) { argb })

    @Test
    fun `first frame always sends with active interval`() {
        val policy = FrameThrottlePolicy()
        val decision = policy.evaluate(solidFrame(0xFF112233.toInt()), nowMs = 1_000L)

        assertTrue(decision.shouldSend)
        assertEquals(SendReason.INITIAL, decision.reason)
        assertEquals(1_000L, decision.nextDelayMs)
        assertFalse(decision.isThrottled)
    }

    @Test
    fun `static frames throttle after threshold and send heartbeat before receiver ttl`() {
        val policy = FrameThrottlePolicy(
            activeIntervalMs = 1_000L,
            throttledIntervalMs = 2_500L,
            heartbeatIntervalMs = 3_500L,
            staticThreshold = 3
        )
        val frame = solidFrame(0xFF202020.toInt())

        val d0 = policy.evaluate(frame, nowMs = 0L)
        assertTrue(d0.shouldSend)
        policy.markSent(frame, nowMs = 0L)

        val d1 = policy.evaluate(frame, nowMs = 1_000L)
        assertFalse(d1.shouldSend)
        assertEquals(SendReason.SKIP, d1.reason)
        assertFalse(d1.isThrottled)
        assertEquals(1_000L, d1.nextDelayMs)

        val d2 = policy.evaluate(frame, nowMs = 2_000L)
        assertFalse(d2.shouldSend)
        assertFalse(d2.isThrottled)
        assertEquals(1_000L, d2.nextDelayMs)

        val d3 = policy.evaluate(frame, nowMs = 3_000L)
        assertFalse(d3.shouldSend)
        assertTrue(d3.isThrottled)
        assertEquals(500L, d3.nextDelayMs)

        val d4 = policy.evaluate(frame, nowMs = 3_500L)
        assertTrue(d4.shouldSend)
        assertEquals(SendReason.HEARTBEAT, d4.reason)
        assertTrue(d4.isThrottled)
        assertEquals(2_500L, d4.nextDelayMs)
    }

    @Test
    fun `changed frame immediately exits throttle and restores active interval`() {
        val policy = FrameThrottlePolicy(
            activeIntervalMs = 1_000L,
            throttledIntervalMs = 2_500L,
            heartbeatIntervalMs = 3_500L,
            staticThreshold = 2
        )
        val staticFrame = solidFrame(0xFF101010.toInt())
        val changedFrame = solidFrame(0xFFEEEEEE.toInt())

        policy.evaluate(staticFrame, nowMs = 0L)
        policy.markSent(staticFrame, nowMs = 0L)
        policy.evaluate(staticFrame, nowMs = 1_000L)
        val throttled = policy.evaluate(staticFrame, nowMs = 2_000L)
        assertTrue(throttled.isThrottled)

        val resumed = policy.evaluate(changedFrame, nowMs = 3_000L)
        assertTrue(resumed.shouldSend)
        assertEquals(SendReason.CHANGED, resumed.reason)
        assertFalse(resumed.isThrottled)
        assertEquals(1_000L, resumed.nextDelayMs)
    }

    @Test
    fun `reset after lock screen sends next frame immediately`() {
        val policy = FrameThrottlePolicy()
        val frame = solidFrame(0xFF445566.toInt())

        policy.evaluate(frame, nowMs = 0L)
        policy.markSent(frame, nowMs = 0L)
        policy.evaluate(frame, nowMs = 1_000L)

        policy.reset()
        val afterUnlock = policy.evaluate(frame, nowMs = 1_500L)
        assertTrue(afterUnlock.shouldSend)
        assertEquals(SendReason.INITIAL, afterUnlock.reason)
        assertEquals(1_000L, afterUnlock.nextDelayMs)
    }

    @Test
    fun `force send bypasses interval throttle and clears static streak`() {
        val policy = FrameThrottlePolicy(
            activeIntervalMs = 1_000L,
            throttledIntervalMs = 2_500L,
            heartbeatIntervalMs = 3_500L,
            staticThreshold = 2
        )
        val frame = solidFrame(0xFF303030.toInt())

        policy.evaluate(frame, nowMs = 0L)
        policy.markSent(frame, nowMs = 0L)
        policy.evaluate(frame, nowMs = 1_000L)
        val throttled = policy.evaluate(frame, nowMs = 2_000L)
        assertTrue(throttled.isThrottled)

        val forced = policy.evaluate(frame, nowMs = 2_100L, forceSend = true)
        assertTrue(forced.shouldSend)
        assertEquals(SendReason.CHANGED, forced.reason)
        assertFalse(forced.isThrottled)
        assertEquals(1_000L, forced.nextDelayMs)

        val afterForced = policy.evaluate(frame, nowMs = 3_100L)
        assertFalse(afterForced.shouldSend)
        assertFalse(afterForced.isThrottled)
        assertEquals(400L, afterForced.nextDelayMs)
    }

    @Test
    fun `fingerprint tolerance accepts channel delta up to six`() {
        val base = FrameFingerprint(IntArray(4) { 0xFF808080.toInt() })
        val withinTolerance = FrameFingerprint(IntArray(4) { 0xFF868080.toInt() })
        val beyondTolerance = FrameFingerprint(IntArray(4) { 0xFF878080.toInt() })

        assertTrue(base.matches(withinTolerance))
        assertFalse(base.matches(beyondTolerance))
    }

    @Test
    fun `fingerprint detects localized UI change`() {
        val base = IntArray(64) { 0xFF202020.toInt() }
        val withCursor = base.copyOf().apply {
            this[10] = 0xFFFFFFFF.toInt()
            this[11] = 0xFFFFFFFF.toInt()
        }
        assertFalse(FrameFingerprint(base).matches(FrameFingerprint(withCursor)))
    }
}
