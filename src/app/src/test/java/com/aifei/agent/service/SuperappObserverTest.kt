package com.aifei.agent.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.AgentFeedback
import com.aifei.agent.agent.AgentFrame
import com.aifei.agent.agent.AgentPackages
import com.aifei.agent.agent.AgentScopeMode
import com.aifei.agent.agent.FrameSource
import com.aifei.agent.agent.HardStopController
import com.aifei.agent.agent.InMemorySecretStore
import com.aifei.agent.agent.LocalAgentController
import com.aifei.agent.agent.LocalAgentRuntime
import com.aifei.agent.agent.LocalAgentStore
import com.aifei.agent.agent.PeripheralActuator
import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.HidTransport
import com.aifei.agent.bridge.LinkState
import com.aifei.agent.executor.PointerExecutor
import com.aifei.agent.input.NodeTextWriter
import com.aifei.agent.input.PointerExecutorTapper
import com.aifei.agent.input.TextInputRouter
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w1080dp-h2400dp-mdpi")
class SuperappObserverTest {

    @Test
    fun `buildUiSnapshot detects fullscreen incoming call for system incallui and voip while ignoring tos dialogs`() {
        val systemCall = listOf(
            ObservedWindow(
                type = AccessibilityWindowInfo.TYPE_APPLICATION,
                isActive = true,
                packageName = "com.android.incallui",
                nodes = listOf(
                    ObservedNode("13800138000", Rect(100, 300, 980, 400), clickable = false, editable = false, password = false),
                    ObservedNode("接听", Rect(700, 1800, 900, 2000), clickable = true, editable = false, password = false),
                ),
            )
        )
        assertTrue(buildUiSnapshot(systemCall, locked = false, secureFrame = false).incomingCall)

        val wechatCall = listOf(
            ObservedWindow(
                type = AccessibilityWindowInfo.TYPE_APPLICATION,
                isActive = true,
                packageName = "com.tencent.mm",
                nodes = listOf(
                    ObservedNode("张三 邀请你进行视频通话", Rect(100, 400, 980, 500), clickable = false, editable = false, password = false),
                    ObservedNode("接听", Rect(700, 1800, 900, 2000), clickable = true, editable = false, password = false),
                    ObservedNode("挂断", Rect(180, 1800, 380, 2000), clickable = true, editable = false, password = false),
                ),
            )
        )
        assertTrue(
            buildUiSnapshot(
                wechatCall,
                locked = false,
                secureFrame = false,
                packageAllowed = { AgentPackages.isPackageAllowed(it, AgentScopeMode.DAILY) },
            ).incomingCall
        )

        val tosDialog = listOf(
            ObservedWindow(
                type = AccessibilityWindowInfo.TYPE_APPLICATION,
                isActive = true,
                packageName = "com.example.shop",
                nodes = listOf(
                    ObservedNode("用户隐私协议更新", Rect(100, 800, 980, 900), clickable = false, editable = false, password = false),
                    ObservedNode("接受", Rect(600, 1400, 880, 1500), clickable = true, editable = false, password = false),
                    ObservedNode("拒绝", Rect(200, 1400, 480, 1500), clickable = true, editable = false, password = false),
                ),
            )
        )
        assertFalse(
            "普通隐私协议弹窗不得误判为来电",
            buildUiSnapshot(
                tosDialog,
                locked = false,
                secureFrame = false,
                packageAllowed = { AgentPackages.isPackageAllowed(it, AgentScopeMode.DAILY) },
            ).incomingCall
        )
    }

    @Test
    fun `buildUiSnapshot extracts top floating incoming call banner bounds without marking fullscreen call`() {
        val windows = listOf(
            ObservedWindow(
                type = AccessibilityWindowInfo.TYPE_APPLICATION,
                isActive = true,
                packageName = "com.sankuai.meituan",
                nodes = listOf(
                    ObservedNode("提交订单", Rect(700, 2100, 1020, 2250), clickable = true, editable = false, password = false),
                ),
                bounds = Rect(0, 0, 1080, 2400),
            ),
            ObservedWindow(
                type = AccessibilityWindowInfo.TYPE_SYSTEM,
                isActive = false,
                packageName = "com.android.systemui",
                nodes = listOf(
                    ObservedNode("语音来电", Rect(40, 80, 500, 150), clickable = false, editable = false, password = false),
                    ObservedNode("接听", Rect(780, 160, 1000, 260), clickable = true, editable = false, password = false),
                    ObservedNode("挂断", Rect(520, 160, 740, 260), clickable = true, editable = false, password = false),
                ),
                bounds = Rect(0, 0, 1080, 2400),
            ),
        )

        val snap = buildUiSnapshot(
            windows = windows,
            locked = false,
            secureFrame = false,
            packageAllowed = { AgentPackages.isPackageAllowed(it, AgentScopeMode.DAILY) },
            screenWidth = 1080,
            screenHeight = 2400,
        )
        assertFalse("顶栏悬浮横幅不应触发全屏来电暂停", snap.incomingCall)
        assertEquals(1, snap.callBannerRegions.size)
        val region = snap.callBannerRegions.first()
        assertTrue("横幅区域应覆盖挂断/接听按钮", region.contains(600, 90))
        assertFalse("下方业务按钮区域不应被横幅禁点覆盖", region.contains(850, 900))
    }

