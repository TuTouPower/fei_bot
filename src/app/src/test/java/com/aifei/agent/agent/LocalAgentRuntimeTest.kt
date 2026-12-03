package com.aifei.agent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAgentRuntimeTest {
    private class FakeFrames(initial: AgentFrame) : FrameSource {
        val frames = mutableListOf(initial)
        var nextDigest: String? = null
        var provideNewer = true
        override fun latest(): AgentFrame? = frames.lastOrNull()
        override fun waitNewerThan(seq: Long, timeoutMs: Long): AgentFrame? {
            if (!provideNewer) return null
            val digest = nextDigest ?: "d${frames.size + 1}"
            val frame = AgentFrame(seq + 1, "b64", digest, seq + 1)
            frames.add(frame)
            return frame
        }
    }

    private class FakeObserver(var snapshot: UiSnapshot) : UiObserver {
        override fun snapshot(): UiSnapshot = snapshot
        override fun elements(): List<String> = listOf("btn")
    }

    private class FakeDecider(
        private val decision: Decision,
        private val script: MutableList<Decision> = mutableListOf(),
        private val autoFrameSeq: Boolean = false,
    ) : Decider {
        val seenFrames = mutableListOf<Long>()
        var calls = 0
        override fun decide(
            goal: String,
            frame: AgentFrame,
            observation: ObservationView,
            memory: List<String>,
            step: Int,
        ): Decision {
            calls++
            seenFrames += frame.seq
            val next = if (script.isNotEmpty()) script.removeAt(0) else decision
            return if (autoFrameSeq && next.frameSeq == null) next.copy(frameSeq = frame.seq) else next
        }
    }

    private class FakeActuator : Actuator {
        val actions = mutableListOf<AgentAction>()
        var ok = true
        var releases = 0
        override fun execute(action: AgentAction): ExecutionResult {
            actions += action
            return ExecutionResult(ok, if (ok) "" else "执行失败")
        }
        override fun releaseAll() { releases++ }
    }

    private class FakeFeedback : AgentFeedback {
        val messages = mutableListOf<String>()
        override fun notify(message: String) { messages += message }
    }

    private fun fixture(
        decision: Decision,
        maxSteps: Int = 3,
        stuckThreshold: Int = 2,
        script: MutableList<Decision> = mutableListOf(),
        autoFrameSeq: Boolean = false,
        stop: HardStopController = HardStopController(),
    ): Fixture {
        val frames = FakeFrames(AgentFrame(1, "b64", "d1", 1))
        val observer = FakeObserver(UiSnapshot(AgentPackages.TEST_APP))
        val actuator = FakeActuator()
        val feedback = FakeFeedback()
        val decider = FakeDecider(decision, script, autoFrameSeq)
        val runtime = LocalAgentRuntime(
            config = AgentRunConfig(maxSteps, stuckThreshold, frameTimeoutMs = 10),
            frames = frames,
            observer = observer,
            decider = decider,
            actuator = actuator,
            feedback = feedback,
            stop = stop,
        )
        return Fixture(runtime, frames, observer, actuator, feedback, stop, decider)
    }

    private data class Fixture(
        val runtime: LocalAgentRuntime,
        val frames: FakeFrames,
        val observer: FakeObserver,
        val actuator: FakeActuator,
        val feedback: FakeFeedback,
        val stop: HardStopController,
        val decider: FakeDecider,
    )

    private fun tapDecision(frameSeq: Long? = null) = Decision(
        action = AgentAction.Tap(100, 200),
        thought = "点击",
        frameSeq = frameSeq,
    )

    @Test
    fun `tier zero intent skips frames and model`() {
        val f = fixture(tapDecision())
        val result = f.runtime.run("打开测试App")
        assertEquals(LocalAgentRuntime.STATUS_FINISHED, result.status)
        assertEquals(listOf<AgentAction>(AgentAction.Launch(AgentPackages.TEST_APP)), f.actuator.actions)
        assertEquals(0, f.decider.calls)
    }

    @Test
    fun `finish exits with reply after executing the action`() {
        val f = fixture(
            tapDecision(frameSeq = 1L),
            script = mutableListOf(tapDecision(frameSeq = 1L), Decision(action = AgentAction.Finish, reply = "完成", frameSeq = 2L)),
        )
        val result = f.runtime.run("填写表单")
        assertEquals(LocalAgentRuntime.STATUS_FINISHED, result.status)
        assertEquals("完成", result.reply)
        assertEquals(listOf<AgentAction>(AgentAction.Tap(100, 200)), f.actuator.actions)
        assertTrue(f.feedback.messages.isNotEmpty())
    }

    @Test
    fun `missing decision frame sequence is rejected before dispatch`() {
        val f = fixture(tapDecision())
        val result = f.runtime.run("点击按钮")
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_STALE, result.status)
        assertTrue(f.actuator.actions.isEmpty())
    }

    @Test
    fun `stale decision frame is rejected before any hid report`() {
        val f = fixture(tapDecision(frameSeq = 999L))
        val result = f.runtime.run("填写表单")
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_STALE, result.status)
        assertTrue(f.actuator.actions.isEmpty())
    }

    @Test
    fun `missing fresh frame after execution blocks the loop`() {
        val f = fixture(tapDecision(frameSeq = 1L))
        f.frames.provideNewer = false
        val result = f.runtime.run("填写表单")
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_STALE, result.status)
        assertEquals(1, f.actuator.actions.size)
    }

    @Test
    fun `risk snapshot blocks before model call and speaks a prompt`() {
        val f = fixture(tapDecision())
        f.observer.snapshot = UiSnapshot(AgentPackages.TEST_APP, locked = true)
        val result = f.runtime.run("填写表单")
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_RISK, result.status)
        assertTrue(f.actuator.actions.isEmpty())
        assertTrue(f.feedback.messages.any { it.contains("请本人操作") })
    }

    @Test
    fun `model risk flag stops the loop and speaks a prompt`() {
        val f = fixture(Decision(risk = true, thought = "支付界面", frameSeq = null))
        val result = f.runtime.run("填写表单")
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_RISK, result.status)
        assertEquals("模型标记高风险", result.blockedReason)
        assertTrue(f.actuator.actions.isEmpty())
        assertTrue(f.feedback.messages.any { it.contains("请本人操作") })
    }

    @Test
    fun `fast path is blocked on a locked device`() {
        val f = fixture(tapDecision())
        f.observer.snapshot = UiSnapshot(AgentPackages.TEST_APP, locked = true)
        val result = f.runtime.run("打开测试App")
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_RISK, result.status)
        assertTrue(f.actuator.actions.isEmpty())
        assertTrue(f.feedback.messages.any { it.contains("请本人操作") })
    }

    @Test
    fun `ask_user converges without an action`() {
        val f = fixture(Decision(askUser = "请本人确认", frameSeq = 1L))
        val result = f.runtime.run("填写表单")
        assertEquals(LocalAgentRuntime.STATUS_ASK_USER, result.status)
        assertEquals("请本人确认", result.reply)
        assertTrue(f.actuator.actions.isEmpty())
    }

    @Test
    fun `unchanged frames stop after the configured threshold`() {
        val f = fixture(tapDecision(), stuckThreshold = 2, autoFrameSeq = true)
        f.frames.nextDigest = "same"
        val result = f.runtime.run("填写表单")
        assertEquals(LocalAgentRuntime.STATUS_STOPPED_STUCK, result.status)
        assertEquals(3, f.actuator.actions.size)
    }

    @Test
    fun `step limit is enforced`() {
        val f = fixture(tapDecision(), maxSteps = 3, stuckThreshold = 5, autoFrameSeq = true)
        val result = f.runtime.run("填写表单")
        assertEquals(LocalAgentRuntime.STATUS_MAX_STEPS, result.status)
        assertEquals(3, result.stepsExecuted)
    }

    @Test
    fun `model errors stop as stuck after threshold`() {
        val f = fixture(Decision(error = "invalid_action_json"), stuckThreshold = 2)
        val result = f.runtime.run("填写表单")
        assertEquals(LocalAgentRuntime.STATUS_STOPPED_STUCK, result.status)
        assertTrue(f.actuator.actions.isEmpty())
    }

    @Test
    fun `global AgentStopHub hard stop cancels runtime and releases hid keys within one second`() {
        var released = 0
        AgentStopHub.installHid(object : HidControl {
            override fun releaseAll() { released++ }
        })
        AgentStopHub.controller().reset()
        try {
            val f = fixture(tapDecision(frameSeq = 1L), stop = AgentStopHub.controller())
            val elapsed = AgentStopHub.hardStop()
            val result = f.runtime.run("点击按钮")
            assertTrue(elapsed < 1_000L)
            assertEquals(1, released)
            assertTrue(AgentStopHub.controller().isStopped())
            assertEquals(LocalAgentRuntime.STATUS_STOPPED, result.status)
            assertTrue(f.actuator.actions.isEmpty())
        } finally {
            AgentStopHub.installHid(NoOpHidControl)
            AgentStopHub.controller().reset()
        }
    }
}
