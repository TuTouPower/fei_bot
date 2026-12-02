package com.aifei.agent.executor

import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.HidLinkException
import com.aifei.agent.bridge.HidMode
import com.aifei.agent.bridge.HidTransport
import com.aifei.agent.bridge.LinkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PointerExecutorTest {

    private class FakeTransport : HidTransport {
        var mode = "abs"
        var state = LinkState.CONNECTED
        val writes = mutableListOf<String>()
        val sent = mutableListOf<String>()

        override fun write(line: String): String {
            writes.add(line)
            if (line.startsWith("hello ")) return "ok hello"
            val id = line.substringBefore(' ')
            val command = line.substringAfter(' ')
            sent.add(command)
            return if (command == "status") "$id ok {\"mode\":\"$mode\"}" else "$id ok"
        }

        override fun state(): LinkState = state

        override fun close() {
            state = LinkState.DISCONNECTED
        }
    }

    private fun fixture(
        mode: String = "abs",
        config: ExecutorConfig = ExecutorConfig(),
        cursorReader: (() -> Pair<Double, Double>)? = null,
    ): Triple<FakeTransport, BleHidClient, PointerExecutor> {
        val transport = FakeTransport()
        transport.mode = mode
        val client = BleHidClient(transport, "token", 8)
        client.connect()
        val executor = PointerExecutor(client, config, cursorReader, sleeper = { })
        return Triple(transport, client, executor)
    }

    @Test
    fun `absolute mode sends mapped coordinates directly`() {
        val (transport, _, executor) = fixture(mode = "usb_abs")
        executor.tap(500, 250)
        assertEquals("tap 16384 8192", transport.sent.last())
    }

    @Test
    fun `relative mode homes then sends bounded moves and click`() {
        val (transport, _, executor) = fixture(mode = "ble_rel")
        executor.tap(500, 500)

        assertEquals("move -656 -656 40", transport.sent[1])
        assertEquals("move -656 -656 40", transport.sent[2])
        assertTrue(transport.sent.any { it.startsWith("move ") && it != "move -656 -656 40" })
        assertEquals("click", transport.sent.last())
    }

    @Test
    fun `unknown mode aborts before any input command`() {
        val (transport, _, executor) = fixture(mode = "unknown")
        try {
            executor.tap(100, 100)
            fail("未知模式应中止")
        } catch (e: ExecutorAborted) {
            assertTrue(e.message!!.contains("未知"))
        }
        assertTrue(transport.sent.none { it == "click" || it.startsWith("tap ") })
    }

    @Test
    fun `step limit abort releases held keys`() {
        val config = ExecutorConfig(maxSteps = 1)
        val (transport, _, executor) = fixture(mode = "ble_rel", config = config)
        try {
            executor.tap(1000, 1000)
            fail("步数超限应中止")
        } catch (e: ExecutorAborted) {
            assertTrue(e.message!!.contains("步数"))
        }
        assertTrue(transport.sent.contains("release"))
    }

    @Test
    fun `calibration converges with cursor feedback`() {
        var call = 0
        val reader = {
            call++
            if (call == 1) Pair(0.0, 0.0) else Pair(500.0, 500.0)
        }
        val config = ExecutorConfig(gain = 1.0, width = 1000, height = 1000)
        val (transport, _, executor) = fixture(mode = "ble_rel", config = config, cursorReader = reader)
        executor.tap(500, 500)
        assertEquals("click", transport.sent.last())
    }

    @Test
    fun `calibration beyond max corrections aborts and releases`() {
        val (transport, _, executor) = fixture(
            mode = "ble_rel",
            config = ExecutorConfig(tolerancePx = 0.1, maxCorrections = 1),
            cursorReader = { Pair(0.0, 0.0) },
        )
        try {
            executor.tap(500, 500)
            fail("校准不收敛应中止")
        } catch (e: ExecutorAborted) {
            assertTrue(e.message!!.contains("校准"))
        }
        assertTrue(transport.sent.contains("release"))
    }

    @Test
    fun `link failure during action triggers release`() {
        val (transport, client, executor) = fixture(mode = "abs")
        client.close()
        try {
            executor.tap(10, 10)
            fail("链路断开应中止")
        } catch (_: ExecutorAborted) {
        }
        assertTrue(transport.sent.none { it.startsWith("tap ") })
    }

    @Test
    fun `long press and swipe map in absolute mode`() {
        val (transport, _, executor) = fixture(mode = "abs")
        executor.longPress(100, 200, 800)
        assertEquals("hold 3277 6553 800", transport.sent.last())
        executor.swipe(0, 0, 1000, 1000, 300)
        assertEquals("swipe 0 0 32767 32767 300", transport.sent.last())
    }
}
