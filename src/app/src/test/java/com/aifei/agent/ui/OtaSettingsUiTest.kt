package com.aifei.agent.ui

import android.net.Uri
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import com.aifei.agent.R
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.LocalAgentRuntime
import com.aifei.agent.agent.LocalAgentStore
import com.aifei.agent.agent.PeripheralStatusSnapshot
import com.aifei.agent.agent.SecretStore
import com.aifei.agent.agent.StandaloneAgentHost
import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.HidLinkException
import com.aifei.agent.bridge.HidMode
import com.aifei.agent.bridge.HidTransport
import com.aifei.agent.bridge.LinkState
import com.aifei.agent.bridge.OtaTransport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class OtaSettingsUiTest {
    private class MemorySecrets : SecretStore {
        val data = mutableMapOf<String, String>()
        override fun read(key: String): String? = data[key]
        override fun write(key: String, value: String) { data[key] = value }
    }

    private fun makeEsp32S3Binary(size: Int = 2048, version: String = "0.4.1"): ByteArray {
        val bytes = ByteArray(size) { 0x5A }
        bytes[0] = 0xE9.toByte()
        bytes[1] = 6
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(12, 0x0009)
            putInt(32, 0xABCD5432.toInt())
        }
        val meta = "AIFEI_FW_META:ver=$version;".toByteArray(Charsets.UTF_8)
        System.arraycopy(meta, 0, bytes, 160, meta.size)
        return bytes
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Before
    fun setUp() {
        StandaloneAgentHost.resetForTest()
    }

    @After
    fun tearDown() {
        AgentSettingsActivity.secretStoreFactory = null
        StandaloneAgentHost.resetForTest()
    }

    @Test
    fun `settings displays firmware version rollback state rejects bad package and completes OTA upgrade`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = MemorySecrets()
        AgentSettingsActivity.secretStoreFactory = { secrets }

        val fakeTransport = object : HidTransport {
            override fun write(line: String): String =
                if (line.startsWith("hello ")) "ok hello" else "${line.substringBefore(' ')} ok"
            override fun state(): LinkState = LinkState.CONNECTED
            override fun close() = Unit
        }
        val fakeClient = BleHidClient(fakeTransport, "tok123").apply { connect() }
        StandaloneAgentHost.installTestPeripheral(
            client = fakeClient,
            snapshot = PeripheralStatusSnapshot(
                connected = true,
                linkSummary = "外设已连接（模式：ble_abs）",
                mode = HidMode.BLE_ABS,
                fwVersion = "0.4.0",
                otaSlot = "app0",
                otaState = "valid",
                otaRollbackDetected = true,
                otaLastInvalidSlot = "app1",
            ),
        )

        val controller = Robolectric.buildActivity(AgentSettingsActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()

        val fwInfo = activity.findViewById<TextView>(R.id.tvOtaFirmwareInfo)
        val pkgStatus = activity.findViewById<TextView>(R.id.tvOtaPackageStatus)
        val startBtn = activity.findViewById<Button>(R.id.btnStartOta)
        val progressBar = activity.findViewById<ProgressBar>(R.id.pbOtaProgress)
        val progressText = activity.findViewById<TextView>(R.id.tvOtaProgress)

        assertTrue(fwInfo.text.toString().contains("v0.4.0"))
        assertTrue(fwInfo.text.toString().contains("app0"))
        assertTrue(fwInfo.text.toString().contains("已自动回滚"))
        assertFalse(startBtn.isEnabled)

        val badFile = File(app.cacheDir, "bad_ota.bin").apply { writeBytes(ByteArray(300)) }
        activity.importOtaFirmware(Uri.fromFile(badFile))
        val badDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!pkgStatus.text.toString().contains("校验未通过") && System.nanoTime() < badDeadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue(pkgStatus.text.toString().contains("校验未通过"))
        assertFalse(startBtn.isEnabled)

        val goodBytes = makeEsp32S3Binary(2048, version = "0.4.1")
        val goodSha = sha256Hex(goodBytes)
        val goodFile = File(app.cacheDir, "hid_bridge.ino.bin").apply { writeBytes(goodBytes) }
        activity.importOtaFirmware(Uri.fromFile(goodFile))
        val goodDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!startBtn.isEnabled && System.nanoTime() < goodDeadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue(pkgStatus.text.toString().contains("0.4.1"))
        assertTrue(startBtn.isEnabled)

        val doneLatch = CountDownLatch(1)
        StandaloneAgentHost.installTestOtaTransport { _, _ ->
            object : OtaTransport {
                var reconnected = false
                var expectedTotal = 0
                var pending = 0
                var rxTotal = 0
                val acks = java.util.concurrent.LinkedBlockingQueue<String>()

                override fun isConnected(): Boolean = true
                override fun maxChunkPayloadBytes(): Int = 496
                override fun sendControl(command: String): String = when {
                    command == "ota_info" && !reconnected ->
                        """{"version":"0.4.0","slot":"app0","next_slot":"app1","state":"valid","max_bytes":3145728,"rollback_possible":false,"rollback_detected":false,"last_invalid":null,"running_sha256":""}"""
                    command == "ota_info" && reconnected ->
                        """{"version":"0.4.1","slot":"app1","next_slot":"app0","state":"valid","max_bytes":3145728,"rollback_possible":true,"rollback_detected":false,"last_invalid":null,"running_sha256":"$goodSha"}"""
                    command.startsWith("ota_begin ") -> {
                        expectedTotal = command.split(' ')[1].toInt()
                        """{"slot":"app1","chunk_max":496,"window_bytes":960}"""
                    }
                    command == "ota_end" -> """{"slot":"app1","reboot":true}"""
                    else -> "ok"
                }

                override fun writeDataChunk(packet: ByteArray, withResponse: Boolean) {
                    val payloadLen = packet.size - 4
                    rxTotal += payloadLen
                    pending += payloadLen
                    if (rxTotal == expectedTotal || pending >= 960 || withResponse) {
                        pending = 0
                        acks.offer("ack $rxTotal")
                    }
                }

                override fun flushAck(expectedTotal: Int, windowAckExpected: Boolean, timeoutMs: Long): String =
                    acks.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: throw HidLinkException("timeout")

                override fun waitRebootAndReconnect(timeoutMs: Long): Boolean {
                    reconnected = true
                    return true
                }
            }
        }

        activity.findViewById<EditText>(R.id.etHidToken).setText("tok123")
        startBtn.performClick()

        val otaDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < otaDeadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (progressText.text.toString().contains("升级成功")) {
                doneLatch.countDown()
                break
            }
            Thread.sleep(10)
        }
        assertEquals(0L, doneLatch.count)
        assertEquals(100, progressBar.progress)
        assertTrue(progressText.text.toString().contains("app1"))
        assertTrue(progressText.text.toString().contains("0.4.1"))
        controller.pause().stop().destroy()
    }

    @Test
    fun `StandaloneAgentHost blocks AI goal execution while OTA upgrade is running`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = MemorySecrets()
        val store = LocalAgentStore(app, secrets)
        store.saveConfig(
            AgentConfig(
                vlmBaseUrl = "https://vlm.example.com",
                vlmApiKey = "k",
                vlmModel = "m",
                hidToken = "tok123",
            )
        )
        val otaEntered = CountDownLatch(1)
        val allowOtaFinish = CountDownLatch(1)
        val bytes = makeEsp32S3Binary(1024, version = "0.4.1")
        StandaloneAgentHost.installTestOtaTransport { _, _ ->
            object : OtaTransport {
                override fun isConnected(): Boolean = true
                override fun maxChunkPayloadBytes(): Int = 496
                override fun sendControl(command: String): String {
                    if (command == "ota_info") {
                        return """{"version":"0.4.0","slot":"app0","next_slot":"app1","state":"valid","max_bytes":3145728,"rollback_possible":false,"rollback_detected":false,"last_invalid":null,"running_sha256":""}"""
                    }
                    if (command.startsWith("ota_begin ")) {
                        otaEntered.countDown()
                        allowOtaFinish.await(3, TimeUnit.SECONDS)
                        throw HidLinkException("aborted")
                    }
                    return "ok"
                }
                override fun writeDataChunk(packet: ByteArray, withResponse: Boolean) = Unit
                override fun flushAck(expectedTotal: Int, windowAckExpected: Boolean, timeoutMs: Long): String = "ack $expectedTotal"
                override fun waitRebootAndReconnect(timeoutMs: Long): Boolean = false
            }
        }
        assertTrue(
            StandaloneAgentHost.selectOtaFirmware("fw.bin", java.io.ByteArrayInputStream(bytes)).isSuccess
        )
        StandaloneAgentHost.startOtaUpgrade(app, "tok123")
        assertTrue(otaEntered.await(2, TimeUnit.SECONDS))
        try {
            val goalRes = StandaloneAgentHost.runManagedGoal(
                appContext = app,
                goal = "打开设置",
                store = store,
                onStatus = {},
                notifyVoiceFollowUp = false,
            )
            assertEquals(LocalAgentRuntime.STATUS_BLOCKED_EXECUTION, goalRes.status)
            assertTrue(goalRes.blockedReason.contains("无线升级"))
        } finally {
            allowOtaFinish.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (StandaloneAgentHost.otaState.value.active && System.nanoTime() < deadline) {
                Thread.sleep(5)
            }
        }
        assertFalse(StandaloneAgentHost.otaState.value.active)
    }

    @Test
    fun `UI abort button cancels OTA and Failed or RolledBack outcomes update UI text`() {
        val app = RuntimeEnvironment.getApplication()
        AgentSettingsActivity.secretStoreFactory = { MemorySecrets() }
        val fakeClient = BleHidClient(object : HidTransport {
            override fun write(line: String): String = "ok hello"
            override fun state(): LinkState = LinkState.CONNECTED
            override fun close() = Unit
        }, "tok123").apply { connect() }
        StandaloneAgentHost.installTestPeripheral(
            client = fakeClient,
            snapshot = PeripheralStatusSnapshot(
                connected = true,
                fwVersion = "0.4.0",
                otaSlot = "app0",
                otaState = "valid",
            ),
        )
        val firstChunkWritten = CountDownLatch(1)
        val allowContinue = CountDownLatch(1)
        val sentCommands = java.util.Collections.synchronizedList(mutableListOf<String>())
        StandaloneAgentHost.installTestOtaTransport { _, _ ->
            object : OtaTransport {
                override fun isConnected(): Boolean = true
                override fun maxChunkPayloadBytes(): Int = 400
                override fun sendControl(command: String): String {
                    sentCommands.add(command)
                    return when {
                        command == "ota_info" -> """{"version":"0.4.0","slot":"app0","next_slot":"app1","state":"valid","max_bytes":3145728,"rollback_possible":false,"rollback_detected":false,"last_invalid":null,"running_sha256":""}"""
                        command.startsWith("ota_begin ") -> """{"slot":"app1","chunk_max":400,"window_bytes":800}"""
                        else -> "ok"
                    }
                }
                override fun writeDataChunk(packet: ByteArray, withResponse: Boolean) {
                    firstChunkWritten.countDown()
                    allowContinue.await(3, TimeUnit.SECONDS)
                }
                override fun flushAck(expectedTotal: Int, windowAckExpected: Boolean, timeoutMs: Long): String = "ack $expectedTotal"
                override fun waitRebootAndReconnect(timeoutMs: Long): Boolean = true
            }
        }
        val bytes = makeEsp32S3Binary(1024, version = "0.4.1")
        assertTrue(
            StandaloneAgentHost.selectOtaFirmware("fw.bin", java.io.ByteArrayInputStream(bytes)).isSuccess
        )

        val controller = Robolectric.buildActivity(AgentSettingsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<EditText>(R.id.etHidToken).setText("tok123")
        val abortBtn = activity.findViewById<Button>(R.id.btnAbortOta)
        val progressText = activity.findViewById<TextView>(R.id.tvOtaProgress)
        activity.findViewById<Button>(R.id.btnStartOta).performClick()
        assertTrue(firstChunkWritten.await(2, TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(abortBtn.isEnabled)
        abortBtn.performClick()
        allowContinue.countDown()

        val cancelDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (StandaloneAgentHost.otaState.value.active && System.nanoTime() < cancelDeadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("ota_abort" in sentCommands)
        assertTrue(progressText.text.toString().contains("已取消无线升级"))

        // Verify Failed outcome rendering
        StandaloneAgentHost.installTestOtaTransport { _, _ ->
            object : OtaTransport {
                override fun isConnected(): Boolean = true
                override fun maxChunkPayloadBytes(): Int = 400
                override fun sendControl(command: String): String =
                    if (command == "ota_info") """{"version":"0.4.0","slot":"app0","next_slot":"app1","state":"valid","max_bytes":3145728,"rollback_possible":false,"rollback_detected":false,"last_invalid":null,"running_sha256":""}"""
                    else throw HidLinkException("坏镜像拒收")
                override fun writeDataChunk(packet: ByteArray, withResponse: Boolean) = Unit
                override fun flushAck(expectedTotal: Int, windowAckExpected: Boolean, timeoutMs: Long): String = "ack $expectedTotal"
                override fun waitRebootAndReconnect(timeoutMs: Long): Boolean = false
            }
        }
        val failed = StandaloneAgentHost.runOtaUpgradeBlocking(
            app,
            "tok123",
            com.aifei.agent.bridge.OtaImageValidator.validate("fw.bin", java.io.ByteArrayInputStream(bytes)),
        )
        assertTrue(failed is com.aifei.agent.bridge.OtaUpgradeOutcome.Failed)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(progressText.text.toString().startsWith("错误："))

        // Verify RolledBack outcome updates both tvOtaProgress and tvOtaFirmwareInfo
        StandaloneAgentHost.installTestOtaTransport { _, _ ->
            var booted = false
            object : OtaTransport {
                override fun isConnected(): Boolean = true
                override fun maxChunkPayloadBytes(): Int = 496
                override fun sendControl(command: String): String = when {
                    command == "ota_info" -> if (!booted) {
                        """{"version":"0.4.0","slot":"app0","next_slot":"app1","state":"valid","max_bytes":3145728,"rollback_possible":false,"rollback_detected":false,"last_invalid":null,"running_sha256":""}"""
                    } else {
                        """{"version":"0.4.0","slot":"app0","next_slot":"app1","state":"valid","max_bytes":3145728,"rollback_possible":false,"rollback_detected":true,"last_invalid":"app1","running_sha256":"old"}"""
                    }
                    command.startsWith("ota_begin ") -> """{"slot":"app1","chunk_max":496,"window_bytes":4096}"""
                    command == "ota_end" -> """{"slot":"app1","reboot":true}"""
                    else -> "ok"
                }
                override fun writeDataChunk(packet: ByteArray, withResponse: Boolean) = Unit
                override fun flushAck(expectedTotal: Int, windowAckExpected: Boolean, timeoutMs: Long): String = "ack $expectedTotal"
                override fun waitRebootAndReconnect(timeoutMs: Long): Boolean {
                    booted = true
                    return true
                }
            }
        }
        val rolledBack = StandaloneAgentHost.runOtaUpgradeBlocking(
            app,
            "tok123",
            com.aifei.agent.bridge.OtaImageValidator.validate("fw.bin", java.io.ByteArrayInputStream(bytes)),
        )
        assertTrue(rolledBack is com.aifei.agent.bridge.OtaUpgradeOutcome.RolledBack)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.findViewById<TextView>(R.id.tvOtaFirmwareInfo).text.toString().contains("app1"))
        assertTrue(progressText.text.toString().contains("已自动回滚"))

        StandaloneAgentHost.reportOtaSelectionError("无法读取所选固件文件（流不可用）")
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(progressText.text.toString().contains("无法读取所选固件文件"))
        controller.pause().stop().destroy()
    }

    @Test
    fun `buildConnectedPeripheralSnapshot parses ota_info rollback fields from firmware replies`() {
        val transport = object : HidTransport {
            override fun write(line: String): String {
                val id = line.substringBefore(' ')
                return when {
                    line.startsWith("hello ") -> "ok hello"
                    line.endsWith(" status") -> """$id ok {"mode":"ble_abs","ble_abs":true,"path_guard":true,"keyboard":false}"""
                    line.endsWith(" wake_list") -> """$id ok {"active":"nihaoxiaozhi","words":["nihaoxiaozhi"]}"""
                    line.endsWith(" ota_info") -> """$id ok {"version":"0.4.0","slot":"app0","next_slot":"app1","state":"valid","max_bytes":3145728,"rollback_possible":false,"rollback_detected":true,"last_invalid":"app1","running_sha256":"abc"}"""
                    else -> "$id ok"
                }
            }
            override fun state(): LinkState = LinkState.CONNECTED
            override fun close() = Unit
        }
        val client = BleHidClient(transport, "tok").apply { connect() }
        val snap = StandaloneAgentHost.buildConnectedPeripheralSnapshot(client)
        assertTrue(snap.connected)
        assertEquals("0.4.0", snap.fwVersion)
        assertEquals("app0", snap.otaSlot)
        assertEquals("valid", snap.otaState)
        assertTrue(snap.otaRollbackDetected)
        assertEquals("app1", snap.otaLastInvalidSlot)
        assertTrue(snap.lastError?.contains("app1") == true)
    }

    @Test
    fun `startOta button shows token error on tvOtaProgress when no token is provided`() {
        AgentSettingsActivity.secretStoreFactory = { MemorySecrets() }
        val fakeClient = BleHidClient(object : HidTransport {
            override fun write(line: String): String = "ok hello"
            override fun state(): LinkState = LinkState.CONNECTED
            override fun close() = Unit
        }, "tok").apply { connect() }
        StandaloneAgentHost.installTestPeripheral(
            client = fakeClient,
            snapshot = PeripheralStatusSnapshot(
                connected = true,
                fwVersion = "0.4.0",
                otaSlot = "app0",
                otaState = "valid",
            ),
        )
        val bytes = makeEsp32S3Binary(1024, version = "0.4.1")
        assertTrue(
            StandaloneAgentHost.selectOtaFirmware("fw.bin", java.io.ByteArrayInputStream(bytes)).isSuccess
        )
        val controller = Robolectric.buildActivity(AgentSettingsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<EditText>(R.id.etHidToken).setText("")
        activity.findViewById<Button>(R.id.btnStartOta).performClick()
        assertTrue(
            activity.findViewById<TextView>(R.id.tvOtaProgress).text.toString().contains("HID Token")
        )
        controller.pause().stop().destroy()
    }
}
