package com.aifei.agent.ui

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import com.aifei.agent.R
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.AgentStopHub
import com.aifei.agent.agent.LocalAgentStore
import com.aifei.agent.agent.PeripheralStatusSnapshot
import com.aifei.agent.agent.SecretStore
import com.aifei.agent.agent.StandaloneAgentHost
import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.HidMode
import com.aifei.agent.bridge.HidTransport
import com.aifei.agent.bridge.LinkState
import com.aifei.agent.service.AiFeiAccessibilityService
import com.aifei.agent.service.HardStopReceiver
import com.aifei.agent.service.SharingNotification
import com.aifei.agent.service.StandbyMode
import com.aifei.agent.service.StopSharingReceiver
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
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class StandaloneStandbyUiTest {
    private var service: ServiceController<AiFeiAccessibilityService>? = null

    private class InMemorySecrets : SecretStore {
        val values = ConcurrentHashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) { values[key] = value }
    }

    private class StubTransport(
        private val onReset: () -> Unit = {},
    ) : HidTransport {
        val writes = CopyOnWriteArrayList<String>()
        override fun write(line: String): String {
            writes.add(line)
            if (line.startsWith("hello ")) return "ok hello"
            val id = line.substringBefore(' ')
            if (line.endsWith(" reset")) onReset()
            return "$id ok"
        }

        override fun writeEmergency(line: String): String = write(line)
        override fun state(): LinkState = LinkState.CONNECTED
        override fun close() = Unit
    }

    @Before
    fun setUp() {
        StandaloneAgentHost.resetForTest()
    }

    @After
    fun tearDown() {
        MainActivity.secretStoreFactory = null
        AgentSettingsActivity.secretStoreFactory = null
        AiFeiAccessibilityService.instance?.stopSharing()
        service?.destroy()
        StandaloneAgentHost.resetForTest()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun connectService() {
        val controller = Robolectric.buildService(AiFeiAccessibilityService::class.java).create()
        service = controller
        ReflectionHelpers.callInstanceMethod<Void>(controller.get(), "onServiceConnected")
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `standalone standby works without mac pairing or wifi and builds notification with stop and hard-stop actions`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = InMemorySecrets()
        MainActivity.secretStoreFactory = { secrets }

        // 清除 Mac 配对并关闭活跃 Wi-Fi 网络
        app.getSharedPreferences("screen_receiver", Context.MODE_PRIVATE).edit().clear().commit()
        val cm = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(cm).setDefaultNetworkActive(false)
        LocalAgentStore(app, secrets).saveConfig(
            AgentConfig(
                vlmBaseUrl = "https://vlm.example.com",
                vlmApiKey = "test-key",
                vlmModel = "vlm-1",
            )
        )
        connectService()

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val standbyButton = controller.get().findViewById<Button>(R.id.btnStandaloneStandby)
        assertTrue("本地配置就绪时无需电脑配对和 Wi-Fi 即可开启独立待命", standbyButton.isEnabled)

        standbyButton.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val state = AiFeiAccessibilityService.state.value
        assertTrue(state.sharing)
        assertEquals(StandbyMode.STANDALONE, state.standbyMode)
        assertEquals(0L, state.onDemandCaptures)

        // 验证前台通知包含「暂停/停止待命」与「急停释放」两个一键入口
        val notification = SharingNotification(app).build(standalone = true)
        val actionTitles = notification.actions.map { it.title.toString() }
        assertEquals(listOf("暂停/停止待命", "急停释放"), actionTitles)

        // 通知栏一键停止待命
        StopSharingReceiver().onReceive(app, Intent())
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(AiFeiAccessibilityService.state.value.sharing)
        assertEquals(StandbyMode.NONE, AiFeiAccessibilityService.state.value.standbyMode)
        controller.pause().stop().destroy()
    }

    @Test
    fun `physical wake enters standalone standby without mac pairing and yields screen`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = InMemorySecrets()
        MainActivity.secretStoreFactory = { secrets }

        app.getSharedPreferences("screen_receiver", Context.MODE_PRIVATE).edit().clear().commit()
        LocalAgentStore(app, secrets).saveConfig(
            AgentConfig(
                vlmBaseUrl = "https://vlm.example.com",
                vlmApiKey = "test-key",
                vlmModel = "vlm-1",
            )
        )
        connectService()

        val wakeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("aifei://wake"))
        val controller = Robolectric.buildActivity(MainActivity::class.java, wakeIntent).setup()
        shadowOf(Looper.getMainLooper()).idle()

        val state = AiFeiAccessibilityService.state.value
        assertTrue(state.sharing)
        assertEquals(StandbyMode.STANDALONE, state.standbyMode)
        assertEquals(0L, state.onDemandCaptures)
        assertTrue("唤醒进入独立待命后应退回后台交还屏幕", controller.get().isFinishing)
        controller.pause().stop().destroy()
    }

    @Test
    fun `notification hard stop receiver cancels in-flight callback and releases real host peripheral`() {
        val resetLatch = CountDownLatch(1)
        val transport = StubTransport(onReset = { resetLatch.countDown() })
        val client = BleHidClient(transport, "tok").apply { connect() }
        StandaloneAgentHost.installTestPeripheral(client)
        StandaloneAgentHost.ensureInitialized()

        var inFlightCancelled = false
        AgentStopHub.controller().register { inFlightCancelled = true }

        HardStopReceiver().onReceive(RuntimeEnvironment.getApplication(), Intent())

        assertTrue("通知栏急停必须取消在途请求", inFlightCancelled)
        assertTrue(AgentStopHub.controller().isStopped())
        assertTrue("通知栏急停必须下发外设 reset 释放", resetLatch.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun `settings activity syncs peripheral status, dispatches wake_set and triggers real hard stop`() {
        val secrets = InMemorySecrets()
        AgentSettingsActivity.secretStoreFactory = { secrets }
        val resetLatch = CountDownLatch(1)
        val transport = StubTransport(onReset = { resetLatch.countDown() })
        val client = BleHidClient(transport, "tok").apply { connect() }
        StandaloneAgentHost.installTestPeripheral(
            client = client,
            snapshot = PeripheralStatusSnapshot(
                connected = true,
                linkSummary = "外设已连接（模式：ble_abs）",
                mode = HidMode.BLE_ABS,
                wakeWords = listOf("nihaoxiaozhi", "sophia", "xiaoyutongxue"),
                activeWakeWord = "nihaoxiaozhi",
            ),
        )

        val controller = Robolectric.buildActivity(AgentSettingsActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()

        // 验证外设连接态与板载唤醒词清单真实同步到设置页
        val statusText = activity.findViewById<TextView>(R.id.tvPeripheralStatus).text.toString()
        assertTrue("应显示外设连接模式: $statusText", statusText.contains("ble_abs"))
        assertTrue("应显示当前唤醒词: $statusText", statusText.contains("nihaoxiaozhi"))

        // 保存加密配置与外设口令
        activity.findViewById<EditText>(R.id.etVlmBase).setText("https://vlm.example.com")
        activity.findViewById<EditText>(R.id.etVlmKey).setText("vlm-secret")
        activity.findViewById<EditText>(R.id.etVlmModel).setText("vlm-1")
        activity.findViewById<EditText>(R.id.etHidToken).setText("hid-secret-123")
        activity.findViewById<Button>(R.id.btnSaveConfig).performClick()
        assertEquals("hid-secret-123", secrets.values["hid_token"])

        // 选择新唤醒词并点击切换，验证真实下发 wake_set、落盘并同步刷新 UI
        val spinner = activity.findViewById<Spinner>(R.id.spinnerWakeWord)
        spinner.setSelection(1) // "sophia"
        activity.findViewById<Button>(R.id.btnApplyWakeWord).performClick()
        val store = LocalAgentStore(RuntimeEnvironment.getApplication(), secrets)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (
            (store.loadConfig().wakeWord != "sophia" ||
                !activity.findViewById<TextView>(R.id.tvPeripheralStatus).text.toString().contains("sophia")) &&
            System.nanoTime() < deadline
        ) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("切换唤醒词必须向已连接外设下发 wake_set", transport.writes.any { it.endsWith(" wake_set sophia") })
        assertEquals("sophia", store.loadConfig().wakeWord)
        assertTrue(
            "设置页状态文本应同步更新为新唤醒词",
            activity.findViewById<TextView>(R.id.tvPeripheralStatus).text.toString().contains("sophia")
        )

        // 点击设置页急停按钮：经由生产 StandaloneAgentHost 取消在途请求并下发 reset
        var cancelled = false
        AgentStopHub.controller().register { cancelled = true }
        activity.findViewById<Button>(R.id.btnHardStop).performClick()
        assertTrue("设置页急停必须取消在途回调", cancelled)
        assertTrue(AgentStopHub.controller().isStopped())
        assertTrue("设置页急停必须异步下发外设 reset", resetLatch.await(2, TimeUnit.SECONDS))

        // 外设断开时点击切换唤醒词给出可读失败提示
        StandaloneAgentHost.disconnectPeripheral()
        shadowOf(Looper.getMainLooper()).idle()
        activity.findViewById<Button>(R.id.btnApplyWakeWord).performClick()
        val errDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!activity.findViewById<TextView>(R.id.tvConfigStatus).text.toString().contains("失败") &&
            System.nanoTime() < errDeadline
        ) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(activity.findViewById<TextView>(R.id.tvConfigStatus).text.toString().contains("失败"))
        controller.pause().stop().destroy()
    }
}
