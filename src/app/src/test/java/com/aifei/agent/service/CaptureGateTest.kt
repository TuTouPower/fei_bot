package com.aifei.agent.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureGateTest {
    @Test
    fun `captures only when interactive and unlocked`() {
        assertTrue(CaptureGate.shouldCapture(isInteractive = true, isKeyguardLocked = false))
        assertFalse(CaptureGate.shouldCapture(isInteractive = true, isKeyguardLocked = true))
        assertFalse(CaptureGate.shouldCapture(isInteractive = false, isKeyguardLocked = false))
        assertFalse(CaptureGate.shouldCapture(isInteractive = false, isKeyguardLocked = true))
    }
}
