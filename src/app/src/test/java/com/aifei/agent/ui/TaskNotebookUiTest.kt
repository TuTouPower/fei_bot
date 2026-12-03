package com.aifei.agent.ui

import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.aifei.agent.R
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.InMemorySecretStore
import com.aifei.agent.agent.LocalAgentStore
import com.aifei.agent.agent.RunResult
import com.aifei.agent.agent.StandaloneAgentHost
import com.aifei.agent.agent.TaskRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class TaskNotebookUiTest {
    private class DummyProbe : TtsHealthProbe {
        override fun isEngineReady(): Boolean = true
        override fun isChineseOfflineAvailable(): Boolean = true
        override fun speakTestPhrase(text: String, onDone: () -> Unit, onError: (String) -> Unit) = Unit
        override fun shutdown() = Unit
    }

    @Before
    fun setUp() {
        StandaloneAgentHost.resetForTest()
    }

    @After
    fun tearDown() {
        MainActivity.secretStoreFactory = null
        MainActivity.ttsProbeFactory = null
    }

    @Test
    fun `main activity displays latest task summary and notebook entries and copies to clipboard`() {
        val app = RuntimeEnvironment.getApplication()
        val secrets = InMemorySecretStore()
        MainActivity.secretStoreFactory = { secrets }
        MainActivity.ttsProbeFactory = { _, _ -> DummyProbe() }

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()

        // 无历史任务时卡片隐藏
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cardLatestTask).visibility)

        // 写入带汇总与小账本摘录的记录并恢复至前台，验证卡片展示与剪贴板复制
        val store = LocalAgentStore(app, secrets)
        store.append(
            TaskRecord(
                id = "rec-1",
                goal = "对比三家咖啡价格",
                status = "finished",
                reply = "A 店冰美式 12 元最低",
                steps = 3,
                createdAtMs = 10_000L,
                notes = listOf("A店 冰美式 12元", "B店 冰美式 15元", "C店 冰美式 18元"),
                noteProgress = "3/3",
            ),
            nowMs = 10_000L,
        )

        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cardLatestTask).visibility)
        val meta = activity.findViewById<TextView>(R.id.tvLatestTaskMeta).text.toString()
        val reply = activity.findViewById<TextView>(R.id.tvLatestTaskReply).text.toString()
        val notes = activity.findViewById<TextView>(R.id.tvLatestTaskNotes).text.toString()
        assertTrue(meta.contains("对比三家咖啡价格"))
        assertTrue(meta.contains("3/3"))
        assertTrue(reply.contains("A 店冰美式 12 元最低"))
        assertTrue(notes.contains("1. A店 冰美式 12元"))
        assertTrue(notes.contains("2. B店 冰美式 15元"))
        assertTrue(notes.contains("3. C店 冰美式 18元"))

        activity.findViewById<Button>(R.id.btnCopyLatestTask).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        assertNotNull(copied)
        assertTrue(copied!!.contains("A 店冰美式 12 元最低"))
        assertTrue(copied.contains("1. A店 冰美式 12元"))
        assertTrue(activity.findViewById<TextView>(R.id.tvStatus).text.toString().contains("已复制"))

        // 追加一条无摘录的提问暂停记录后回到首页，展示应同步切换至最新记录与友好空白兜底
        store.append(
            TaskRecord(
                id = "rec-2",
                goal = "确认支付金额",
                status = "ask_user",
                reply = "请确认是否支付 38 元？",
                steps = 2,
                createdAtMs = 20_000L,
            ),
            nowMs = 20_000L,
        )
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()

        val latestMeta = activity.findViewById<TextView>(R.id.tvLatestTaskMeta).text.toString()
        val latestReply = activity.findViewById<TextView>(R.id.tvLatestTaskReply).text.toString()
        val latestNotes = activity.findViewById<TextView>(R.id.tvLatestTaskNotes).text.toString()
        assertTrue(latestMeta.contains("确认支付金额"))
        assertTrue(latestMeta.contains("待确认"))
        assertTrue(latestReply.contains("请确认是否支付 38 元？"))
        assertTrue(latestNotes.contains("本次任务无摘录条目"))

        // 不经过 onResume：通过 StandaloneAgentHost.runManagedGoal 完结并触发 recordVersion 时，前台卡片应实时刷新
        store.saveConfig(
            AgentConfig(
                vlmBaseUrl = "https://vlm.example.com",
                vlmApiKey = "vlm-k",
                vlmModel = "gpt-4o",
            )
        )
        StandaloneAgentHost.runManagedGoal(
            appContext = app,
            goal = "核对今日外卖与打车明细",
            store = store,
            onStatus = {},
            notifyVoiceFollowUp = false,
            runner = { _, goalText, targetStore, _, _, _, _ ->
                targetStore.append(
                    TaskRecord(
                        id = "rec-3",
                        goal = goalText,
                        status = "finished",
                        reply = "今日共花费 55 元",
                        steps = 2,
                        createdAtMs = 30_000L,
                        notes = listOf("外卖 35 元", "打车 20 元"),
                        noteProgress = "2/2",
                    ),
                    nowMs = 30_000L,
                )
                RunResult(
                    status = "finished",
                    stepsExecuted = 2,
                    reply = "今日共花费 55 元",
                    notes = listOf("外卖 35 元", "打车 20 元"),
                    noteProgress = "2/2",
                )
            },
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(activity.findViewById<TextView>(R.id.tvLatestTaskMeta).text.toString().contains("核对今日外卖与打车明细"))
        assertTrue(activity.findViewById<TextView>(R.id.tvLatestTaskReply).text.toString().contains("今日共花费 55 元"))
        assertTrue(activity.findViewById<TextView>(R.id.tvLatestTaskNotes).text.toString().contains("1. 外卖 35 元"))

        controller.pause().stop().destroy()
    }
}