    @Suppress("DEPRECATION")
    @Test
    fun `real AccessibilityUiObserver treats showingHintText as empty input and exposes clickable send bounds`() {
        val controller = Robolectric.buildService(AiFeiAccessibilityService::class.java).create()
        val service = controller.get()
        try {
            val root = AccessibilityNodeInfo.obtain().apply {
                packageName = AgentPackages.TEST_APP
                setBoundsInScreen(Rect(0, 0, 1080, 2400))
            }
            val edit = AccessibilityNodeInfo.obtain().apply {
                packageName = AgentPackages.TEST_APP
                className = "android.widget.EditText"
                isEditable = true
                isFocused = true
                isShowingHintText = true
                text = "请输入消息"
                hintText = "请输入消息"
                setBoundsInScreen(Rect(40, 2000, 800, 2150))
            }
            val sendBtn = AccessibilityNodeInfo.obtain().apply {
                packageName = AgentPackages.TEST_APP
                className = "android.widget.Button"
                text = "发送"
                isClickable = true
                isEnabled = true
                setBoundsInScreen(Rect(840, 2000, 1040, 2150))
            }
            val parentContainer = AccessibilityNodeInfo.obtain().apply {
                packageName = AgentPackages.TEST_APP
                className = "android.widget.LinearLayout"
                isClickable = true
                isEnabled = true
                setBoundsInScreen(Rect(40, 1820, 300, 1940))
            }
            val childLabel = AccessibilityNodeInfo.obtain().apply {
                packageName = AgentPackages.TEST_APP
                className = "android.widget.TextView"
                text = "提交"
                isClickable = false
                isEnabled = true
                setBoundsInScreen(Rect(50, 1830, 290, 1930))
            }
            shadowOf(parentContainer).addChild(childLabel)
            shadowOf(root).addChild(edit)
            shadowOf(root).addChild(sendBtn)
            shadowOf(root).addChild(parentContainer)

            val win = AccessibilityWindowInfo.obtain()
            shadowOf(win).apply {
                setType(AccessibilityWindowInfo.TYPE_APPLICATION)
                setActive(true)
                setBoundsInScreen(Rect(0, 0, 1080, 2400))
                setRoot(root)
            }
            shadowOf(service).setWindows(listOf(win))

            val observer = AccessibilityUiObserver(serviceProvider = { service })
            val snapshot = observer.snapshot()
            assertEquals(1, snapshot.editableFields.size)
            assertEquals("占位提示语不得算作已输入文本", "", snapshot.editableFields.first().text)
            assertTrue(snapshot.editableFields.first().focused)
            assertTrue(
                snapshot.clickableTargets.any {
                    it.label == "发送" && it.bounds.contains(870, 860)
                }
            )
            assertTrue(
                "父容器可点包裹的文本按钮也应被识别为可点击发送/提交目标",
                snapshot.clickableTargets.any {
                    it.label == "提交" && it.bounds.contains(150, 780)
                }
            )
        } finally {
            controller.destroy()
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun `real AccessibilityUiObserver recognizes TYPE_SYSTEM floating call banner and fullscreen call window tree`() {
        val controller = Robolectric.buildService(AiFeiAccessibilityService::class.java).create()
        val service = controller.get()
        try {
            val appRoot = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.sankuai.meituan"
                setBoundsInScreen(Rect(0, 0, 1080, 2400))
            }
            val orderBtn = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.sankuai.meituan"
                text = "提交订单"
                isClickable = true
                setBoundsInScreen(Rect(700, 2100, 1020, 2250))
            }
            shadowOf(appRoot).addChild(orderBtn)
            val appWin = AccessibilityWindowInfo.obtain()
            shadowOf(appWin).apply {
                setType(AccessibilityWindowInfo.TYPE_APPLICATION)
                setActive(true)
                setBoundsInScreen(Rect(0, 0, 1080, 2400))
                setRoot(appRoot)
            }

            val sysRoot = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.android.systemui"
                setBoundsInScreen(Rect(0, 0, 1080, 2400))
            }
            val callTitle = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.android.systemui"
                text = "语音来电"
                setBoundsInScreen(Rect(40, 80, 500, 150))
            }
            val answerBtn = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.android.systemui"
                text = "接听"
                isClickable = true
                setBoundsInScreen(Rect(780, 160, 1000, 260))
            }
            val hangupBtn = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.android.systemui"
                text = "挂断"
                isClickable = true
                setBoundsInScreen(Rect(520, 160, 740, 260))
            }
            shadowOf(sysRoot).addChild(callTitle)
            shadowOf(sysRoot).addChild(answerBtn)
            shadowOf(sysRoot).addChild(hangupBtn)
            val sysWin = AccessibilityWindowInfo.obtain()
            shadowOf(sysWin).apply {
                setType(AccessibilityWindowInfo.TYPE_SYSTEM)
                setActive(false)
                setBoundsInScreen(Rect(0, 0, 1080, 2400))
                setRoot(sysRoot)
            }
            shadowOf(service).setWindows(listOf(appWin, sysWin))

            val observer = AccessibilityUiObserver(
                serviceProvider = { service },
                packageAllowed = { AgentPackages.isPackageAllowed(it, AgentScopeMode.DAILY) },
            )
            val bannerSnap = observer.snapshot()
            assertFalse("顶栏悬浮横幅不得误判为全屏来电", bannerSnap.incomingCall)
            assertEquals(1, bannerSnap.callBannerRegions.size)
            assertTrue(bannerSnap.callBannerRegions.first().contains(600, 90))
            assertFalse(bannerSnap.callBannerRegions.first().contains(850, 900))

            // 切入全屏来电界面
            val incallRoot = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.android.incallui"
                setBoundsInScreen(Rect(0, 0, 1080, 2400))
            }
            val incallAnswer = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.android.incallui"
                text = "接听"
                isClickable = true
                setBoundsInScreen(Rect(700, 1800, 900, 2000))
            }
            shadowOf(incallRoot).addChild(incallAnswer)
            val incallWin = AccessibilityWindowInfo.obtain()
            shadowOf(incallWin).apply {
                setType(AccessibilityWindowInfo.TYPE_APPLICATION)
                setActive(true)
                setBoundsInScreen(Rect(0, 0, 1080, 2400))
                setRoot(incallRoot)
            }
            shadowOf(service).setWindows(listOf(incallWin))

            val fullCallSnap = observer.snapshot()
            assertTrue("全屏来电必须被真实无障碍观察器识别", fullCallSnap.incomingCall)
        } finally {
            controller.destroy()
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun `end-to-end LocalAgentController with real AccessibilityUiObserver, TextInputRouter and VLM HTTP catches unlanded input, allows refill, and prevents duplicate send`() {
        val app = RuntimeEnvironment.getApplication()
        val store = LocalAgentStore(app, InMemorySecretStore())
        val config = AgentConfig(
            vlmBaseUrl = "https://vlm.example.com",
            vlmApiKey = "key",
            vlmModel = "vlm-1",
            scopeMode = AgentScopeMode.DAILY,
            maxSteps = 8,
            stuckThreshold = 3,
        )
        val serviceController = Robolectric.buildService(AiFeiAccessibilityService::class.java).create()
        val service = serviceController.get()
        var currentInputText = ""
        var showingHint = true
        var writeCount = 0

        fun refreshWindow() {
            val root = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.example.chat"
                setBoundsInScreen(Rect(0, 0, 1080, 2400))
            }
            val edit = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.example.chat"
                className = "android.widget.EditText"
                isEditable = true
                isFocused = true
                isShowingHintText = showingHint
                text = if (showingHint) "请输入消息" else currentInputText
                hintText = "请输入消息"
                setBoundsInScreen(Rect(40, 2000, 800, 2150))
            }
            val sendBtn = AccessibilityNodeInfo.obtain().apply {
                packageName = "com.example.chat"
                className = "android.widget.Button"
                text = "发送"
                isClickable = true
                isEnabled = true
                setBoundsInScreen(Rect(840, 2000, 1040, 2150))
            }
            shadowOf(root).addChild(edit)
            shadowOf(root).addChild(sendBtn)
            val win = AccessibilityWindowInfo.obtain()
            shadowOf(win).apply {
                setType(AccessibilityWindowInfo.TYPE_APPLICATION)
                setActive(true)
                setBoundsInScreen(Rect(0, 0, 1080, 2400))
                setRoot(root)
            }
            shadowOf(service).setWindows(listOf(win))
        }

        val transport = object : HidTransport {
            val writes = mutableListOf<String>()
            override fun write(line: String): String {
                writes += line
                if (line.startsWith("hello ")) return "ok hello"
                val id = line.substringBefore(' ')
                val cmd = line.substringAfter(' ')
                val payload = if (cmd == "status") {
                    "ok {\"mode\":\"ble_abs\",\"ble_abs\":true,\"keyboard\":false,\"path_guard\":true}"
                } else {
                    "ok"
                }
                return "$id $payload"
            }
            override fun writeEmergency(line: String): String = write(line)
            override fun state(): LinkState = LinkState.CONNECTED
            override fun close() = Unit
        }
        val client = BleHidClient(transport, "tok").apply { connect() }
        val pointer = PointerExecutor(client = client, sleeper = { })
        val router = TextInputRouter(
            pointer = PointerExecutorTapper(pointer),
            nodeWriter = object : NodeTextWriter {
                override fun available(): Boolean = true
                override fun write(text: String): Boolean {
                    writeCount++
                    if (writeCount >= 2) {
                        currentInputText = text
                        showingHint = false
                    }
                    refreshWindow()
                    return true
                }
            },
            sleeper = { },
        )
        val actuator = PeripheralActuator(
            clientProvider = { client },
            pointerProvider = { pointer },
            textRouterProvider = { router },
            launcher = { false },
            stop = HardStopController(),
        )
        val observer = AccessibilityUiObserver(
            serviceProvider = { service },
            packageAllowed = { pkg -> AgentPackages.isPackageAllowed(pkg, config.scopeMode) },
        )
        var frameSeq = 1L
        val frames = object : FrameSource {
            override fun latest(): AgentFrame = AgentFrame(frameSeq, "QUJD", "d$frameSeq", frameSeq, 1080, 2400)
            override fun waitNewerThan(seq: Long, timeoutMs: Long): AgentFrame {
                frameSeq = seq + 1
                return AgentFrame(frameSeq, "QUJD", "d$frameSeq", frameSeq, 1080, 2400)
            }
        }

        val capturedRequests = mutableListOf<JSONObject>()
        val scriptedActions = ArrayDeque(
            listOf(
                JSONObject().put("type", "type").put("text", "你好外卖"),
                JSONObject().put("type", "tap").put("x", 870).put("y", 860), // 第1次空框拦截
                JSONObject().put("type", "type").put("text", "你好外卖"), // 重填成功
                JSONObject().put("type", "tap").put("x", 870).put("y", 860), // 发送放行
                JSONObject().put("type", "tap").put("x", 870).put("y", 860), // 紧邻重复发送拦截
                JSONObject().put("type", "finish"),
            )
        )
        val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val reqBuf = okio.Buffer()
            chain.request().body!!.writeTo(reqBuf)
            val reqJson = JSONObject(reqBuf.readUtf8())
            capturedRequests += reqJson
            val seq = capturedRequests.last().let {
                val userText = it.getJSONArray("messages").getJSONObject(1).getJSONArray("content").getJSONObject(0).getString("text")
                Regex("帧序号：(\\d+)").find(userText)!!.groupValues[1].toLong()
            }
            val nextAction = scriptedActions.removeFirst()
            val content = JSONObject().put("frame_seq", seq).put("action", nextAction)
            if (nextAction.getString("type") == "finish") content.put("reply", "已安全发送一次")
            val body = JSONObject().put(
                "choices", JSONArray().put(
                    JSONObject().put("message", JSONObject().put("role", "assistant").put("content", content.toString()))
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

        try {
            refreshWindow()
            val controller = LocalAgentController(
                store = store,
                config = config,
                frames = frames,
                observer = observer,
                actuator = actuator,
                feedback = object : AgentFeedback { override fun notify(message: String) = Unit },
                httpClient = http,
                stop = HardStopController(),
            )
            val result = controller.runGoalBlocking("发送一条消息")
            assertEquals(LocalAgentRuntime.STATUS_FINISHED, result.status)
            assertEquals("已安全发送一次", result.reply)
            assertEquals(6, capturedRequests.size)

            val tapWrites = transport.writes.filter { it.contains("in_mode ble_abs tap ") }
            assertEquals("真实外设发送点击必须只执行 1 次: $tapWrites", 1, tapWrites.size)

            val step1Prompt = capturedRequests[0]
                .getJSONArray("messages").getJSONObject(1)
                .getJSONArray("content").getJSONObject(0).getString("text")
            assertTrue(step1Prompt, step1Prompt.contains("可点:发送"))

            val step3Prompt = capturedRequests[2]
                .getJSONArray("messages").getJSONObject(1)
                .getJSONArray("content").getJSONObject(0).getString("text")
            assertTrue(step3Prompt, step3Prompt.contains("未上屏"))

            val step4Prompt = capturedRequests[3]
                .getJSONArray("messages").getJSONObject(1)
                .getJSONArray("content").getJSONObject(0).getString("text")
            assertTrue(step4Prompt, step4Prompt.contains("输入框:你好外卖"))

            val step6Prompt = capturedRequests[5]
                .getJSONArray("messages").getJSONObject(1)
                .getJSONArray("content").getJSONObject(0).getString("text")
            assertTrue(step6Prompt, step6Prompt.contains("重复"))
        } finally {
            serviceController.destroy()
        }
    }
}
