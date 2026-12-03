package com.aifei.agent.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Retired legacy tests removed in t047 (replaced by unified structured JSON contract tests below):
 * - `parseMode accepts both firmware and bridge mode names`: retired legacy `abs`/`rel` aliases & regex parse.
 * - `parseMode and parseBleAbsCapable recognize ble_abs status`: retired implicit `ble_abs` inference.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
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
    fun `parseStatus enforces unified three-path structured JSON contract with all required booleans`() {
        val usb = HidProtocol.parseStatus("{\"mode\":\"usb_abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":false}")
        assertEquals(HidMode.USB_ABS, usb.mode)
        assertTrue(usb.bleAbsCapable)
        assertTrue(usb.pathGuard)
        assertFalse(usb.keyboardEnabled)

        val bleAbs = HidProtocol.parseStatus("{\"mode\":\"ble_abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":false}")
        assertEquals(HidMode.BLE_ABS, bleAbs.mode)
        assertTrue(bleAbs.bleAbsCapable)
        assertTrue(bleAbs.pathGuard)
        assertFalse(bleAbs.keyboardEnabled)

        val bleRel = HidProtocol.parseStatus("{\"mode\":\"ble_rel\",\"ble_abs\":false,\"path_guard\":true,\"keyboard\":true}")
        assertEquals(HidMode.BLE_REL, bleRel.mode)
        assertFalse(bleRel.bleAbsCapable)
        assertTrue(bleRel.pathGuard)
        assertTrue(bleRel.keyboardEnabled)

        val rejectedPayloads = listOf(
            "{\"mode\":\"abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":false}",
            "{\"mode\":\"rel\",\"ble_abs\":false,\"path_guard\":true,\"keyboard\":false}",
            "{\"mode\":\"ble_abs\",\"path_guard\":true,\"keyboard\":false}",
            "{\"mode\":\"ble_abs\",\"ble_abs\":true,\"keyboard\":false}",
            "{\"mode\":\"ble_abs\",\"ble_abs\":true,\"path_guard\":true}",
            "{\"mode\":\"ble_abs\",\"ble_abs\":\"true\",\"path_guard\":true,\"keyboard\":false}",
            "{\"mode\":\"ble_abs\",\"ble_abs\":true,\"path_guard\":\"true\",\"keyboard\":false}",
            "{\"mode\":\"ble_abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":\"false\"}",
            "{\"mode\":\"usb_abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":false",
            "not json",
        )
        for (raw in rejectedPayloads) {
            try {
                HidProtocol.parseStatus(raw)
                fail("非法或旧版 status 载荷应被拒绝: $raw")
            } catch (_: HidProtocolException) {
            }
        }
    }

    @Test
    fun `parseStatus parses and validates optional ble pairing window fields`() {
        val status = HidProtocol.parseStatus(
            "{\"mode\":\"ble_abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":false," +
                "\"ble_paired\":false,\"pairing_window_open\":true,\"pairing_window_remaining_sec\":120}"
        )
        assertEquals(false, status.blePaired)
        assertEquals(true, status.pairingWindowOpen)
        assertEquals(120, status.pairingWindowRemainingSec)

        val omitted = HidProtocol.parseStatus(
            "{\"mode\":\"ble_abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":false}"
        )
        assertNull(omitted.blePaired)
        assertNull(omitted.pairingWindowOpen)
        assertNull(omitted.pairingWindowRemainingSec)

        for (bad in listOf(
            "{\"mode\":\"ble_abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":false,\"ble_paired\":\"true\"}",
            "{\"mode\":\"ble_abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":false,\"pairing_window_open\":1}",
            "{\"mode\":\"ble_abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":false,\"pairing_window_remaining_sec\":-1}",
            "{\"mode\":\"ble_abs\",\"ble_abs\":true,\"path_guard\":true,\"keyboard\":false,\"pairing_window_remaining_sec\":true}",
        )) {
            try {
                HidProtocol.parseStatus(bad)
                fail("非法配对状态字段应被拒绝: $bad")
            } catch (_: HidProtocolException) {
            }
        }
    }

    @Test
    fun `parseWakeList uses structured JSON and supports empty catalog or escaped strings`() {
        val parsed = HidProtocol.parseWakeList(
            "{\"active\":\"nihao \\\"xiaozhi\\\"\",\"words\":[\"nihao \\\"xiaozhi\\\"\",\"sophia\"]}"
        )
        assertEquals("nihao \"xiaozhi\"", parsed.active)
        assertEquals(listOf("nihao \"xiaozhi\"", "sophia"), parsed.words)

        val empty = HidProtocol.parseWakeList("{\"active\":\"\",\"words\":[]}")
        assertNull(empty.active)
        assertTrue(empty.words.isEmpty())

        for (bad in listOf("not json", "{\"active\":\"\",\"words\":\"bad\"}", "{\"active\":\"\",\"words\":[123]}")) {
            try {
                HidProtocol.parseWakeList(bad)
                fail("非法 wake_list 载荷应被拒绝: $bad")
            } catch (_: HidProtocolException) {
            }
        }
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
