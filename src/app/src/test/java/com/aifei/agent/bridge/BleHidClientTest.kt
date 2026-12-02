package com.aifei.agent.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class BleHidClientTest {

    private class FakeTransport : HidTransport {
        var state = LinkState.CONNECTED
        val writes = mutableListOf<String>()
        var replies = mutableMapOf<String, String>()
        var failNext = false
        var onWrite: ((String) -> Unit)? = null

        override fun write(line: String): String {
            writes.add(line)
            onWrite?.invoke(line)
            if (failNext) {
                failNext = false
                throw IOException("transport down")
            }
            val id = line.substringBefore(' ')
            if (line == "hello test-token") {
                return replies[line] ?: "ok hello"
            }
            val payload = replies[line] ?: "ok"
            return "$id $payload"
        }

        override fun state(): LinkState = state

        override fun close() {
            state = LinkState.DISCONNECTED
        }
    }

    private fun connectedClient(
        transport: FakeTransport,
        maxPending: Int = 4,
    ): BleHidClient {
        transport.replies["hello test-token"] = "ok hello"
        val client = BleHidClient(transport, "test-token", maxPending)
        client.connect()
        return client
    }

    @Test
    fun `connect authenticates and refuses bad token`() {
        val transport = FakeTransport()
        transport.replies["hello bad"] = "err denied"
        val client = BleHidClient(transport, "bad", 4)
        try {
            client.connect()
            fail("错误 token 应鉴权失败")
        } catch (e: HidLinkException) {
            assertTrue(e.message!!.contains("鉴权失败"))
        }
        assertTrue(!client.connected)
    }

    @Test
    fun `send uses increasing ids and exposes status mode`() {
        val transport = FakeTransport()
        val client = connectedClient(transport)
        transport.replies["2 status"] = "ok {\"mode\":\"ble_rel\"}"

        assertEquals("ok", client.send("ping"))
        assertEquals(HidMode.BLE_REL, client.status())
        assertEquals("hello test-token", transport.writes[0])
        assertEquals("1 ping", transport.writes[1])
        assertEquals("2 status", transport.writes[2])
    }

    @Test
    fun `transport failure refuses next command until reconnect and reset`() {
        val transport = FakeTransport()
        val client = connectedClient(transport)
        transport.failNext = true

        try {
            client.send("ping")
            fail("传输失败应抛异常")
        } catch (_: HidLinkException) {
        }
        assertTrue(!client.connected)
        try {
            client.send("ping")
            fail("断连后应拒绝指令")
        } catch (e: HidLinkException) {
            assertTrue(e.message!!.contains("链路不可用"))
        }

        client.connect()
        assertTrue(transport.writes.any { it.endsWith(" reset") })
        assertEquals("ok", client.send("ping"))
    }

    @Test
    fun `emergency stop clears queue and sends physical release reset`() {
        val transport = FakeTransport()
        val client = connectedClient(transport)
        client.emergencyStop()
        assertTrue(transport.writes.last().endsWith(" reset"))
    }

    @Test
    fun `idle disconnect then reconnect sends release reset`() {
        val transport = FakeTransport()
        val client = connectedClient(transport)
        val before = transport.writes.size

        client.onDisconnected()
        assertTrue(!client.connected)
        assertTrue(transport.writes.size == before)

        client.connect()
        assertTrue(transport.writes.any { it.endsWith(" reset") })
        assertEquals("ok", client.send("ping"))
    }

    @Test
    fun `pending queue rejects overlapping commands`() {
        val transport = FakeTransport()
        val client = connectedClient(transport, maxPending = 1)
        var reentered = false
        transport.onWrite = { line ->
            if (line == "1 status" && !reentered) {
                reentered = true
                try {
                    client.send("ping")
                    fail("重叠指令应被队列上限拒绝")
                } catch (e: HidLinkException) {
                    assertTrue(e.message!!.contains("队列"))
                }
            }
        }
        transport.replies["1 status"] = "ok {\"mode\":\"abs\"}"
        assertEquals(HidMode.USB_ABS, client.status())
    }
}
