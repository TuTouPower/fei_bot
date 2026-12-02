package com.aifei.agent.executor

import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.HidTransport
import com.aifei.agent.bridge.LinkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BleAbsFallbackExecutorTest {

    private class FakeDualBleTransport(
        var usbMounted: Boolean = false,
        var bleAbsCapable: Boolean = true,
        var bleAbsActive: Boolean = true,
        var touchSubscribed: Boolean = true,
        val pathGuard: Boolean = false,
        val hotplugAtClick: Boolean = false,
    ) : HidTransport {
        var state = LinkState.CONNECTED
        val sent = mutableListOf<String>()
        val clickModes = mutableListOf<String>()

        private fun mode(): String = when {
            usbMounted -> "usb_abs"
            bleAbsCapable && bleAbsActive && touchSubscribed -> "ble_abs"
            else -> "ble_rel"
        }

        override fun write(line: String): String {
            if (line.startsWith("hello ")) return "ok hello"
            val id = line.substringBefore(' ')
            val wire = line.substringAfter(' ')
            sent.add(wire)
            val modeAndCommand = wire.removePrefix("in_mode ")
            val guarded = wire != modeAndCommand
            val command = if (guarded) modeAndCommand.substringAfter(' ') else wire
            if (command == "click" && hotplugAtClick) usbMounted = true
            if (guarded && mode() != modeAndCommand.substringBefore(' ')) {
                return "$id err pointer path changed"
            }
            return when {
                command == "status" -> {
                    "$id ok {\"mode\":\"${mode()}\",\"ble_abs\":$bleAbsCapable," +
                        "\"path_guard\":$pathGuard,\"keyboard\":false}"
                }
                command == "click" -> {
                    clickModes.add(mode())
                    "$id ok"
                }
                command == "ble_mode abs" -> {
                    if (!bleAbsCapable) {
                        "$id err ble abs unsupported"
                    } else {
                        bleAbsActive = true
                        "$id ok"
                    }
                }
                command == "ble_mode rel" -> {
                    bleAbsActive = false
                    "$id ok"
                }
                command.startsWith("tap ") || command.startsWith("hold ") || command.startsWith("swipe ") -> {
                    if (!usbMounted && !(bleAbsCapable && bleAbsActive && touchSubscribed)) {
                        "$id err absolute commands require absolute mode"
                    } else {
                        "$id ok"
                    }
                }
                else -> "$id ok"
            }
        }

        override fun state(): LinkState = state

        override fun close() {
            state = LinkState.DISCONNECTED
        }
    }

    @Test
    fun `ble_abs executes direct tap hold and swipe without relative homing`() {
        val transport = FakeDualBleTransport(usbMounted = false, bleAbsCapable = true, bleAbsActive = true)
        val client = BleHidClient(transport, "tok", 8).apply { connect() }
        val store = InMemoryBlePointerPreferenceStore()
        var probeCalls = 0
        val executor = PointerExecutor(
            client = client,
            sleeper = {},
            preferenceStore = store,
            deviceKey = "meizu-20",
            bleAbsProbe = BleAbsProbe {
                probeCalls++
                true
            },
        )

        executor.tap(500, 250)
        executor.longPress(250, 500, 600)
        executor.swipe(100, 200, 900, 200, 350)

        assertEquals(1, probeCalls)
        assertEquals(BleAbsProbeOutcome.SUPPORTED, store.loadDeviceProbe("meizu-20"))
        assertTrue(transport.sent.contains("tap 16384 8192"))
        assertTrue(transport.sent.contains("hold 8192 16384 600"))
        assertTrue(transport.sent.contains("swipe 3277 6553 29490 6553 350"))
        assertFalse(transport.sent.any { it.startsWith("move ") })
    }

    @Test
    fun `failed ble_abs probe auto falls back to ble_rel and persists device preference`() {
        val transport = FakeDualBleTransport(usbMounted = false, bleAbsCapable = true, bleAbsActive = true)
        val client = BleHidClient(transport, "tok", 8).apply { connect() }
        val store = InMemoryBlePointerPreferenceStore()
        var probeCalls = 0
        val executor = PointerExecutor(
            client = client,
            sleeper = {},
            preferenceStore = store,
            deviceKey = "incompatible-rom",
            bleAbsProbe = BleAbsProbe {
                probeCalls++
                false
            },
        )

        executor.tap(500, 500)

        assertEquals(1, probeCalls)
        assertEquals(BleAbsProbeOutcome.UNSUPPORTED, store.loadDeviceProbe("incompatible-rom"))
        assertFalse(transport.bleAbsActive)
        assertTrue(transport.sent.contains("ble_mode rel"))
        assertTrue(transport.sent.contains("move -656 -656 40"))
        assertEquals("click", transport.sent.last())
        assertFalse(transport.sent.any { it.startsWith("tap ") })

        // New executor instance with same persisted store skips probe and stays on ble_rel.
        transport.sent.clear()
        val nextExecutor = PointerExecutor(
            client = client,
            sleeper = {},
            preferenceStore = store,
            deviceKey = "incompatible-rom",
            bleAbsProbe = BleAbsProbe {
                probeCalls++
                true
            },
        )
        nextExecutor.tap(400, 400)
        assertEquals(1, probeCalls)
        assertEquals("click", transport.sent.last())
        assertFalse(transport.sent.any { it.startsWith("tap ") })
    }

    @Test
    fun `missing touch subscription stays relative even when enumeration probe succeeds`() {
        val transport = FakeDualBleTransport(touchSubscribed = false)
        val client = BleHidClient(transport, "tok", 8).apply { connect() }
        val store = InMemoryBlePointerPreferenceStore()
        val executor = PointerExecutor(
            client = client,
            sleeper = {},
            preferenceStore = store,
            deviceKey = "touch-not-ready",
            bleAbsProbe = BleAbsProbe { true },
        )

        executor.tap(500, 500)

        assertEquals("click", transport.sent.last())
        assertFalse(transport.sent.any { it.startsWith("tap ") })
        assertEquals(BleAbsProbeOutcome.UNKNOWN, store.loadDeviceProbe("touch-not-ready"))
    }

    @Test
    fun `cached relative mode reuses calibration until route changes`() {
        val transport = FakeDualBleTransport(bleAbsActive = false)
        val client = BleHidClient(transport, "tok", 8).apply { connect() }
        val store = InMemoryBlePointerPreferenceStore()
        store.savePolicy(BlePointerPolicy.FORCE_REL)
        val executor = PointerExecutor(client = client, sleeper = {}, preferenceStore = store)
        executor.tap(500, 500)
        transport.sent.clear()

        executor.tap(510, 510)

        assertEquals("click", transport.sent.last())
        assertFalse(transport.sent.contains("move -656 -656 40"))
    }

    @Test
    fun `hotplug before relative click rejects the old gesture without clicking USB`() {
        val transport = FakeDualBleTransport(
            bleAbsActive = false,
            pathGuard = true,
            hotplugAtClick = true,
        )
        val client = BleHidClient(transport, "tok").apply { connect() }
        val store = InMemoryBlePointerPreferenceStore()
        store.savePolicy(BlePointerPolicy.FORCE_REL)
        val executor = PointerExecutor(client = client, sleeper = {}, preferenceStore = store)

        val error = runCatching { executor.tap(500, 500) }.exceptionOrNull()

        assertTrue(error?.message?.contains("pointer path changed") == true)
        assertTrue(transport.sent.contains("in_mode ble_rel click"))
        assertTrue(transport.clickModes.isEmpty())
    }

    @Test
    fun `emergency between relative steps aborts the still running gesture`() {
        val transport = FakeDualBleTransport(bleAbsActive = false)
        val client = BleHidClient(transport, "tok").apply { connect() }
        val executor = PointerExecutor(client = client, sleeper = { client.emergencyStop() })

        val error = runCatching { executor.tap(500, 500) }.exceptionOrNull()

        assertTrue(error?.message?.contains("急停") == true)
        assertTrue(transport.sent.contains("reset"))
        assertTrue(transport.clickModes.isEmpty())
        assertEquals(1, transport.sent.count { it.startsWith("move ") })
    }

    @Test
    fun `manual policy overrides force relative or force absolute cleanly`() {
        val transport = FakeDualBleTransport(usbMounted = false, bleAbsCapable = true, bleAbsActive = true)
        val client = BleHidClient(transport, "tok", 8).apply { connect() }
        val store = InMemoryBlePointerPreferenceStore()
        store.saveDeviceProbe("meizu-20", BleAbsProbeOutcome.SUPPORTED)
        store.savePolicy(BlePointerPolicy.FORCE_REL)

        val executor = PointerExecutor(
            client = client,
            sleeper = {},
            preferenceStore = store,
            deviceKey = "meizu-20",
        )
        executor.tap(500, 500)
        assertTrue(transport.sent.contains("ble_mode rel"))
        assertEquals("click", transport.sent.last())
        assertFalse(transport.sent.any { it.startsWith("tap ") })

        // Now force absolute even if previous auto probe was UNSUPPORTED.
        transport.sent.clear()
        store.saveDeviceProbe("meizu-20", BleAbsProbeOutcome.UNSUPPORTED)
        store.savePolicy(BlePointerPolicy.FORCE_ABS)
        executor.tap(500, 250)
        assertTrue(transport.sent.contains("ble_mode abs"))
        assertEquals("tap 16384 8192", transport.sent.last())
    }

    @Test
    fun `force absolute aborts cleanly when firmware lacks ble_abs capability`() {
        val transport = FakeDualBleTransport(usbMounted = false, bleAbsCapable = false, bleAbsActive = false)
        val client = BleHidClient(transport, "tok", 8).apply { connect() }
        val store = InMemoryBlePointerPreferenceStore()
        store.savePolicy(BlePointerPolicy.FORCE_ABS)

        val executor = PointerExecutor(
            client = client,
            sleeper = {},
            preferenceStore = store,
            deviceKey = "legacy-board",
        )
        try {
            executor.tap(500, 500)
            fail("不支持蓝牙绝对触控的固件在强制绝对模式应中止，不得盲点")
        } catch (e: ExecutorAborted) {
            assertTrue(e.message!!.contains("绝对"))
        }
        assertFalse(transport.sent.any { it.startsWith("tap ") || it == "click" })
    }

    @Test
    fun `runtime transitions across usb_abs ble_abs and ble_rel rehome relative state cleanly`() {
        val transport = FakeDualBleTransport(usbMounted = true, bleAbsCapable = true, bleAbsActive = true)
        val client = BleHidClient(transport, "tok", 8).apply { connect() }
        val store = InMemoryBlePointerPreferenceStore()
        val executor = PointerExecutor(
            client = client,
            sleeper = {},
            preferenceStore = store,
            deviceKey = "meizu-20",
            bleAbsProbe = BleAbsProbe { true },
        )

        // 1) Wired USB absolute
        executor.tap(500, 500)
        assertEquals("tap 16384 16384", transport.sent.last())

        // 2) Unplug USB -> BLE absolute
        transport.sent.clear()
        transport.usbMounted = false
        executor.tap(250, 500)
        assertEquals("tap 8192 16384", transport.sent.last())
        assertFalse(transport.sent.any { it.startsWith("move ") })

        // 3) Switch to BLE relative -> MUST home fresh (never reuse uncalibrated state)
        transport.sent.clear()
        store.savePolicy(BlePointerPolicy.FORCE_REL)
        executor.tap(500, 500)
        assertTrue(transport.sent.contains("ble_mode rel"))
        assertEquals(2, transport.sent.count { it == "move -656 -656 40" })
        assertEquals("click", transport.sent.last())

        // 4) Plug USB back in -> immediately uses usb_abs without touching relative moves
        transport.sent.clear()
        transport.usbMounted = true
        executor.tap(750, 250)
        assertEquals("tap 24575 8192", transport.sent.last())
        assertFalse(transport.sent.any { it.startsWith("move ") })

        // 5) Unplug USB again while still FORCE_REL -> MUST re-home again (old cursorCounts was cleared on USB)
        transport.sent.clear()
        transport.usbMounted = false
        executor.tap(500, 500)
        assertEquals(2, transport.sent.count { it == "move -656 -656 40" })
        assertEquals("click", transport.sent.last())
    }
}
