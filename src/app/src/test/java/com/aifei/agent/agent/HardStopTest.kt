package com.aifei.agent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

class HardStopTest {
    @Test
    fun `trigger elapsed reflects time spent in cancel callbacks`() {
        val clock = AtomicLong(1_000L)
        val controller = HardStopController { clock.get() }
        controller.register { clock.addAndGet(1_500L); Unit }
        val elapsed = controller.trigger()
        assertEquals(1_500L, elapsed)
        assertTrue(controller.isStopped())
    }

    @Test
    fun `registering after stop cancels immediately and unregister works`() {
        val controller = HardStopController()
        var late = 0
        var removed = 0
        val removable: () -> Unit = { removed++ }
        controller.register(removable)
        controller.unregister(removable)
        controller.trigger()
        controller.register { late++; Unit }
        assertEquals(1, late)
        assertEquals(0, removed)
        assertTrue(controller.isStopped())
    }

    @Test
    fun `hub releases installed hid control`() {
        var released = 0
        AgentStopHub.installHid(object : HidControl {
            override fun releaseAll() { released++ }
        })
        AgentStopHub.controller().reset()
        AgentStopHub.hardStop()
        assertEquals(1, released)
    }
}
