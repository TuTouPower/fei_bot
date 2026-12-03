package com.aifei.agent.agent

import android.bluetooth.BluetoothManager
import android.content.Context
import com.aifei.agent.bridge.BleControlGatt
import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.HidMode
import com.aifei.agent.bridge.HidTransport
import com.aifei.agent.bridge.LinkState
import com.aifei.agent.bridge.WakeWordCatalog
import com.aifei.agent.executor.PointerExecutor
import com.aifei.agent.input.NodeTextWriter
import com.aifei.agent.input.NormalizedPoint
import com.aifei.agent.input.PointerExecutorTapper
import com.aifei.agent.input.SubmitActionLocator
import com.aifei.agent.input.TextInputRouter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class StandaloneRuntimeWiringTest {

    private class RecordingTransport : HidTransport {
        var linkState = LinkState.CONNECTED
        val writes = CopyOnWriteArrayList<String>()
        val replies = mutableMapOf<String, String>()

        override fun write(line: String): String {
            writes.add(line)
            if (line.startsWith("hello ")) return "ok hello"
            val id = line.substringBefore(' ')
            val cmd = line.substringAfter(' ')
            val payload = replies[cmd] ?: when {
                cmd == "status" -> "ok {\"mode\":\"ble_abs\",\"ble_abs\":true,\"keyboard\":false,\"path_guard\":true}"
                cmd == "wake_list" -> "ok {\"active\":\"nihaoxiaozhi\",\"words\":[\"nihaoxiaozhi\",\"sophia\",\"xiaoyutongxue\"]}"
                cmd.startsWith("wake_set ") -> "ok"
                else -> "ok"
            }
            return "$id $payload"
        }

        override fun writeEmergency(line: String): String = write(line)
        override fun state(): LinkState = linkState
        override fun close() { linkState = LinkState.DISCONNECTED }
    }

    private class FakeSecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun read(key: String): String? = map[key]
        override fun write(key: String, value: String) { map[key] = value }
    }

    @Before
    fun setUp() {
        StandaloneAgentHost.resetForTest()
    }

    @After
    fun tearDown() {
        StandaloneAgentHost.resetForTest()
    }

    @Test
    fun `ble hid client parses wake_list and dispatches wake_set cleanly`() {
        val transport = RecordingTransport()
        val client = BleHidClient(transport, "tok").apply { connect() }

        val catalog: WakeWordCatalog = client.wakeList()
        assertEquals("nihaoxiaozhi", catalog.active)
        assertEquals(listOf("nihaoxiaozhi", "sophia", "xiaoyutongxue"), catalog.words)

        assertTrue(client.wakeSet("sophia"))
        assertTrue(transport.writes.any { it.endsWith(" wake_set sophia") })
    }

    @Test
    fun `peripheral actuator routes gestures, keyboardless text, submit and emergency reset with zero hid keyboard commands`() {
        val transport = RecordingTransport()
        val client = BleHidClient(transport, "tok").apply { connect() }
        val executor = PointerExecutor(client = client, sleeper = { })
        val writtenNodes = mutableListOf<String>()
        val nodeWriter = object : NodeTextWriter {
            override fun available(): Boolean = true
            override fun write(text: String): Boolean {
                writtenNodes.add(text)
                return true
            }
        }
        val submitLocator = object : SubmitActionLocator {
            override fun findPageSubmitButton(): NormalizedPoint = NormalizedPoint(500, 420)
            override fun findSoftKeyboardActionKey(): NormalizedPoint? = null
        }
        val textRouter = TextInputRouter(
            pointer = PointerExecutorTapper(executor),
            nodeWriter = nodeWriter,
            submitLocator = submitLocator,
            sleeper = { },
        )
        val launched = mutableListOf<String>()
        val actuator = PeripheralActuator(
            clientProvider = { client },
            pointerProvider = { executor },
            textRouterProvider = { textRouter },
            launcher = { pkg -> launched.add(pkg); true },
            stop = HardStopController(),
            sleeper = { },
        )

        assertTrue(actuator.execute(AgentAction.Tap(500, 300)).ok)
        assertTrue(actuator.execute(AgentAction.Swipe(200, 500, 800, 500, 300)).ok)
        assertTrue(actuator.execute(AgentAction.Type("你好，独立助手")).ok)
        assertTrue(actuator.execute(AgentAction.Key("enter")).ok)
        assertTrue(actuator.execute(AgentAction.Back).ok)
        assertTrue(actuator.execute(AgentAction.Home).ok)
        assertTrue(actuator.execute(AgentAction.Launch(AgentPackages.TEST_APP)).ok)
        assertFalse(actuator.execute(AgentAction.Key("ctrl+v")).ok)

        actuator.releaseAll()

        assertEquals(listOf("你好，独立助手"), writtenNodes)
        assertEquals(listOf(AgentPackages.TEST_APP), launched)
        assertTrue("不得发送外设 type 指令", transport.writes.none { it.contains(" type ") })
        assertTrue("不得发送外设 key 指令", transport.writes.none { it.contains(" key ") })
        assertTrue("应包含点击指令", transport.writes.any { it.contains("tap ") })
        assertTrue("应包含滑动指令", transport.writes.any { it.contains("swipe ") })
        assertTrue("急停应下发 reset", transport.writes.last().endsWith(" reset"))
    }

    @Test
    fun `StandaloneAgentHost wires real AgentStopHub hid release, wake_set persistence and goal error reporting`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = FakeSecrets()
        val store = LocalAgentStore(app, secrets)
        store.saveConfig(
            AgentConfig(
                vlmBaseUrl = "https://vlm.example.com",
                vlmApiKey = "vlm-secret",
                vlmModel = "vlm-1",
                hidToken = "tok",
            )
        )
        val transport = RecordingTransport()
        val client = BleHidClient(transport, "tok").apply { connect() }
        StandaloneAgentHost.installTestPeripheral(
            client = client,
            snapshot = PeripheralStatusSnapshot(
                connected = true,
                linkSummary = "外设已连接（模式：ble_abs）",
                mode = HidMode.BLE_ABS,
                wakeWords = listOf("nihaoxiaozhi", "sophia"),
                activeWakeWord = "nihaoxiaozhi",
            ),
        )

        // 真实生产接线：不预装 fake HidControl，直接走 StandaloneAgentHost.ensureInitialized() + hardStop()
        StandaloneAgentHost.ensureInitialized()
        var inFlightCancelled = false
        AgentStopHub.controller().register { inFlightCancelled = true }
        val stopDone = CountDownLatch(1)
        val worker = Thread {
            StandaloneAgentHost.hardStop()
            stopDone.countDown()
        }
        worker.start()
        assertTrue(stopDone.await(2, TimeUnit.SECONDS))
        assertTrue("急停必须取消在途回调", inFlightCancelled)
        assertTrue("急停必须经由生产 HidControl 下发 reset", transport.writes.any { it.endsWith(" reset") })

        // 切换唤醒词：下发 wake_set 并落盘到 LocalAgentStore
        assertTrue(StandaloneAgentHost.selectWakeWord(store, "sophia"))
        assertTrue(transport.writes.any { it.endsWith(" wake_set sophia") })
        assertEquals("sophia", store.loadConfig().wakeWord)
        assertEquals("sophia", StandaloneAgentHost.peripheralState.value.activeWakeWord)

        // startGoal 遇到未连接无障碍服务（blocked_risk / blocked_stale）时必须回报中止原因，不能卡在「执行中」
        val statuses = CopyOnWriteArrayList<String>()
        val statusReceived = CountDownLatch(1)
        StandaloneAgentHost.startGoal(app, "填写测试表单", store) { msg ->
            statuses.add(msg)
            if (msg.contains("暂停") || msg.contains("中止") || msg.contains("异常")) {
                statusReceived.countDown()
            }
        }
        assertTrue("失败或阻断任务应立即上报状态而非卡在执行中", statusReceived.await(3, TimeUnit.SECONDS))
        assertTrue(statuses.any { it.contains("暂停") || it.contains("中止") })

        // 非 http/https 的模型地址须在校验期拒绝，避免运行时崩进程
        val badUrlCfg = AgentConfig(vlmBaseUrl = "ftp://bad.example.com", vlmApiKey = "k", vlmModel = "m")
        assertTrue(badUrlCfg.validationError()?.contains("http") == true)
    }

    @Test
    fun `launch target allowlist accepts allowed packages and aifei deeplinks while rejecting third-party apps and schemes`() {
        assertTrue(isLaunchTargetAllowed(AgentPackages.TEST_APP))
        assertTrue(isLaunchTargetAllowed(AgentPackages.SETTINGS))
        assertTrue(isLaunchTargetAllowed("aifei://wake"))
        assertFalse(isLaunchTargetAllowed("com.tencent.mm"))
        assertFalse(isLaunchTargetAllowed("tel:10086"))
        assertFalse(isLaunchTargetAllowed("https://evil.example.com"))
        assertFalse(isLaunchTargetAllowed(""))
    }

    @Test
    fun `local agent store encrypts hid token in secret store and persists wake word`() {
        val context = RuntimeEnvironment.getApplication()
        val secrets = FakeSecrets()
        val store = LocalAgentStore(context, secrets)
        val config = AgentConfig(
            vlmBaseUrl = "https://vlm.example.com",
            vlmApiKey = "vlm-secret",
            vlmModel = "vlm-1",
            hidToken = "esp32-hid-secret",
            wakeWord = "xiaoyutongxue",
        )
        store.saveConfig(config)

        assertEquals("esp32-hid-secret", secrets.map["hid_token"])
        val prefs = context.getSharedPreferences("local_agent", Context.MODE_PRIVATE)
        assertFalse(prefs.all.values.any { it == "esp32-hid-secret" })
        val reloaded = store.loadConfig()
        assertEquals("esp32-hid-secret", reloaded.hidToken)
        assertEquals("xiaoyutongxue", reloaded.wakeWord)
    }

    @Test
    fun `manifest declares launcher queries for Android 11+ app launch and registers hard stop receiver`() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        assertTrue("Android 11+ 需要 queries 才能解析目标应用启动 Intent", manifest.contains("<queries>"))
        assertTrue(manifest.contains("android.intent.action.MAIN"))
        assertTrue(manifest.contains("android.intent.category.LAUNCHER"))
        assertTrue("通知栏急停广播接收器必须在清单注册", manifest.contains(".service.HardStopReceiver"))
    }

    @Test
    fun `BleBridgeSession close stops autoReconnect cleanly without uncaught exceptions or stale callbacks`() {
        val app = RuntimeEnvironment.getApplication()
        val transport = com.aifei.agent.bridge.BleGattTransport(app)
        val discovery = com.aifei.agent.bridge.BleDeviceDiscovery(app)
        val states = CopyOnWriteArrayList<String>()
        val session = com.aifei.agent.bridge.BleBridgeSession(transport, discovery, "tok") { states.add(it) }
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
        try {
            // 触发断连进入后台重连线程，随后立即 close() 应安全中止并不发脏回调
            transport.onDisconnected?.invoke()
            assertEquals(listOf("disconnected"), states)
            session.close()
            Thread.sleep(150)
            assertEquals("关闭后不应再推送重连状态回调", listOf("disconnected"), states)
            assertTrue("close() 中断重连线程不得抛未捕获异常: $uncaught", uncaught.isEmpty())
            assertFalse("已关闭会话不得再发起连接", session.connect())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prevHandler)
        }
    }

    @Test
    fun `BleBridgeSession close interrupts blocked reconnect attempt and suppresses post-delay stale callbacks`() {
        val app = RuntimeEnvironment.getApplication()
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        val fakeDevice = adapter.getRemoteDevice("AA:BB:CC:DD:EE:FF")
        val transport = com.aifei.agent.bridge.BleGattTransport(app)
        val discovery = com.aifei.agent.bridge.BleDeviceDiscovery(app)
        val states = CopyOnWriteArrayList<String>()
        val connectEntered = CountDownLatch(1)
        val connectInterrupted = CountDownLatch(1)
        val shortDelayMs = 25L
        val session = com.aifei.agent.bridge.BleBridgeSession(
            transport = transport,
            discovery = discovery,
            token = "tok",
            onStateChanged = { states.add(it) },
            reconnectDelayMs = shortDelayMs,
            resolveReconnectDevice = { fakeDevice },
            connectTransport = {
                connectEntered.countDown()
                try {
                    CountDownLatch(1).await(5, TimeUnit.SECONDS)
                    true
                } catch (e: InterruptedException) {
                    connectInterrupted.countDown()
                    throw e
                }
            },
        )
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
        try {
            transport.onDisconnected?.invoke()
            assertEquals(listOf("disconnected"), states)
            assertTrue("应越过重连延迟并进入阻塞 connectTransport 阶段", connectEntered.await(2, TimeUnit.SECONDS))

            session.close()
            assertTrue("close() 必须中断正在阻塞的 reconnect 建连线程", connectInterrupted.await(2, TimeUnit.SECONDS))

            // 完整等待超过全部重连退避窗口，确认绝不发射 reconnected / reconnect_failed 脏回调
            Thread.sleep(shortDelayMs * (BleControlGatt.MAX_RECONNECT_ATTEMPTS + 3))
            assertEquals("关闭并等待完整重连周期后不得出现过期重连回调", listOf("disconnected"), states)
            assertTrue("中断阻塞重连不得抛未捕获异常: $uncaught", uncaught.isEmpty())

            // 同时验证 StandaloneAgentHost 拒绝已替换/过期会话的状态回流
            val activeClient = BleHidClient(RecordingTransport(), "tok").apply { connect() }
            StandaloneAgentHost.installTestPeripheral(
                client = activeClient,
                snapshot = PeripheralStatusSnapshot(
                    connected = true,
                    linkSummary = "外设已连接（模式：ble_abs）",
                    mode = HidMode.BLE_ABS,
                ),
            )
            StandaloneAgentHost.handleLinkTransition(session, "disconnected")
            assertTrue("过期会话的断连回调不得污染当前已连接状态", StandaloneAgentHost.peripheralState.value.connected)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prevHandler)
        }
    }
}
