package com.aifei.agent.agent

import android.bluetooth.BluetoothManager
import android.content.Intent
import com.aifei.agent.bridge.BleControlGatt
import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.BleVoiceGatt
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
import com.aifei.agent.service.HardStopReceiver
import com.aifei.agent.voice.StandaloneVoiceRuntime
import com.aifei.agent.voice.TtsEngine
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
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
    fun `board selection updates its snapshot without changing encrypted app settings`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = InMemorySecretStore()
        val store = LocalAgentStore(app, secrets)
        val config = AgentConfig(vlmModel = "model", hidToken = "tok")
        store.saveConfig(config)
        val stateBefore = secrets.values.toMap()
        val transport = RecordingTransport()
        val client = BleHidClient(transport, "tok").apply { connect() }
        StandaloneAgentHost.installTestPeripheral(
            client = client,
            snapshot = PeripheralStatusSnapshot(
                connected = true,
                mode = HidMode.BLE_ABS,
                wakeWords = listOf("nihaoxiaozhi", "sophia"),
                activeWakeWord = "nihaoxiaozhi",
            ),
        )

        assertTrue(StandaloneAgentHost.selectWakeWord("sophia"))
        assertTrue(transport.writes.any { it.endsWith(" wake_set sophia") })
        assertEquals("sophia", StandaloneAgentHost.peripheralState.value.activeWakeWord)
        assertEquals(stateBefore, secrets.values)
        assertEquals(config, store.loadConfig())
    }

    @Test
    fun `starting a goal without capture reports the stopped result`() {
        val app = RuntimeEnvironment.getApplication()
        val store = LocalAgentStore(app, InMemorySecretStore())
        store.saveConfig(AgentConfig(
            vlmBaseUrl = "https://vlm.example.com",
            vlmApiKey = "vlm-secret",
            vlmModel = "vlm-1",
            hidToken = "tok",
        ))
        val transport = RecordingTransport()
        StandaloneAgentHost.installTestPeripheral(BleHidClient(transport, "tok").apply { connect() })
        val statusReceived = CountDownLatch(1)
        val statuses = CopyOnWriteArrayList<String>()

        StandaloneAgentHost.startGoal(app, "填写测试表单", store) { status ->
            statuses.add(status)
            if (status.contains("暂停") || status.contains("中止")) statusReceived.countDown()
        }

        assertTrue(statusReceived.await(3, TimeUnit.SECONDS))
        assertTrue(statuses.any { it.contains("暂停") || it.contains("中止") })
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

    @Test
    fun `manual and spoken goals share one session gate and peripheral connect precondition`() {
        val app = RuntimeEnvironment.getApplication()
        val store = LocalAgentStore(app, InMemorySecretStore())
        store.saveConfig(
            AgentConfig(
                vlmBaseUrl = "https://vlm.example.com",
                vlmApiKey = "vlm-secret",
                vlmModel = "vlm-1",
                hidToken = "tok-1",
            )
        )
        val connectTokens = CopyOnWriteArrayList<String>()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val firstDone = CountDownLatch(1)
        val busyStatus = CopyOnWriteArrayList<String>()

        Thread {
            StandaloneAgentHost.runManagedGoal(
                appContext = app,
                goal = "手动目标",
                store = store,
                onStatus = {},
                notifyVoiceFollowUp = true,
                connectIfNeeded = { _, token ->
                    connectTokens.add(token)
                    PeripheralStatusSnapshot(connected = true)
                },
                runner = { _, _, _, _, _, _, _ ->
                    started.countDown()
                    release.await(2, TimeUnit.SECONDS)
                    RunResult(LocalAgentRuntime.STATUS_FINISHED, 1)
                },
            )
            firstDone.countDown()
        }.start()

        assertTrue(started.await(2, TimeUnit.SECONDS))
        val secondResult = StandaloneAgentHost.runManagedGoal(
            appContext = app,
            goal = "语音目标",
            store = store,
            onStatus = { busyStatus.add(it) },
            notifyVoiceFollowUp = false,
            connectIfNeeded = { _, token ->
                connectTokens.add(token)
                PeripheralStatusSnapshot(connected = true)
            },
            runner = { _, _, _, _, _, _, _ -> RunResult(LocalAgentRuntime.STATUS_FINISHED, 1) },
        )
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_EXECUTION, secondResult.status)
        assertTrue(busyStatus.any { it.contains("已有本地任务在执行") })
        assertEquals(listOf("tok-1"), connectTokens.toList())

        release.countDown()
        assertTrue(firstDone.await(2, TimeUnit.SECONDS))

        // 结束后语音路径同样走自动建连前置条件
        val voiceResult = StandaloneAgentHost.runManagedGoal(
            appContext = app,
            goal = "语音目标",
            store = store,
            onStatus = {},
            notifyVoiceFollowUp = false,
            connectIfNeeded = { _, token ->
                connectTokens.add(token)
                PeripheralStatusSnapshot(connected = true)
            },
            runner = { _, _, _, _, _, _, _ -> RunResult(LocalAgentRuntime.STATUS_FINISHED, 1) },
        )
        assertEquals(LocalAgentRuntime.STATUS_FINISHED, voiceResult.status)
        assertEquals(listOf("tok-1", "tok-1"), connectTokens.toList())
    }

    @Test
    fun `LocalAgentController reuses a single OkHttpClient across multiple model steps`() {
        val app = RuntimeEnvironment.getApplication()
        val store = LocalAgentStore(app, InMemorySecretStore())
        val config = AgentConfig(
            vlmBaseUrl = "https://vlm.example.com",
            vlmApiKey = "key",
            vlmModel = "vlm-1",
            maxSteps = 4,
            stuckThreshold = 3,
        )
        var stepCalls = 0
        val sharedHttp = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            stepCalls++
            val content = if (stepCalls == 1) {
                JSONObject().put("frame_seq", 1).put(
                    "action", JSONObject().put("type", "tap").put("x", 100).put("y", 200)
                )
            } else {
                JSONObject().put("frame_seq", 2).put(
                    "action", JSONObject().put("type", "finish")
                ).put("reply", "ok")
            }
            val body = JSONObject().put(
                "choices", JSONArray().put(
                    JSONObject().put(
                        "message", JSONObject().put("role", "assistant").put("content", content.toString())
                    )
                )
            ).toString()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }).build()

        var currentSeq = 1L
        val frames = object : FrameSource {
            override fun latest(): AgentFrame = AgentFrame(currentSeq, "QUJD", "d$currentSeq", currentSeq, 1080, 2400)
            override fun waitNewerThan(seq: Long, timeoutMs: Long): AgentFrame {
                currentSeq = seq + 1
                return AgentFrame(currentSeq, "QUJD", "d$currentSeq", currentSeq, 1080, 2400)
            }
        }
        val controller = LocalAgentController(
            store = store,
            config = config,
            frames = frames,
            observer = object : UiObserver {
                override fun snapshot(): UiSnapshot = UiSnapshot(AgentPackages.TEST_APP)
                override fun elements(): List<String> = emptyList()
            },
            actuator = object : Actuator {
                override fun execute(action: AgentAction): ExecutionResult = ExecutionResult(true)
                override fun releaseAll() = Unit
            },
            feedback = object : AgentFeedback {
                override fun notify(message: String) = Unit
            },
            httpClient = sharedHttp,
            stop = HardStopController(),
        )

        val result = controller.runGoalBlocking("测试两步复用")
        assertEquals(LocalAgentRuntime.STATUS_FINISHED, result.status)
        assertEquals(2, stepCalls)
    }

    @Test
    fun `StandaloneVoiceRuntime reuses single HTTP client, awaits mute before speaking, and cancels in-flight ASR on hard stop`() {
        val app = RuntimeEnvironment.getApplication()
        val cfg = AgentConfig(
            asrBaseUrl = "https://asr.example.com",
            asrApiKey = "asr-key",
            asrModel = "whisper-1",
        )
        val events = CopyOnWriteArrayList<String>()
        val muteGate = CountDownLatch(1)
        val muteEntered = CountDownLatch(1)
        val ttsSpoken = CountDownLatch(1)
        var asrRequests = 0
        val asrEntered = CountDownLatch(1)
        val asrCancelled = CountDownLatch(1)

        val sharedAsrHttp = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            asrRequests++
            if (asrRequests == 1) {
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{\"text\":\"第一次语音\"}".toResponseBody("application/json".toMediaType()))
                    .build()
            } else {
                asrEntered.countDown()
                val call = chain.call()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                while (!call.isCanceled() && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                }
                if (call.isCanceled()) asrCancelled.countDown()
                throw java.io.IOException("canceled")
            }
        }).build()

        val fakeTts = object : TtsEngine {
            private var done: (() -> Unit)? = null
            override fun speak(text: String, onDone: () -> Unit, onError: (String) -> Unit) {
                events.add("speak:$text")
                done = onDone
                ttsSpoken.countDown()
            }
            override fun stop() = Unit
            override fun chineseOfflineAvailable(): Boolean = true
            fun finish() = done?.invoke()
        }

        val firstGoalDone = CountDownLatch(1)
        val runtime = StandaloneVoiceRuntime(
            context = app,
            transportProvider = { null },
            configProvider = { cfg },
            runGoal = {
                firstGoalDone.countDown()
                RunResult(LocalAgentRuntime.STATUS_FINISHED, 1)
            },
            onHardStop = {},
            ttsEngine = fakeTts,
            writeVoiceControl = { cmd ->
                if (cmd == BleVoiceGatt.CMD_MUTE) {
                    muteEntered.countDown()
                    muteGate.await(2, TimeUnit.SECONDS)
                    events.add("mute_acked")
                } else if (cmd == BleVoiceGatt.CMD_UNMUTE) {
                    events.add("unmute_acked")
                } else if (cmd == BleVoiceGatt.CMD_LISTEN) {
                    events.add("listen_acked")
                }
                true
            },
            asrHttpClient = sharedAsrHttp,
            tailGuardMs = 0L,
        )
        try {
            StandaloneAgentHost.ensureInitialized()
            StandaloneAgentHost.installTestVoiceRuntime(runtime)

            // 1) 验证静音确认完成之前 TTS 绝不开始播报
            Thread { runtime.speech.speak("测试播报") }.start()
            assertTrue(muteEntered.await(2, TimeUnit.SECONDS))
            Thread.sleep(40)
            assertTrue("外设静音确认前不得启动 TTS: $events", events.none { it.startsWith("speak:") })
            muteGate.countDown()
            assertTrue(ttsSpoken.await(2, TimeUnit.SECONDS))
            assertEquals(listOf("mute_acked", "speak:测试播报"), events.toList())
            fakeTts.finish()
            assertEquals(listOf("mute_acked", "speak:测试播报", "unmute_acked"), events.toList())

            // 2) 验证多轮听写复用同一个 OkHttpClient，且 HardStopReceiver 立即取消在途 ASR 请求
            fun packet(flags: Int, seq: Int, payload: ByteArray = ByteArray(0)): ByteArray {
                val out = ByteArray(8 + payload.size)
                out[0] = 'A'.code.toByte()
                out[1] = 'F'.code.toByte()
                out[2] = 1
                out[3] = flags.toByte()
                out[4] = (seq and 0xFF).toByte()
                out[5] = ((seq shr 8) and 0xFF).toByte()
                out[6] = (payload.size and 0xFF).toByte()
                out[7] = ((payload.size shr 8) and 0xFF).toByte()
                payload.copyInto(out, 8)
                return out
            }
            val chunk = ByteArray(10) { 0x11 }
            runtime.onBleAudioPacket(packet(BleVoiceGatt.FLAG_START, 0))
            runtime.onBleAudioPacket(packet(BleVoiceGatt.FLAG_DATA, 1, chunk))
            runtime.onBleAudioPacket(packet(BleVoiceGatt.FLAG_END, 2))
            assertTrue(firstGoalDone.await(2, TimeUnit.SECONDS))

            runtime.onBleAudioPacket(packet(BleVoiceGatt.FLAG_START, 0))
            runtime.onBleAudioPacket(packet(BleVoiceGatt.FLAG_DATA, 1, chunk))
            runtime.onBleAudioPacket(packet(BleVoiceGatt.FLAG_END, 2))
            assertTrue(asrEntered.await(2, TimeUnit.SECONDS))

            HardStopReceiver().onReceive(app, Intent())
            assertTrue("HardStopReceiver 必须立即取消在途 ASR 请求", asrCancelled.await(2, TimeUnit.SECONDS))
            assertEquals(2, asrRequests)
        } finally {
            muteGate.countDown()
            runtime.shutdown()
        }
    }

    @Test
    fun `HardStopReceiver does not block on slow voice unmute and runManagedGoal aborts cleanly when stopped during connect`() {
        val app = RuntimeEnvironment.getApplication()
        val store = LocalAgentStore(app, InMemorySecretStore())
        store.saveConfig(
            AgentConfig(
                vlmBaseUrl = "https://vlm.example.com",
                vlmApiKey = "vlm-secret",
                vlmModel = "vlm-1",
                hidToken = "tok-1",
            )
        )

        // 1) 慢 BLE 解除静音不得阻塞 HardStopReceiver.onReceive 与 HID reset
        val unmuteGate = CountDownLatch(1)
        val fakeTts = object : TtsEngine {
            override fun speak(text: String, onDone: () -> Unit, onError: (String) -> Unit) = Unit
            override fun stop() = Unit
            override fun chineseOfflineAvailable(): Boolean = true
        }
        val runtime = StandaloneVoiceRuntime(
            context = app,
            transportProvider = { null },
            configProvider = { store.loadConfig() },
            runGoal = { RunResult(LocalAgentRuntime.STATUS_FINISHED, 1) },
            onHardStop = {},
            ttsEngine = fakeTts,
            writeVoiceControl = { cmd ->
                if (cmd == BleVoiceGatt.CMD_UNMUTE) {
                    unmuteGate.await(2, TimeUnit.SECONDS)
                }
                true
            },
        )
        try {
            StandaloneAgentHost.ensureInitialized()
            StandaloneAgentHost.installTestVoiceRuntime(runtime)
            assertTrue(runtime.speech.speak("正在播报"))
            val t0 = System.nanoTime()
            HardStopReceiver().onReceive(app, Intent())
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
            assertTrue("HardStopReceiver 不得被慢速 BLE 解除静音阻塞，耗时=${elapsedMs}ms", elapsedMs < 300L)
        } finally {
            unmuteGate.countDown()
            runtime.shutdown()
            StandaloneAgentHost.resetForTest()
        }

        // 2) 连接阶段触发急停时，runManagedGoal 直接返回 STATUS_STOPPED 且不进入 runner
        var runnerCalls = 0
        val statuses = CopyOnWriteArrayList<String>()
        val result = StandaloneAgentHost.runManagedGoal(
            appContext = app,
            goal = "连接中急停",
            store = store,
            onStatus = { statuses.add(it) },
            notifyVoiceFollowUp = true,
            reportTerminalOnStatus = true,
            connectIfNeeded = { _, _ ->
                StandaloneAgentHost.hardStop()
                PeripheralStatusSnapshot(connected = false)
            },
            runner = { _, _, _, _, _, _, _ ->
                runnerCalls++
                RunResult(LocalAgentRuntime.STATUS_FINISHED, 1)
            },
        )
        assertEquals(LocalAgentRuntime.STATUS_STOPPED, result.status)
        assertEquals(0, runnerCalls)
        assertEquals(listOf("任务已急停中止"), statuses.toList())

        // 3) startGoal 遇到配置缺失只发送一次状态，不覆写为通用中止文案
        val emptyStore = LocalAgentStore(app, InMemorySecretStore())
        val configErrors = CopyOnWriteArrayList<String>()
        val errLatch = CountDownLatch(1)
        StandaloneAgentHost.startGoal(app, "无配置任务", emptyStore) { msg ->
            configErrors.add(msg)
            errLatch.countDown()
        }
        assertTrue(errLatch.await(2, TimeUnit.SECONDS))
        Thread.sleep(50)
        assertEquals(listOf("缺少多模态模型配置"), configErrors.toList())
    }

    @Test
    fun `buildConnectedPeripheralSnapshot reports empty wake catalog and wake_list failure without fallback defaults`() {
        val emptyTransport = RecordingTransport().apply {
            replies["wake_list"] = "ok {\"active\":\"\",\"words\":[]}"
        }
        val emptyClient = BleHidClient(emptyTransport, "tok").apply { connect() }
        val emptySnap = StandaloneAgentHost.buildConnectedPeripheralSnapshot(emptyClient)
        assertTrue(emptySnap.connected)
        assertEquals(HidMode.BLE_ABS, emptySnap.mode)
        assertTrue("空词表不得伪造默认唤醒词", emptySnap.wakeWords.isEmpty())
        assertEquals("", emptySnap.activeWakeWord)
        assertTrue(emptySnap.wakeCatalogError?.contains("空词表") == true)

        val errTransport = RecordingTransport().apply {
            replies["wake_list"] = "err wake disabled"
        }
        val errClient = BleHidClient(errTransport, "tok").apply { connect() }
        val errSnap = StandaloneAgentHost.buildConnectedPeripheralSnapshot(errClient)
        assertTrue(errSnap.connected)
        assertTrue("读取失败不得伪造默认唤醒词", errSnap.wakeWords.isEmpty())
        assertEquals("", errSnap.activeWakeWord)
        assertTrue(errSnap.wakeCatalogError?.contains("读取板载唤醒词失败") == true)
    }
}
