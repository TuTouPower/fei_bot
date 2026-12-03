package com.aifei.agent.ui

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.aifei.agent.R
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.InMemorySecretStore
import com.aifei.agent.agent.LocalAgentStore
import com.aifei.agent.agent.PeripheralStatusSnapshot
import com.aifei.agent.agent.StandaloneAgentHost
import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.HidMode
import com.aifei.agent.bridge.HidTransport
import com.aifei.agent.bridge.LinkState
import com.aifei.agent.service.AiFeiAccessibilityService
import com.aifei.agent.voice.OfflineTtsEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ReadinessCheckupTest {
    private var service: ServiceController<AiFeiAccessibilityService>? = null

    private class FakeTtsProbe(
        var engineReady: Boolean = true,
        var chineseOffline: Boolean = true,
        var onSpeak: ((String) -> Unit)? = null,
    ) : TtsHealthProbe {
        val spokenTexts = mutableListOf<String>()
        override fun isEngineReady(): Boolean = engineReady
        override fun isChineseOfflineAvailable(): Boolean = engineReady && chineseOffline
        override fun speakTestPhrase(text: String, onDone: () -> Unit, onError: (String) -> Unit) {
            spokenTexts.add(text)
            onSpeak?.invoke(text)
            if (isChineseOfflineAvailable()) onDone() else onError("缺少离线中文语音包")
        }
        override fun shutdown() = Unit
    }

    private fun fullReadyInput() = ReadinessInput(
        accessibilityBound = true,
        accessibilityRegistered = true,
        hasWriteSecureSettings = false,
        notificationPermissionGranted = true,
        notificationsEnabled = true,
        bluetoothConnectGranted = true,
        hasBondedPeripheral = true,
        hidTokenConfigured = true,
        peripheralConnected = true,
        peripheralSummary = "外设已连接（模式：ble_abs）",
        blePaired = true,
        pairingWindowOpen = false,
        pairingWindowRemainingSec = 0,
        ttsEngineReady = true,
        chineseOfflineTtsAvailable = true,
        asrBaseUrlConfigured = true,
        asrApiKeyConfigured = true,
        asrModelConfigured = true,
        asrUrlValid = true,
        activeWakeWord = "nihaoxiaozhi",
        wakeWordsCount = 13,
        localStoreHealthy = true,
        vlmBaseUrlConfigured = true,
        vlmApiKeyConfigured = true,
        vlmModelConfigured = true,
        vlmValidationError = null,
    )

    @Before
    fun setUp() {
        StandaloneAgentHost.resetForTest()
    }

    @After
    fun tearDown() {
        MainActivity.secretStoreFactory = null
        MainActivity.ttsProbeFactory = null
        MainActivity.accessibilityRebindRunner = null
        MainActivity.peripheralReconnectRunner = null
        ShadowTextToSpeech.reset()
        AiFeiAccessibilityService.instance?.stopSharing()
        service?.destroy()
        StandaloneAgentHost.resetForTest()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun connectAccessibilityService() {
        val controller = Robolectric.buildService(AiFeiAccessibilityService::class.java).create()
        service = controller
        ReflectionHelpers.callInstanceMethod<Void>(controller.get(), "onServiceConnected")
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `evaluate returns four ready lights and clean whole device summary when all capabilities are ready`() {
        val report = ReadinessDiagnostics.evaluate(fullReadyInput())

        assertTrue(report.allReady)
        assertEquals(0, report.abnormalCount)
        assertEquals(4, report.lights.size)
        assertTrue(report.lights.all { it.ready })
        assertTrue("全部就绪摘要应包含整机可用: ${report.overallSummary}", report.overallSummary.contains("整机可用"))
    }

    @Test
    fun `evaluate pins abnormal items ahead of ready items and maps t050 pairing window and fixes`() {
        val report = ReadinessDiagnostics.evaluate(
            fullReadyInput().copy(
                accessibilityBound = false,
                hasWriteSecureSettings = true,
                notificationsEnabled = false,
                bluetoothConnectGranted = true,
                hasBondedPeripheral = false,
                peripheralConnected = false,
                blePaired = false,
                pairingWindowOpen = false,
                chineseOfflineTtsAvailable = false,
                asrApiKeyConfigured = false,
                localStoreHealthy = false,
                localDataError = "加密密钥失效",
                vlmModelConfigured = false,
            )
        )

        assertFalse(report.allReady)
        assertFalse(report.lights.any { it.ready })
        assertEquals(listOf("bluetooth_permission"), report.items.filter { it.ready }.map { it.id })
        assertEquals(report.items.size - 1, report.items.indexOfFirst { it.ready })

        assertEquals(QuickFixAction.SELF_HEAL_ACCESSIBILITY, report.item("accessibility")?.fixAction)
        assertEquals(QuickFixAction.OPEN_NOTIFICATION_SETTINGS, report.item("notifications")?.fixAction)
        val peripheral = report.item("peripheral_link")!!
        assertEquals(QuickFixAction.OPEN_BLUETOOTH_SETTINGS, peripheral.fixAction)
        assertTrue(peripheral.reason.contains("3 分钟配对窗口已关闭"))
        assertTrue(peripheral.reason.contains("8 秒"))
        assertEquals(QuickFixAction.OPEN_TTS_SETTINGS, report.item("offline_tts")?.fixAction)
        assertEquals(QuickFixAction.OPEN_AGENT_SETTINGS, report.item("asr_and_wake")?.fixAction)
        assertEquals(QuickFixAction.RESTORE_BACKUP_IN_SETTINGS, report.item("storage")?.fixAction)
        assertEquals(QuickFixAction.RESTORE_BACKUP_IN_SETTINGS, report.item("vlm_config")?.fixAction)

        val mixedReport = ReadinessDiagnostics.evaluate(
            fullReadyInput().copy(
                accessibilityBound = false,
                vlmModelConfigured = false,
            )
        )
        val firstReadyIndex = mixedReport.items.indexOfFirst { it.ready }
        assertEquals(2, firstReadyIndex)
        assertTrue(mixedReport.items.subList(0, firstReadyIndex).none { it.ready })
        assertTrue(mixedReport.items.subList(firstReadyIndex, mixedReport.items.size).all { it.ready })

        val openWindowReport = ReadinessDiagnostics.evaluate(
            fullReadyInput().copy(
                peripheralConnected = false,
                hasBondedPeripheral = false,
                blePaired = false,
                pairingWindowOpen = true,
                pairingWindowRemainingSec = 115,
            )
        )
        assertTrue(openWindowReport.item("peripheral_link")!!.reason.contains("115 秒"))
        assertEquals(QuickFixAction.OPEN_BLUETOOTH_SETTINGS, openWindowReport.item("peripheral_link")!!.fixAction)
    }

    @Test
    fun `main activity updates four lights live when accessibility storage and peripheral change`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = InMemorySecretStore()
        MainActivity.secretStoreFactory = { secrets }
        val ttsProbe = FakeTtsProbe(engineReady = true, chineseOffline = true)
        MainActivity.ttsProbeFactory = { _, _ -> ttsProbe }

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()

        assertEquals("待处理", activity.findViewById<TextView>(R.id.tvLightScreenBadge).text.toString())
        assertEquals("待处理", activity.findViewById<TextView>(R.id.tvLightPeripheralBadge).text.toString())
        assertEquals("待处理", activity.findViewById<TextView>(R.id.tvLightVoiceBadge).text.toString())
        assertEquals("待处理", activity.findViewById<TextView>(R.id.tvLightModelBadge).text.toString())

        // 1. 绑定无障碍后「看屏与通知」灯立即转绿
        connectAccessibilityService()
        assertEquals("已就绪", activity.findViewById<TextView>(R.id.tvLightScreenBadge).text.toString())

        // 2. 保存 ASR + VLM + HID 配置并恢复返回页面后「语音」与「大模型接口」灯转绿
        LocalAgentStore(app, secrets).saveConfig(
            AgentConfig(
                asrBaseUrl = "https://asr.example.com",
                asrApiKey = "asr-key",
                asrModel = "whisper-1",
                vlmBaseUrl = "https://vlm.example.com",
                vlmApiKey = "vlm-key",
                vlmModel = "gpt-4o-mini",
                hidToken = "hid-tok",
            )
        )
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("已就绪", activity.findViewById<TextView>(R.id.tvLightVoiceBadge).text.toString())
        assertEquals("已就绪", activity.findViewById<TextView>(R.id.tvLightModelBadge).text.toString())
        assertEquals("待处理", activity.findViewById<TextView>(R.id.tvLightPeripheralBadge).text.toString())

        // 先验证缺少 BLUETOOTH_CONNECT 时蓝牙灯保持待处理；授权后随外设状态切换转绿
        val transport = object : HidTransport {
            override fun write(line: String): String =
                if (line.startsWith("hello ")) "ok hello" else "${line.substringBefore(' ')} ok"
            override fun state(): LinkState = LinkState.CONNECTED
            override fun close() = Unit
        }
        val client = BleHidClient(transport, "hid-tok").apply { connect() }
        val connectedSnap = PeripheralStatusSnapshot(
            connected = true,
            linkSummary = "外设已连接（模式：ble_abs）",
            mode = HidMode.BLE_ABS,
            wakeWords = listOf("nihaoxiaozhi"),
            activeWakeWord = "nihaoxiaozhi",
            blePaired = true,
            pairingWindowOpen = false,
            pairingWindowRemainingSec = 0,
        )
        StandaloneAgentHost.installTestPeripheral(client = client, snapshot = connectedSnap)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("待处理", activity.findViewById<TextView>(R.id.tvLightPeripheralBadge).text.toString())

        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("已就绪", activity.findViewById<TextView>(R.id.tvLightPeripheralBadge).text.toString())
        assertTrue(activity.findViewById<TextView>(R.id.tvReadinessHeader).text.toString().contains("整机可用"))

        controller.pause().stop().destroy()
    }

    @Test
    fun `checkup quick fix buttons route to self heal, tts sample playback, and settings safely`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = InMemorySecretStore()
        MainActivity.secretStoreFactory = { secrets }
        val ttsProbe = FakeTtsProbe(engineReady = true, chineseOffline = true)
        MainActivity.ttsProbeFactory = { _, _ -> ttsProbe }

        shadowOf(app).grantPermissions(
            Manifest.permission.WRITE_SECURE_SETTINGS,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
        LocalAgentStore(app, secrets).saveConfig(
            AgentConfig(
                asrBaseUrl = "https://asr.example.com",
                asrApiKey = "asr-key",
                asrModel = "whisper-1",
                vlmBaseUrl = "https://vlm.example.com",
                vlmApiKey = "vlm-key",
                vlmModel = "gpt-4o-mini",
                hidToken = "hid-tok",
            )
        )

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()

        activity.findViewById<Button>(R.id.btnRunCheckup).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val list = activity.findViewById<LinearLayout>(R.id.llCheckupItems)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardCheckupList).visibility)
        assertTrue(list.childCount >= 4)

        // 第一项应为异常项且包含「一键恢复看屏」
        val firstRowFix = findButtonWithText(list, "一键恢复看屏")
        assertNotNull(firstRowFix)
        firstRowFix!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val enabledServices = Settings.Secure.getString(
            app.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        assertTrue(enabledServices.orEmpty().contains(AiFeiAccessibilityService::class.java.simpleName))

        // 离线中文语音就绪行提供「试播离线语音」入口
        val ttsPlayBtn = findButtonWithText(list, "试播离线语音")
        assertNotNull(ttsPlayBtn)
        ttsPlayBtn!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, ttsProbe.spokenTexts.size)
        assertTrue(activity.findViewById<TextView>(R.id.tvStatus).text.toString().contains("试播"))

        // 异常外设未配对行可点击跳转到蓝牙设置（测试环境自动兜底不闪退）
        val btBtn = findButtonWithText(list, "去蓝牙配对")
        assertNotNull(btBtn)
        btBtn!!.performClick()
        val launched = shadowOf(activity).nextStartedActivity
        assertNotNull(launched)
        assertTrue(
            launched.action == Settings.ACTION_BLUETOOTH_SETTINGS ||
                launched.action == Settings.ACTION_SETTINGS ||
                launched.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        )

        // 配置缺失跳转到设置页
        LocalAgentStore(app, secrets).saveConfig(AgentConfig())
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()
        val modelFixBtn = findButtonWithText(list, "去配置大模型")
        assertNotNull(modelFixBtn)
        modelFixBtn!!.performClick()
        val settingsIntent = shadowOf(activity).nextStartedActivity
        assertEquals(AgentSettingsActivity::class.java.name, settingsIntent.component?.className)
        assertEquals("vlm", settingsIntent.getStringExtra(AgentSettingsActivity.EXTRA_FOCUS_SECTION))

        controller.pause().stop().destroy()
    }

    @Test
    fun `starting standby or goal with missing prerequisite expands checkup and spotlights exact blocker`() {
        val secrets = InMemorySecretStore()
        MainActivity.secretStoreFactory = { secrets }
        MainActivity.ttsProbeFactory = { _, _ -> FakeTtsProbe() }

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()

        // 折叠体检清单后点击「开启独立待命」，应被无障碍缺失拦截并展开聚焦到无障碍修复项
        activity.findViewById<View>(R.id.cardCheckupList).visibility = View.GONE
        activity.findViewById<Button>(R.id.btnStandaloneStandby).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardCheckupList).visibility)
        val statusText = activity.findViewById<TextView>(R.id.tvStatus).text.toString()
        assertTrue("提示应明确指出无障碍看屏缺失：$statusText", statusText.contains("无障碍"))
        assertEquals("accessibility", activity.highlightedCheckupItemId())

        // 无障碍连通但缺少大模型配置时发起本地任务，应定位到大模型配置缺失项
        connectAccessibilityService()
        activity.findViewById<TextView>(R.id.etQuickGoal).text = "打开测试表单"
        activity.findViewById<Button>(R.id.btnRunGoal).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val modelBlocked = activity.findViewById<TextView>(R.id.tvStatus).text.toString()
        assertTrue("提示应明确指出大模型缺失：$modelBlocked", modelBlocked.contains("大模型"))
        assertEquals("vlm_config", activity.highlightedCheckupItemId())

        controller.pause().stop().destroy()
    }

    @Test
    fun `launchWithFallback recovers gracefully when primary settings activity is unavailable`() {
        val launched = mutableListOf<String>()
        val probeActivity = object : android.app.Activity() {
            override fun startActivity(intent: Intent) {
                if (intent.action == "com.android.settings.TTS_SETTINGS") {
                    throw android.content.ActivityNotFoundException("missing oem page")
                }
                launched.add(intent.action ?: "")
            }
        }
        val hint = ReadinessNavigator.launchWithFallback(
            probeActivity,
            ReadinessNavigator.buildTtsSettingsIntents("com.aifei.agent"),
            "已退回备选设置页",
        )
        assertEquals("已退回备选设置页", hint)
        assertEquals(listOf(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA), launched)
    }

    @Test
    fun `invalid asr url isolates into voice check and preserves model light readiness`() {
        val app = RuntimeEnvironment.getApplication()
        val config = AgentConfig(
            asrBaseUrl = "ftp://bad-asr.example.com",
            asrApiKey = "asr-k",
            asrModel = "whisper",
            vlmBaseUrl = "https://vlm.example.com",
            vlmApiKey = "vlm-k",
            vlmModel = "gpt-4o",
        )
        val input = ReadinessCollector.collect(
            context = app,
            serviceState = AiFeiAccessibilityService.state.value,
            peripheral = StandaloneAgentHost.peripheralState.value,
            config = config,
            localDataError = null,
            ttsProbe = FakeTtsProbe(engineReady = true, chineseOffline = true),
        )
        val report = ReadinessDiagnostics.evaluate(input)
        assertTrue(report.light(ReadinessLightId.MODEL_API).ready)
        assertTrue(report.item("vlm_config")?.ready == true)
        assertFalse(report.item("asr_and_wake")?.ready ?: true)
    }

    @Test
    fun `bonded peripheral offers reconnect fix and disconnect drops peripheral light to pending`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = InMemorySecretStore()
        MainActivity.secretStoreFactory = { secrets }
        MainActivity.ttsProbeFactory = { _, _ -> FakeTtsProbe() }
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)

        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        val bondedDevice = adapter.getRemoteDevice("AA:BB:CC:DD:EE:FF")
        shadowOf(bondedDevice).setName("AI Fei HID")
        shadowOf(adapter).setBondedDevices(setOf(bondedDevice))

        connectAccessibilityService()
        LocalAgentStore(app, secrets).saveConfig(
            AgentConfig(
                asrBaseUrl = "https://asr.example.com",
                asrApiKey = "asr-k",
                asrModel = "whisper",
                vlmBaseUrl = "https://vlm.example.com",
                vlmApiKey = "vlm-k",
                vlmModel = "gpt-4o",
                hidToken = "hid-tok",
            )
        )

        val transport = object : HidTransport {
            override fun write(line: String): String =
                if (line.startsWith("hello ")) "ok hello" else "${line.substringBefore(' ')} ok"
            override fun state(): LinkState = LinkState.CONNECTED
            override fun close() = Unit
        }
        val client = BleHidClient(transport, "hid-tok").apply { connect() }
        StandaloneAgentHost.installTestPeripheral(
            client = client,
            snapshot = PeripheralStatusSnapshot(
                connected = true,
                linkSummary = "外设已连接（模式：ble_abs）",
                blePaired = true,
                activeWakeWord = "nihaoxiaozhi",
                wakeWords = listOf("nihaoxiaozhi"),
            ),
        )

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        assertEquals("已就绪", activity.findViewById<TextView>(R.id.tvLightPeripheralBadge).text.toString())

        // 外设断连但已存在蓝牙绑定时，状态灯应回落为待处理并提供「立即重连外设」按钮
        StandaloneAgentHost.resetForTest()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("待处理", activity.findViewById<TextView>(R.id.tvLightPeripheralBadge).text.toString())
        val statusView = activity.findViewById<TextView>(R.id.tvStatus)
        assertEquals("未待命", statusView.text.toString())

        val startGate = java.util.concurrent.CountDownLatch(1)
        val finished = java.util.concurrent.CountDownLatch(1)
        var capturedToken: String? = null
        MainActivity.peripheralReconnectRunner = { _, token ->
            capturedToken = token
            assertTrue(startGate.await(2, java.util.concurrent.TimeUnit.SECONDS))
            finished.countDown()
            PeripheralStatusSnapshot(
                connected = false,
                lastError = "模拟重连超时：未发现外设",
                linkSummary = "外设未连接",
            )
        }

        val reconnectBtn = findButtonWithText(activity.findViewById(R.id.llCheckupItems), "立即重连外设")
        assertNotNull(reconnectBtn)
        reconnectBtn!!.performClick()
        assertEquals("正在连接外设并核对配对状态…", statusView.text.toString())

        startGate.countDown()
        assertTrue(finished.await(2, java.util.concurrent.TimeUnit.SECONDS))
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2)
        while (statusView.text.toString() == "正在连接外设并核对配对状态…" && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertEquals("hid-tok", capturedToken)
        assertEquals("模拟重连超时：未发现外设", statusView.text.toString())
        controller.pause().stop().destroy()
    }

    @Config(sdk = [33])
    @Test
    fun `sdk 33 notification quick fix handles permanent denial fallback and open settings`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = InMemorySecretStore()
        MainActivity.secretStoreFactory = { secrets }
        MainActivity.ttsProbeFactory = { _, _ -> FakeTtsProbe() }

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()

        assertEquals("待处理", activity.findViewById<TextView>(R.id.tvLightScreenBadge).text.toString())
        val list = activity.findViewById<LinearLayout>(R.id.llCheckupItems)
        val allowBtn = findButtonWithText(list, "允许通知权限")
        assertNotNull(allowBtn)

        // 首次拒绝（rationale=true）：留在当前页解释原因，不直接跳转系统设置
        allowBtn!!.performClick()
        val firstPermIntent = shadowOf(activity).nextStartedActivityForResult
        assertNotNull(firstPermIntent)
        shadowOf(activity).clearNextStartedActivities()
        val firstReq = shadowOf(activity).lastRequestedPermission
        assertNotNull(firstReq)
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), firstReq.requestedPermissions.toList())
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, true)
        shadowOf(activity).receiveResult(
            firstPermIntent.intent,
            android.app.Activity.RESULT_OK,
            Intent()
                .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS", intArrayOf(PackageManager.PERMISSION_DENIED)),
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(null, shadowOf(activity).nextStartedActivity)

        // 永久拒绝（rationale=false）：自动兜底打开应用通知设置
        findButtonWithText(list, "允许通知权限")!!.performClick()
        val secondPermIntent = shadowOf(activity).nextStartedActivityForResult
        assertNotNull(secondPermIntent)
        shadowOf(activity).clearNextStartedActivities()
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, false)
        shadowOf(activity).receiveResult(
            secondPermIntent.intent,
            android.app.Activity.RESULT_OK,
            Intent()
                .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS", intArrayOf(PackageManager.PERMISSION_DENIED)),
        )
        shadowOf(Looper.getMainLooper()).idle()
        val notifSettings = shadowOf(activity).nextStartedActivity
        assertNotNull(notifSettings)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, notifSettings.action)

        // 已获运行时权限但系统通知总开关关闭：按钮切换为「打开通知设置」并打开通知设置
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(nm).setNotificationsEnabled(false)
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()

        val openNotifBtn = findButtonWithText(list, "打开通知设置")
        assertNotNull(openNotifBtn)
        openNotifBtn!!.performClick()
        val openSettingsIntent = shadowOf(activity).nextStartedActivity
        assertNotNull(openSettingsIntent)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, openSettingsIntent.action)

        controller.pause().stop().destroy()
    }

    @Test
    fun `bluetooth permission quick fix requests permission and opens app details on permanent denial`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = InMemorySecretStore()
        MainActivity.secretStoreFactory = { secrets }
        MainActivity.ttsProbeFactory = { _, _ -> FakeTtsProbe() }

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()

        val list = activity.findViewById<LinearLayout>(R.id.llCheckupItems)
        val grantBtBtn = findButtonWithText(list, "授予蓝牙权限")
        assertNotNull(grantBtBtn)
        grantBtBtn!!.performClick()

        val req = shadowOf(activity).lastRequestedPermission
        assertNotNull(req)
        assertEquals(listOf(Manifest.permission.BLUETOOTH_CONNECT), req.requestedPermissions.toList())
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT, false)
        activity.onRequestPermissionsResult(
            req.requestCode,
            req.requestedPermissions,
            intArrayOf(PackageManager.PERMISSION_DENIED),
        )
        shadowOf(Looper.getMainLooper()).idle()

        val launched = shadowOf(activity).nextStartedActivity
        assertNotNull(launched)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, launched.action)
        controller.pause().stop().destroy()
    }

    @Test
    fun `self heal retry exhaustion and permission revocation open settings and resume clears resolved highlight`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = InMemorySecretStore()
        MainActivity.secretStoreFactory = { secrets }
        MainActivity.ttsProbeFactory = { _, _ -> FakeTtsProbe() }
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()

        // 触发拦截使「无障碍」高亮，随后模拟用户在系统设置启用后回到首页应自动清除陈旧高亮与阻断提示
        activity.findViewById<Button>(R.id.btnStandaloneStandby).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("accessibility", activity.highlightedCheckupItemId())

        connectAccessibilityService()
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(null, activity.highlightedCheckupItemId())
        assertFalse(activity.findViewById<TextView>(R.id.tvStatus).text.toString().contains("受阻"))

        // 断开无障碍并将自愈重试次数置达上限：点击「一键恢复看屏」应直达系统无障碍设置
        service?.destroy()
        service = null
        val prefs = activity.getSharedPreferences("screen_receiver", Context.MODE_PRIVATE)
        prefs.edit().putInt("self_heal_attempts", 5).putLong("self_heal_last_ms", SystemClock.elapsedRealtime()).apply()
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()

        val list = activity.findViewById<LinearLayout>(R.id.llCheckupItems)
        findButtonWithText(list, "一键恢复看屏")!!.performClick()
        val limitIntent = shadowOf(activity).nextStartedActivity
        assertNotNull(limitIntent)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, limitIntent.action)

        // 重置计数但重绑遭系统 SecurityException 拒绝：应友好引导到无障碍设置且不崩溃
        prefs.edit().putInt("self_heal_attempts", 0).putLong("self_heal_last_ms", 0L).apply()
        MainActivity.accessibilityRebindRunner = { _, _ -> throw SecurityException("denied by test") }
        findButtonWithText(list, "一键恢复看屏")!!.performClick()
        val secIntent = shadowOf(activity).nextStartedActivity
        assertNotNull(secIntent)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, secIntent.action)
        assertTrue(activity.findViewById<TextView>(R.id.tvStatus).text.toString().contains("无障碍"))
        controller.pause().stop().destroy()
    }

    @Test
    fun `agent settings focuses requested target input when opened with extra`() {
        val app = RuntimeEnvironment.getApplication()
        val vlmIntent = Intent(app, AgentSettingsActivity::class.java).putExtra(
            AgentSettingsActivity.EXTRA_FOCUS_SECTION,
            ReadinessDiagnostics.SECTION_VLM,
        )
        val vlmController = Robolectric.buildActivity(AgentSettingsActivity::class.java, vlmIntent).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(vlmController.get().findViewById<EditText>(R.id.etVlmBase).isFocused)
        vlmController.pause().stop().destroy()

        val btIntent = Intent(app, AgentSettingsActivity::class.java).putExtra(
            AgentSettingsActivity.EXTRA_FOCUS_SECTION,
            ReadinessDiagnostics.SECTION_PERIPHERAL,
        )
        val btController = Robolectric.buildActivity(AgentSettingsActivity::class.java, btIntent).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(btController.get().findViewById<EditText>(R.id.etHidToken).isFocused)
        btController.pause().stop().destroy()
    }

    @Test
    fun `offline tts shutdown resets readiness and destroy ignores late callbacks without recreating probe`() {
        val app = RuntimeEnvironment.getApplication()
        var initNotifications = 0
        val engine = OfflineTtsEngine(app) { initNotifications++ }
        assertFalse(engine.isReady())
        val rawTts = ReflectionHelpers.getField<TextToSpeech>(engine, "tts")
        shadowOf(rawTts).onInitListener?.onInit(TextToSpeech.SUCCESS)
        assertTrue(engine.isReady())
        assertEquals(1, initNotifications)

        engine.shutdown()
        assertFalse(engine.isReady())
        shadowOf(rawTts).onInitListener?.onInit(TextToSpeech.SUCCESS)
        assertFalse(engine.isReady())
        assertEquals(1, initNotifications)

        // 销毁 MainActivity 时释放探测器；随后到达的延迟回调既不抛异常也不重建探测实例
        val secrets = InMemorySecretStore()
        MainActivity.secretStoreFactory = { secrets }
        var createdProbes = 0
        var shutdownCount = 0
        var pendingOnError: ((String) -> Unit)? = null
        var pendingReadyCb: (() -> Unit)? = null
        MainActivity.ttsProbeFactory = { _, onReady ->
            createdProbes++
            pendingReadyCb = onReady
            object : TtsHealthProbe {
                override fun isEngineReady(): Boolean = true
                override fun isChineseOfflineAvailable(): Boolean = true
                override fun speakTestPhrase(text: String, onDone: () -> Unit, onError: (String) -> Unit) {
                    pendingOnError = onError
                }
                override fun shutdown() {
                    shutdownCount++
                }
            }
        }

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        val ttsPlayBtn = findButtonWithText(activity.findViewById(R.id.llCheckupItems), "试播离线语音")
        assertNotNull(ttsPlayBtn)
        ttsPlayBtn!!.performClick()

        controller.pause().stop().destroy()
        assertEquals(1, shutdownCount)
        assertEquals(1, createdProbes)

        pendingOnError?.invoke("延迟失败回调")
        pendingReadyCb?.invoke()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, createdProbes)
    }

    @Test
    fun `android tts probe forwards speak callbacks on main thread and suppresses late callbacks after shutdown`() {
        val app = RuntimeEnvironment.getApplication()
        ShadowTextToSpeech.addVoice(
            Voice(
                "cmn-cn-x-ssa-local",
                java.util.Locale.CHINA,
                Voice.QUALITY_NORMAL,
                Voice.LATENCY_NORMAL,
                false,
                emptySet(),
            )
        )
        var readyChangedCount = 0
        val probe = AndroidTtsHealthProbe(app) { readyChangedCount++ }
        val engine = ReflectionHelpers.getField<OfflineTtsEngine>(probe, "engine")
        val rawTts = ReflectionHelpers.getField<TextToSpeech>(engine, "tts")

        shadowOf(rawTts).onInitListener?.onInit(TextToSpeech.SUCCESS)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(probe.isEngineReady())
        assertTrue(probe.isChineseOfflineAvailable())
        assertEquals(1, readyChangedCount)

        var doneCount = 0
        val errors = mutableListOf<String>()
        probe.speakTestPhrase(
            text = "试播正文",
            onDone = { doneCount++ },
            onError = { errors.add(it) },
        )
        @Suppress("UNCHECKED_CAST")
        val callbacks = ReflectionHelpers.getField<java.util.concurrent.ConcurrentHashMap<String, Any>>(
            engine,
            "callbacks",
        )
        val utteranceId = callbacks.keys.single()
        shadowOf(rawTts).utteranceProgressListener?.onDone(utteranceId)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, doneCount)
        assertTrue(errors.isEmpty())

        var lateDone = 0
        val lateErrors = mutableListOf<String>()
        probe.speakTestPhrase(
            text = "关闭前挂起试播",
            onDone = { lateDone++ },
            onError = { lateErrors.add(it) },
        )
        probe.shutdown()
        shadowOf(rawTts).onInitListener?.onInit(TextToSpeech.SUCCESS)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(probe.isEngineReady())
        assertEquals(0, lateDone)
        assertTrue(lateErrors.isEmpty())
        assertEquals(1, readyChangedCount)
    }

    private fun findButtonWithText(container: ViewGroup, label: String): Button? {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child is Button && child.text?.toString() == label) return child
            if (child is ViewGroup) {
                findButtonWithText(child, label)?.let { return it }
            }
        }
        return null
    }
}
