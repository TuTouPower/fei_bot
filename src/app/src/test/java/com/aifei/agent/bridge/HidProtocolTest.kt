package com.aifei.agent.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HidProtocolTest {

    @Test
    fun `axis maps normalized coordinates and clamps out of range`() {
        assertEquals(0, HidProtocol.axis(0))
        assertEquals(16384, HidProtocol.axis(500))
        assertEquals(32767, HidProtocol.axis(1000))
        assertEquals(0, HidProtocol.axis(-3))
        assertEquals(32767, HidProtocol.axis(1003))
    }

    @Test
    fun `buildRequest prefixes numeric id and rejects oversized or multiline commands`() {
        assertEquals("7 tap 100 200", HidProtocol.buildRequest(7, "tap 100 200"))
        try {
            HidProtocol.buildRequest(1, "type a\nb")
            fail("换行命令应被拒绝")
        } catch (_: HidProtocolException) {
        }
        try {
            HidProtocol.buildRequest(1, "type " + "a".repeat(600))
            fail("超过 512 字节的请求应被拒绝")
        } catch (_: HidProtocolException) {
        }
    }

    @Test
    fun `parseMode accepts both firmware and bridge mode names`() {
        assertEquals(HidMode.USB_ABS, HidProtocol.parseMode("{\"mode\":\"usb_abs\"}"))
        assertEquals(HidMode.USB_ABS, HidProtocol.parseMode("{\"mode\":\"abs\"}"))
        assertEquals(HidMode.BLE_REL, HidProtocol.parseMode("{\"mode\":\"ble_rel\"}"))
        assertEquals(HidMode.BLE_REL, HidProtocol.parseMode("{\"mode\":\"rel\"}"))
        assertEquals(HidMode.UNKNOWN, HidProtocol.parseMode("{\"mode\":\"weird\"}"))
        assertEquals(HidMode.UNKNOWN, HidProtocol.parseMode("not json"))
    }

    @Test
    fun `parseMode and parseBleAbsCapable recognize ble_abs status`() {
        assertEquals(HidMode.BLE_ABS, HidProtocol.parseMode("{\"mode\":\"ble_abs\",\"ble_abs\":true}"))
        assertTrue(HidProtocol.parseBleAbsCapable("{\"mode\":\"ble_rel\",\"ble_abs\":true}"))
        assertTrue(HidProtocol.parseBleAbsCapable("{\"mode\":\"ble_abs\"}"))
        assertEquals(false, HidProtocol.parseBleAbsCapable("{\"mode\":\"ble_rel\",\"ble_abs\":false}"))
        assertEquals(false, HidProtocol.parseBleAbsCapable("{\"mode\":\"ble_rel\"}"))
    }

    @Test
    fun `replyPayload separates ok err and unrelated lines`() {
        assertEquals("ok", HidProtocol.replyPayload("3 ok", 3))
        assertEquals("{\"mode\":\"rel\"}", HidProtocol.replyPayload("3 ok {\"mode\":\"rel\"}", 3))
        assertNull(HidProtocol.replyPayload("2 ok", 3))
        try {
            HidProtocol.replyPayload("3 err unknown command", 3)
            fail("err 回复应抛异常")
        } catch (_: HidProtocolException) {
        }
        assertTrue(HidProtocol.isReplyFor("3 ok", 3))
    }
}
