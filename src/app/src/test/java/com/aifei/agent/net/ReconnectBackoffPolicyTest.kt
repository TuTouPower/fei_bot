package com.aifei.agent.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReconnectBackoffPolicyTest {

    @Test
    fun `exponential backoff caps at max delay and escalates to error phase`() {
        val policy = ReconnectBackoffPolicy(
            initialDelayMs = 1_000L,
            maxDelayMs = 8_000L,
            errorPhaseThreshold = 3
        )

        val f1 = policy.onFailure("timeout")
        assertEquals(1, f1.attempt)
        assertEquals(1_000L, f1.delayMs)
        assertEquals(ConnectionPhase.RECONNECTING, f1.phase)
        assertEquals("timeout", f1.errorMessage)

        val f2 = policy.onFailure("refused")
        assertEquals(2, f2.attempt)
        assertEquals(2_000L, f2.delayMs)
        assertEquals(ConnectionPhase.RECONNECTING, f2.phase)

        val f3 = policy.onFailure("unreachable")
        assertEquals(3, f3.attempt)
        assertEquals(4_000L, f3.delayMs)
        assertEquals(ConnectionPhase.ERROR, f3.phase)

        val f4 = policy.onFailure(null)
        assertEquals(4, f4.attempt)
        assertEquals(8_000L, f4.delayMs)
        assertEquals(ConnectionPhase.ERROR, f4.phase)
        assertEquals("连接失败", f4.errorMessage)

        val f5 = policy.onFailure("still down")
        assertEquals(5, f5.attempt)
        assertEquals(8_000L, f5.delayMs)
        assertEquals(ConnectionPhase.ERROR, f5.phase)
    }

    @Test
    fun `onSuccess resets failure counter and error`() {
        val policy = ReconnectBackoffPolicy()
        policy.onFailure("network down")
        policy.onFailure("network down")
        assertEquals(2, policy.consecutiveFailures)

        policy.onSuccess()
        assertEquals(0, policy.consecutiveFailures)
        assertNull(policy.lastError)

        val nextFailure = policy.onFailure("new error")
        assertEquals(1, nextFailure.attempt)
        assertEquals(1_000L, nextFailure.delayMs)
        assertEquals(ConnectionPhase.RECONNECTING, nextFailure.phase)
    }

    @Test
    fun `reset clears failure state`() {
        val policy = ReconnectBackoffPolicy()
        policy.onFailure("err")
        policy.reset()
        assertEquals(0, policy.consecutiveFailures)
        assertNull(policy.lastError)
    }
}
