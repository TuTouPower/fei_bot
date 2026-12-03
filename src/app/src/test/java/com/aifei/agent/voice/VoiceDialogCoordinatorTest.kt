package com.aifei.agent.voice

import com.aifei.agent.agent.Actuator
import com.aifei.agent.agent.AgentAction
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.AgentFrame
import com.aifei.agent.agent.AgentPackages
import com.aifei.agent.agent.AgentRunConfig
import com.aifei.agent.agent.AgentScopeMode
import com.aifei.agent.agent.Decider
import com.aifei.agent.agent.Decision
import com.aifei.agent.agent.ExecutionResult
import com.aifei.agent.agent.FeedbackCategory
import com.aifei.agent.agent.FrameSource
import com.aifei.agent.agent.HardStopController
import com.aifei.agent.agent.LocalAgentRuntime
import com.aifei.agent.agent.ObservationView
import com.aifei.agent.agent.RunResult
import com.aifei.agent.agent.UiObserver
import com.aifei.agent.agent.UiSnapshot
import com.aifei.agent.agent.isLaunchTargetAllowed
import com.aifei.agent.bridge.BleVoiceGatt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class VoiceDialogCoordinatorTest {

    private class FakeTts(private val notifyCancelOnStop: Boolean = false) : TtsEngine {
        var available = true
        val spoken = CopyOnWriteArrayList<String>()
        private var done: (() -> Unit)? = null
        private var error: ((String) -> Unit)? = null
        var stoppedCount = 0

        override fun speak(text: String, onDone: () -> Unit, onError: (String) -> Unit) {
            spoken += text
            done = onDone
            error = onError
        }

        override fun stop() {
            stoppedCount++
            val prevErr = error
            done = null
            error = null
            if (notifyCancelOnStop) prevErr?.invoke("播报已取消")
        }

        override fun chineseOfflineAvailable(): Boolean = available

        fun finishLast() {
            val cb = done
            done = null
            error = null
            cb?.invoke()
        }
    }

    private class FakeVoiceControl(var allowListen: Boolean = true) : PeripheralVoiceControl {
        val events = CopyOnWriteArrayList<String>()
        override fun setMuted(muted: Boolean): Boolean {
            events += if (muted) "mute" else "unmute"
            return true
        }

        override fun openFollowUpListen(): Boolean {
            events += if (allowListen) "listen" else "listen_denied"
            return allowListen
        }
    }

    private class ManualScheduler {
        data class Entry(val delayMs: Long, val task: () -> Unit, var cancelled: Boolean = false)
        val entries = mutableListOf<Entry>()

        fun schedule(delayMs: Long, block: () -> Unit): () -> Unit {
            val entry = Entry(delayMs, block)
            entries += entry
            return { entry.cancelled = true }
        }

        fun runAll() {
            val snapshot = entries.toList()
            entries.clear()
            snapshot.filter { !it.cancelled }.forEach { it.task() }
        }
    }

    private fun buildPacket(flags: Int, seq: Int, payload: ByteArray = ByteArray(0)): ByteArray {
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

    private fun simpleFrames(): FrameSource = object : FrameSource {
        var seq = 1L
        override fun latest(): AgentFrame = AgentFrame(seq, "b64", "d$seq", seq)
        override fun waitNewerThan(seq: Long, timeoutMs: Long): AgentFrame {
            this.seq = seq + 1
            return AgentFrame(this.seq, "b64", "d${this.seq}", this.seq)
        }
    }

    @Test
    fun `daily mode executes regular third-party apps while pausing on risk, and dev-test blocks third-party apps before action dispatch`() {
        val defaults = AgentConfig()
        assertEquals(AgentScopeMode.DAILY, defaults.scopeMode)
        assertFalse(defaults.announceSteps)
        assertTrue(isLaunchTargetAllowed("com.tencent.mm", AgentScopeMode.DAILY))
        assertFalse(isLaunchTargetAllowed("https://evil.example.com", AgentScopeMode.DAILY))
        assertFalse(isLaunchTargetAllowed("com.tencent.mm", AgentScopeMode.DEV_TEST))

        // 1) 日常模式：前台为常规第三方应用时经真实 LocalAgentRuntime 正常规划并执行动作
        val dailyActions = mutableListOf<AgentAction>()
        val dailyDecisions = ArrayDeque(
            listOf(
                Decision(action = AgentAction.Tap(300, 400), thought = "点击聊天项"),
                Decision(action = AgentAction.Finish, reply = "日常任务完成"),
            )
        )
        val dailyRuntime = LocalAgentRuntime(
            config = AgentRunConfig(maxSteps = 4, stuckThreshold = 2),
            frames = simpleFrames(),
            observer = object : UiObserver {
                override fun snapshot(): UiSnapshot = UiSnapshot(
                    foregroundPackage = "com.tencent.mm",
                    allowedPackage = AgentPackages.isPackageAllowed("com.tencent.mm", AgentScopeMode.DAILY),
                )
                override fun elements(): List<String> = emptyList()
            },
            decider = object : Decider {
                override fun decide(goal: String, frame: AgentFrame, observation: ObservationView, memory: List<String>, step: Int): Decision =
                    dailyDecisions.removeFirst().copy(frameSeq = frame.seq)
            },
            actuator = object : Actuator {
                override fun execute(action: AgentAction): ExecutionResult {
                    dailyActions += action
                    return ExecutionResult(true)
                }
                override fun releaseAll() = Unit
            },
            feedback = object : com.aifei.agent.agent.AgentFeedback { override fun notify(message: String) = Unit },
            stop = HardStopController(),
        )
        val dailyOk = dailyRuntime.run("查看消息")
        assertEquals(LocalAgentRuntime.STATUS_FINISHED, dailyOk.status)
        assertEquals(listOf<AgentAction>(AgentAction.Tap(300, 400)), dailyActions)

        // 2) 日常模式遇到锁屏、防截屏、密码框、高风险词仍立即暂停且零动作下发
        val riskCases = listOf(
            UiSnapshot("com.tencent.mm", locked = true, allowedPackage = true) to AgentAction.Tap(100, 100),
            UiSnapshot("com.tencent.mm", secureFrame = true, allowedPackage = true) to AgentAction.Tap(100, 100),
            UiSnapshot("com.tencent.mm", passwordField = true, allowedPackage = true) to AgentAction.Tap(100, 100),
            UiSnapshot("com.tencent.mm", allowedPackage = true) to AgentAction.Type("确认转账100元"),
        )
        for ((snap, action) in riskCases) {
            val emitted = mutableListOf<AgentAction>()
            val prompts = mutableListOf<String>()
            val res = LocalAgentRuntime(
                config = AgentRunConfig(maxSteps = 2, stuckThreshold = 2),
                frames = simpleFrames(),
                observer = object : UiObserver {
                    override fun snapshot(): UiSnapshot = snap
                    override fun elements(): List<String> = emptyList()
                },
                decider = object : Decider {
                    override fun decide(goal: String, frame: AgentFrame, observation: ObservationView, memory: List<String>, step: Int): Decision =
                        Decision(action = action, frameSeq = frame.seq)
                },
                actuator = object : Actuator {
                    override fun execute(action: AgentAction): ExecutionResult {
                        emitted += action
                        return ExecutionResult(true)
                    }
                    override fun releaseAll() = Unit
                },
                feedback = object : com.aifei.agent.agent.AgentFeedback { override fun notify(message: String) { prompts += message } },
                stop = HardStopController(),
            ).run("高风险校验")
            assertEquals(LocalAgentRuntime.STATUS_BLOCKED_RISK, res.status)
            assertTrue("高风险不得下发任何动作", emitted.isEmpty())
            assertTrue("高风险必须提示本人接管", prompts.any { it.contains("请本人操作") })
        }

        // 3) 开发测试模式：前台切入第三方应用在动作下发前即被拦截（零动作下发）
        val devEmitted = mutableListOf<AgentAction>()
        val devBlocked = LocalAgentRuntime(
            config = AgentRunConfig(maxSteps = 2, stuckThreshold = 2),
            frames = simpleFrames(),
            observer = object : UiObserver {
                override fun snapshot(): UiSnapshot = UiSnapshot(
                    foregroundPackage = "com.tencent.mm",
                    allowedPackage = AgentPackages.isPackageAllowed("com.tencent.mm", AgentScopeMode.DEV_TEST),
                )
                override fun elements(): List<String> = emptyList()
            },
            decider = object : Decider {
                override fun decide(goal: String, frame: AgentFrame, observation: ObservationView, memory: List<String>, step: Int): Decision =
                    Decision(action = AgentAction.Tap(500, 500), frameSeq = frame.seq)
            },
            actuator = object : Actuator {
                override fun execute(action: AgentAction): ExecutionResult {
                    devEmitted += action
                    return ExecutionResult(true)
                }
                override fun releaseAll() = Unit
            },
            feedback = object : com.aifei.agent.agent.AgentFeedback { override fun notify(message: String) = Unit },
            stop = HardStopController(),
        ).run("开发模式拦截验证")
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_RISK, devBlocked.status)
        assertTrue("开发测试模式不得向第三方应用下发动作", devEmitted.isEmpty())
    }

    @Test
    fun `step progress stays muted by default, speaks when enabled, and finish, blocked, risk and ask always speak with mute guard`() {
        val tts = FakeTts(notifyCancelOnStop = true)
        val voiceControl = FakeVoiceControl()
        val scheduler = ManualScheduler()
        val feedbackErrors = mutableListOf<String>()
        val speech = SpeechCoordinator(
            engine = tts,
            mute = voiceControl,
            feedback = object : VoiceFeedback { override fun notify(message: String) { feedbackErrors += message } },
            tailGuardMs = SpeechCoordinator.DEFAULT_TAIL_GUARD_MS,
            scheduleAfter = scheduler::schedule,
        )
        var announceSteps = false
        val feedback = FilteredVoiceFeedback(
            announceSteps = { announceSteps },
            speech = speech,
            onUiMessage = {},
            speakAskUser = false,
        )

        fun runTwoStepTask(execOk: Boolean = true, provideFrames: Boolean = true): RunResult {
            val frames = object : FrameSource {
                var seq = 1L
                override fun latest(): AgentFrame? = if (provideFrames) AgentFrame(seq, "b64", "d$seq", seq) else null
                override fun waitNewerThan(seq: Long, timeoutMs: Long): AgentFrame {
                    this.seq = seq + 1
                    return AgentFrame(this.seq, "b64", "d${this.seq}", this.seq)
                }
            }
            val script = ArrayDeque(
                listOf(
                    Decision(action = AgentAction.Tap(200, 300), thought = "点击按钮"),
                    Decision(action = AgentAction.Finish, reply = "全部完成了"),
                )
            )
            return LocalAgentRuntime(
                config = AgentRunConfig(maxSteps = 4, stuckThreshold = 2),
                frames = frames,
                observer = object : UiObserver {
                    override fun snapshot(): UiSnapshot = UiSnapshot(AgentPackages.TEST_APP, allowedPackage = true)
                    override fun elements(): List<String> = emptyList()
                },
                decider = object : Decider {
                    override fun decide(goal: String, frame: AgentFrame, observation: ObservationView, memory: List<String>, step: Int): Decision =
                        script.removeFirst().copy(frameSeq = frame.seq)
                },
                actuator = object : Actuator {
                    override fun execute(action: AgentAction): ExecutionResult =
                        if (execOk) ExecutionResult(true) else ExecutionResult(false, "外设未连接")
                    override fun releaseAll() = Unit
                },
                feedback = feedback,
                stop = HardStopController(),
            ).run("执行两步任务")
        }

        // 1) 默认静音：仅播报最终完成，onDone 后等待 220ms 尾音窗才解除静音
        assertEquals(LocalAgentRuntime.STATUS_FINISHED, runTwoStepTask().status)
        assertEquals(listOf("全部完成了"), tts.spoken.toList())
        assertEquals(listOf("mute"), voiceControl.events.toList())
        tts.finishLast()
        assertEquals(listOf("mute"), voiceControl.events.toList())
        assertEquals(SpeechCoordinator.DEFAULT_TAIL_GUARD_MS, scheduler.entries.last().delayMs)
        scheduler.runAll()
        assertEquals(listOf("mute", "unmute"), voiceControl.events.toList())

        // 2) 开启步骤播报：连续播报中间步骤 + 最终完成，抢占旧播报时不得误解静音或误报「播报失败」
        tts.spoken.clear()
        voiceControl.events.clear()
        announceSteps = true
        assertEquals(LocalAgentRuntime.STATUS_FINISHED, runTwoStepTask().status)
        assertEquals(listOf("点击按钮", "全部完成了"), tts.spoken.toList())
        assertEquals("抢占播报期间静音不得短暂解除", listOf("mute"), voiceControl.events.toList())
        assertTrue("抢占旧播报不得误报错: $feedbackErrors", feedbackErrors.isEmpty())
        tts.finishLast()
        scheduler.runAll()
        assertEquals(listOf("mute", "unmute"), voiceControl.events.toList())

        // 3) 关闭步骤播报时：受阻（STATUS_BLOCKED_EXECUTION / STATUS_BLOCKED_STALE）与高风险均正常播报并维护静音恢复
        announceSteps = false
        tts.spoken.clear()
        voiceControl.events.clear()
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_EXECUTION, runTwoStepTask(execOk = false).status)
        assertEquals(listOf("任务受阻：外设未连接"), tts.spoken.toList())
        assertEquals(listOf("mute"), voiceControl.events.toList())
        tts.finishLast()
        scheduler.runAll()
        assertEquals(listOf("mute", "unmute"), voiceControl.events.toList())

        tts.spoken.clear()
        voiceControl.events.clear()
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_STALE, runTwoStepTask(provideFrames = false).status)
        assertEquals(listOf("任务受阻：无可用屏幕帧"), tts.spoken.toList())
        tts.finishLast()
        scheduler.runAll()
        assertEquals(listOf("mute", "unmute"), voiceControl.events.toList())

        tts.spoken.clear()
        voiceControl.events.clear()
        feedback.notify("检测到密码框，已暂停，请本人操作", FeedbackCategory.RISK_PAUSE)
        assertEquals(listOf("检测到密码框，已暂停，请本人操作"), tts.spoken.toList())
        tts.finishLast()
        scheduler.runAll()
        assertEquals(listOf("mute", "unmute"), voiceControl.events.toList())

        // 4) 生产 speakAskUser=false 时，FilteredVoiceFeedback 不重复抢播 ask_user，交由 VoiceDialogCoordinator 播报一次
        tts.spoken.clear()
        feedback.notify("请问发给谁？", FeedbackCategory.ASK_USER)
        assertTrue(tts.spoken.isEmpty())
    }

    @Test
    fun `ask_user preserves multi-turn context across 2-3 turns, enforces max turns, and opens follow-up after 220ms tail guard`() {
        val tts = FakeTts()
        val voiceControl = FakeVoiceControl()
        val tailScheduler = ManualScheduler()
        val followUpScheduler = ManualScheduler()
        val speech = SpeechCoordinator(
            engine = tts,
            mute = voiceControl,
            feedback = object : VoiceFeedback { override fun notify(message: String) = Unit },
            tailGuardMs = SpeechCoordinator.DEFAULT_TAIL_GUARD_MS,
            scheduleAfter = tailScheduler::schedule,
        )
        val transcribedQueue = ArrayDeque(listOf("帮我发消息", "发给张三", "说晚上七点见"))
        val launchedGoals = mutableListOf<String>()
        val coordinator = VoiceDialogCoordinator(
            speech = speech,
            voiceControl = voiceControl,
            transcribeWav = { _, _ -> AsrResult.Success(transcribedQueue.removeFirst()) },
            runGoal = { goal ->
                launchedGoals += goal
                when (launchedGoals.size) {
                    1 -> RunResult(LocalAgentRuntime.STATUS_ASK_USER, 1, reply = "请问发给哪位联系人？")
                    2 -> RunResult(LocalAgentRuntime.STATUS_ASK_USER, 1, reply = "要发送什么内容？")
                    else -> RunResult(LocalAgentRuntime.STATUS_FINISHED, 2, reply = "已发给张三")
                }
            },
            onHardStop = {},
            scheduleFollowUpTimeout = followUpScheduler::schedule,
            asrExecutor = { it.run() },
            taskExecutor = { it.run() },
        )

        val adpcmChunk = ByteArray(10) { 0x11 }
        // 第 1 轮发起 -> 提问 1
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_DATA, 1, adpcmChunk))
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_END, 2))
        assertEquals(VoiceDialogState.SPEAKING_QUESTION, coordinator.state)
        tts.finishLast()
        assertEquals(listOf("mute"), voiceControl.events.toList())
        tailScheduler.runAll()
        assertEquals(listOf("mute", "unmute", "listen"), voiceControl.events.toList())
        assertEquals(VoiceDialogState.AWAITING_FOLLOW_UP, coordinator.state)

        // 第 2 轮回答「发给张三」 -> 提问 2
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_DATA, 1, adpcmChunk))
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_END, 2))
        tts.finishLast()
        tailScheduler.runAll()
        assertEquals(VoiceDialogState.AWAITING_FOLLOW_UP, coordinator.state)

        // 第 3 轮回答「说晚上七点见」 -> 必须同时保留第 1 轮「发给张三」与第 2 轮「说晚上七点见」上下文
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_DATA, 1, adpcmChunk))
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_END, 2))
        assertEquals(3, launchedGoals.size)
        assertTrue(launchedGoals[2].contains("帮我发消息"))
        assertTrue("第 2 次续答不得丢失首轮回答上下文", launchedGoals[2].contains("发给张三"))
        assertTrue(launchedGoals[2].contains("说晚上七点见"))
        assertEquals(VoiceDialogState.IDLE, coordinator.state)

        // 验证追问轮次上限（超过 maxFollowUpTurns=1 直接退出待命不再开麦）
        val capped = VoiceDialogCoordinator(
            speech = speech,
            voiceControl = voiceControl,
            transcribeWav = { _, _ -> AsrResult.Success("答复") },
            runGoal = { RunResult(LocalAgentRuntime.STATUS_ASK_USER, 0, reply = "继续问") },
            onHardStop = {},
            maxFollowUpTurns = 1,
            scheduleFollowUpTimeout = followUpScheduler::schedule,
            asrExecutor = { it.run() },
            taskExecutor = { it.run() },
        )
        capped.onGoalFinished("主任务", RunResult(LocalAgentRuntime.STATUS_ASK_USER, 0, reply = "问1"))
        tts.finishLast()
        tailScheduler.runAll()
        assertEquals(VoiceDialogState.AWAITING_FOLLOW_UP, capped.state)
        capped.onGoalFinished("主任务", RunResult(LocalAgentRuntime.STATUS_ASK_USER, 0, reply = "问2"))
        assertEquals("超过追问轮次上限必须回 IDLE", VoiceDialogState.IDLE, capped.state)
    }

    @Test
    fun `voice cancel interrupts running task concurrently while blocked on taskExecutor`() {
        val tts = FakeTts()
        val voiceControl = FakeVoiceControl()
        val speech = SpeechCoordinator(
            engine = tts,
            mute = voiceControl,
            feedback = object : VoiceFeedback { override fun notify(message: String) = Unit },
        )
        val taskStarted = CountDownLatch(1)
        val hardStopTriggered = CountDownLatch(1)
        val releaseTask = CountDownLatch(1)
        val asrPool = Executors.newSingleThreadExecutor()
        val taskPool = Executors.newSingleThreadExecutor()
        val transcripts = ArrayDeque(listOf("执行长任务", "取消"))
        try {
            val coordinator = VoiceDialogCoordinator(
                speech = speech,
                voiceControl = voiceControl,
                transcribeWav = { _, _ -> AsrResult.Success(transcripts.removeFirst()) },
                runGoal = {
                    taskStarted.countDown()
                    releaseTask.await(3, TimeUnit.SECONDS)
                    RunResult(LocalAgentRuntime.STATUS_STOPPED, 1)
                },
                onHardStop = {
                    hardStopTriggered.countDown()
                    releaseTask.countDown()
                },
                asrExecutor = asrPool,
                taskExecutor = taskPool,
            )

            val adpcm = ByteArray(10) { 0x11 }
            // 第 1 句在 taskPool 阻塞执行
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_DATA, 1, adpcm))
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_END, 2))
            assertTrue("长任务应已启动并占据 taskExecutor", taskStarted.await(2, TimeUnit.SECONDS))
            assertEquals(VoiceDialogState.RUNNING_TASK, coordinator.state)

            // 任务仍在运行中时，第 2 句「取消」经独立 asrExecutor 并发到达，必须立即触发硬急停
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_DATA, 1, adpcm))
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_END, 2))
            assertTrue("运行中说出取消口令必须立即触发硬急停", hardStopTriggered.await(2, TimeUnit.SECONDS))
            assertEquals(VoiceDialogState.IDLE, coordinator.state)
        } finally {
            releaseTask.countDown()
            asrPool.shutdownNow()
            taskPool.shutdownNow()
        }
    }

    @Test
    fun `follow-up handles empty silence, lost FLAG_END watchdog, ASR exceptions, denied listen, and cancel during tail guard`() {
        val tts = FakeTts(notifyCancelOnStop = true)
        val voiceControl = FakeVoiceControl()
        val tailScheduler = ManualScheduler()
        val followUpScheduler = ManualScheduler()
        val speech = SpeechCoordinator(
            engine = tts,
            mute = voiceControl,
            feedback = object : VoiceFeedback { override fun notify(message: String) = Unit },
            tailGuardMs = SpeechCoordinator.DEFAULT_TAIL_GUARD_MS,
            scheduleAfter = tailScheduler::schedule,
        )
        var throwAsr = false
        val coordinator = VoiceDialogCoordinator(
            speech = speech,
            voiceControl = voiceControl,
            transcribeWav = { _, _ ->
                if (throwAsr) throw IllegalStateException("asr boom")
                AsrResult.Success("回答")
            },
            runGoal = { RunResult(LocalAgentRuntime.STATUS_FINISHED, 1) },
            onHardStop = {},
            scheduleFollowUpTimeout = followUpScheduler::schedule,
            asrExecutor = { it.run() },
            taskExecutor = { it.run() },
        )

        // 1) 硬件静音超时：收到 FLAG_START + FLAG_END（无数据帧）安静退回 IDLE
        coordinator.onGoalFinished("任务", RunResult(LocalAgentRuntime.STATUS_ASK_USER, 0, reply = "继续吗？"))
        tts.finishLast()
        tailScheduler.runAll()
        assertEquals(VoiceDialogState.AWAITING_FOLLOW_UP, coordinator.state)
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_END, 1))
        assertEquals(VoiceDialogState.IDLE, coordinator.state)

        // 2) 收到 FLAG_START 但丢失 FLAG_END：看门狗定时器到期后自动清理退回 IDLE
        coordinator.onGoalFinished("任务", RunResult(LocalAgentRuntime.STATUS_ASK_USER, 0, reply = "继续吗？"))
        tts.finishLast()
        tailScheduler.runAll()
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
        assertEquals(VoiceDialogCoordinator.DEFAULT_CAPTURE_WATCHDOG_MS, followUpScheduler.entries.last().delayMs)
        followUpScheduler.runAll()
        assertEquals(VoiceDialogState.IDLE, coordinator.state)

        // 3) 续听期 ASR 抛未预期异常：安全复位至 IDLE 不滞留脏状态
        throwAsr = true
        coordinator.onGoalFinished("任务", RunResult(LocalAgentRuntime.STATUS_ASK_USER, 0, reply = "继续吗？"))
        tts.finishLast()
        tailScheduler.runAll()
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_DATA, 1, ByteArray(10) { 0x11 }))
        coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_END, 2))
        assertEquals(VoiceDialogState.IDLE, coordinator.state)
        throwAsr = false

        // 4) openFollowUpListen() 返回 false（外设未连或写失败）：安全退回 IDLE
        voiceControl.allowListen = false
        coordinator.onGoalFinished("任务", RunResult(LocalAgentRuntime.STATUS_ASK_USER, 0, reply = "继续吗？"))
        tts.finishLast()
        tailScheduler.runAll()
        assertEquals(VoiceDialogState.IDLE, coordinator.state)
        voiceControl.allowListen = true

        // 5) 220ms 尾音保护窗期间触发取消：立即解静音且不打开续听
        voiceControl.events.clear()
        var finishedResult: Boolean? = null
        assertTrue(speech.speak("请问确认吗？") { finishedResult = it })
        tts.finishLast()
        assertEquals(listOf("mute"), voiceControl.events.toList())
        speech.cancel()
        assertEquals(false, finishedResult)
        assertEquals(listOf("mute", "unmute"), voiceControl.events.toList())
        tailScheduler.runAll()
        assertEquals(listOf("mute", "unmute"), voiceControl.events.toList())
    }

    @Test
    fun `ble voice packet parser validates header magic, version, multi-byte seq, flags and length`() {
        val valid = buildPacket(BleVoiceGatt.FLAG_DATA, 0x0105, byteArrayOf(1, 2, 3, 4))
        val parsed = BleVoiceGatt.parseAudioPacket(valid)
        assertNotNull(parsed)
        assertEquals(BleVoiceGatt.FLAG_DATA, parsed!!.flags)
        assertEquals(261, parsed.seq)
        assertEquals(4, parsed.payload.size)

        assertNull(BleVoiceGatt.parseAudioPacket(byteArrayOf(0, 0, 0)))
        assertNull(BleVoiceGatt.parseAudioPacket(valid.copyOf().apply { this[0] = 'X'.code.toByte() }))
        assertNull(BleVoiceGatt.parseAudioPacket(valid.copyOf().apply { this[2] = 2 }))
        assertNull(BleVoiceGatt.parseAudioPacket(valid.copyOf().apply { this[6] = 99 }))
    }

    @Test
    fun `hard stop during actuator execution returns STATUS_STOPPED without blocked error speech`() {
        val stop = HardStopController()
        val notices = CopyOnWriteArrayList<String>()
        val runtime = LocalAgentRuntime(
            config = AgentRunConfig(maxSteps = 3, stuckThreshold = 2),
            frames = simpleFrames(),
            observer = object : UiObserver {
                override fun snapshot(): UiSnapshot = UiSnapshot(AgentPackages.TEST_APP, allowedPackage = true)
                override fun elements(): List<String> = emptyList()
            },
            decider = object : Decider {
                override fun decide(goal: String, frame: AgentFrame, observation: ObservationView, memory: List<String>, step: Int): Decision =
                    Decision(action = AgentAction.Wait(500), thought = "等待界面刷新", frameSeq = frame.seq)
            },
            actuator = object : Actuator {
                override fun execute(action: AgentAction): ExecutionResult {
                    stop.trigger()
                    return ExecutionResult(false, "已急停")
                }
                override fun releaseAll() = Unit
            },
            feedback = object : com.aifei.agent.agent.AgentFeedback {
                override fun notify(message: String) { notices += message }
            },
            stop = stop,
        )

        val result = runtime.run("等待并执行")
        assertEquals(LocalAgentRuntime.STATUS_STOPPED, result.status)
        assertTrue("动作执行中急停不得误报任务受阻: $notices", notices.none { it.contains("任务受阻") })
    }

    @Test
    fun `cancelAll during blocking ASR discards stale transcript and never starts runGoal`() {
        val tts = FakeTts()
        val voiceControl = FakeVoiceControl()
        val speech = SpeechCoordinator(
            engine = tts,
            mute = voiceControl,
            feedback = object : VoiceFeedback { override fun notify(message: String) = Unit },
        )
        val asrEntered = CountDownLatch(1)
        val releaseAsr = CountDownLatch(1)
        val asrDone = CountDownLatch(1)
        val launchedGoals = CopyOnWriteArrayList<String>()
        val asrPool = Executors.newSingleThreadExecutor()
        val taskPool = Executors.newSingleThreadExecutor()
        try {
            val coordinator = VoiceDialogCoordinator(
                speech = speech,
                voiceControl = voiceControl,
                transcribeWav = { _, _ ->
                    asrEntered.countDown()
                    releaseAsr.await(3, TimeUnit.SECONDS)
                    try {
                        AsrResult.Success("打开测试应用")
                    } finally {
                        asrDone.countDown()
                    }
                },
                runGoal = { goal ->
                    launchedGoals += goal
                    RunResult(LocalAgentRuntime.STATUS_FINISHED, 1)
                },
                onHardStop = {},
                asrExecutor = asrPool,
                taskExecutor = taskPool,
            )

            val adpcm = ByteArray(10) { 0x11 }
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_DATA, 1, adpcm))
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_END, 2))
            assertTrue("ASR 应已进入阻塞请求", asrEntered.await(2, TimeUnit.SECONDS))

            coordinator.cancelAll()
            assertEquals(VoiceDialogState.IDLE, coordinator.state)
            releaseAsr.countDown()
            assertTrue(asrDone.await(2, TimeUnit.SECONDS))
            // 等待 asrExecutor 和 taskExecutor 排空，确认未补发旧任务
            asrPool.submit {}.get(2, TimeUnit.SECONDS)
            taskPool.submit {}.get(2, TimeUnit.SECONDS)

            assertTrue("ASR 在途被 cancelAll 后不得派发旧转写任务: $launchedGoals", launchedGoals.isEmpty())
            assertEquals(VoiceDialogState.IDLE, coordinator.state)
        } finally {
            releaseAsr.countDown()
            asrPool.shutdownNow()
            taskPool.shutdownNow()
        }
    }

    @Test
    fun `follow-up cancels on spoken cancel keyword and times out cleanly after 8s with zero audio packets`() {
        val tts = FakeTts()
        val voiceControl = FakeVoiceControl()
        val tailScheduler = ManualScheduler()
        val followUpScheduler = ManualScheduler()
        val speech = SpeechCoordinator(
            engine = tts,
            mute = voiceControl,
            feedback = object : VoiceFeedback { override fun notify(message: String) = Unit },
            tailGuardMs = SpeechCoordinator.DEFAULT_TAIL_GUARD_MS,
            scheduleAfter = tailScheduler::schedule,
        )
        val launchedGoals = CopyOnWriteArrayList<String>()
        val statuses = CopyOnWriteArrayList<String>()
        var hardStopCount = 0
        val transcripts = ArrayDeque(listOf("取消", "算了"))
        val coordinator = VoiceDialogCoordinator(
            speech = speech,
            voiceControl = voiceControl,
            transcribeWav = { _, _ -> AsrResult.Success(transcripts.removeFirst()) },
            runGoal = { goal ->
                launchedGoals += goal
                RunResult(LocalAgentRuntime.STATUS_FINISHED, 1)
            },
            onHardStop = { hardStopCount++ },
            onStatus = { statuses += it },
            scheduleFollowUpTimeout = followUpScheduler::schedule,
            asrExecutor = { it.run() },
            taskExecutor = { it.run() },
        )

        // 1) AWAITING_FOLLOW_UP 状态下说出「取消」与「算了」：触发硬急停、不启动 runGoal、回到 IDLE
        val adpcm = ByteArray(10) { 0x11 }
        repeat(2) { idx ->
            coordinator.onGoalFinished("主任务", RunResult(LocalAgentRuntime.STATUS_ASK_USER, 0, reply = "要继续吗？"))
            tts.finishLast()
            tailScheduler.runAll()
            assertEquals(VoiceDialogState.AWAITING_FOLLOW_UP, coordinator.state)

            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_DATA, 1, adpcm))
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_END, 2))
            assertEquals(idx + 1, hardStopCount)
            assertEquals(VoiceDialogState.IDLE, coordinator.state)
            assertTrue("续听口令取消不得调用 runGoal", launchedGoals.isEmpty())
        }

        // 2) DEFAULT_FOLLOW_UP_TIMEOUT_MS (8000ms) 无任何音频包到达：安静退回 IDLE，不报错、不调用 runGoal
        statuses.clear()
        tts.spoken.clear()
        coordinator.onGoalFinished("主任务", RunResult(LocalAgentRuntime.STATUS_ASK_USER, 0, reply = "发给谁？"))
        tts.finishLast()
        tailScheduler.runAll()
        assertEquals(VoiceDialogState.AWAITING_FOLLOW_UP, coordinator.state)
        assertEquals(
            VoiceDialogCoordinator.DEFAULT_FOLLOW_UP_TIMEOUT_MS,
            followUpScheduler.entries.last().delayMs,
        )
        followUpScheduler.runAll()
        assertEquals(VoiceDialogState.IDLE, coordinator.state)
        assertTrue("8s 续听超时不得调用 runGoal", launchedGoals.isEmpty())
        assertTrue("8s 续听超时不得误报错误提示: $statuses", statuses.none { it.contains("失败") || it.contains("异常") })
    }

    @Test
    fun `cancelAll triggers active asr stop controller immediately during blocking ASR`() {
        val tts = FakeTts()
        val voiceControl = FakeVoiceControl()
        val speech = SpeechCoordinator(
            engine = tts,
            mute = voiceControl,
            feedback = object : VoiceFeedback { override fun notify(message: String) = Unit },
        )
        val asrEntered = CountDownLatch(1)
        val stopFired = CountDownLatch(1)
        val asrDone = CountDownLatch(1)
        val asrPool = Executors.newSingleThreadExecutor()
        val taskPool = Executors.newSingleThreadExecutor()
        try {
            val coordinator = VoiceDialogCoordinator(
                speech = speech,
                voiceControl = voiceControl,
                transcribeWav = { _, asrStop ->
                    asrStop.register { stopFired.countDown() }
                    asrEntered.countDown()
                    assertTrue("cancelAll 必须立即触发当前 ASR 停止控制器", stopFired.await(2, TimeUnit.SECONDS))
                    assertTrue(asrStop.isStopped())
                    try {
                        AsrResult.Failure(AsrError.TRANSPORT_ERROR, "canceled")
                    } finally {
                        asrDone.countDown()
                    }
                },
                runGoal = { RunResult(LocalAgentRuntime.STATUS_FINISHED, 1) },
                onHardStop = {},
                asrExecutor = asrPool,
                taskExecutor = taskPool,
            )

            val adpcm = ByteArray(10) { 0x11 }
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_START, 0))
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_DATA, 1, adpcm))
            coordinator.onBleAudioPacket(buildPacket(BleVoiceGatt.FLAG_END, 2))
            assertTrue(asrEntered.await(2, TimeUnit.SECONDS))

            coordinator.cancelAll()
            assertTrue(stopFired.await(2, TimeUnit.SECONDS))
            assertTrue(asrDone.await(2, TimeUnit.SECONDS))
            assertEquals(VoiceDialogState.IDLE, coordinator.state)
        } finally {
            asrPool.shutdownNow()
            taskPool.shutdownNow()
        }
    }
}
