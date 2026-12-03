package com.aifei.agent.agent

internal data class AgentFrame(
    val seq: Long,
    val jpegBase64: String,
    val digest: String,
    val capturedAtMs: Long,
)

internal interface FrameSource {
    fun latest(): AgentFrame?
    fun waitNewerThan(seq: Long, timeoutMs: Long): AgentFrame?
}

internal interface UiObserver {
    fun snapshot(): UiSnapshot
    fun elements(): List<String>
}

internal interface Decider {
    fun decide(
        goal: String,
        frame: AgentFrame,
        observation: ObservationView,
        memory: List<String>,
        step: Int,
    ): Decision
}

internal data class ExecutionResult(val ok: Boolean, val reason: String = "")

internal interface Actuator {
    fun execute(action: AgentAction): ExecutionResult
    fun releaseAll()
}

internal enum class FeedbackCategory {
    STEP_PROGRESS,
    FINAL_RESULT,
    RISK_PAUSE,
    ASK_USER,
    ERROR,
}

internal interface AgentFeedback {
    fun notify(message: String)
    fun notify(message: String, category: FeedbackCategory) = notify(message)
}

internal data class AgentRunConfig(
    val maxSteps: Int,
    val stuckThreshold: Int,
    val frameTimeoutMs: Long = 5_000L,
)

internal data class RunResult(
    val status: String,
    val stepsExecuted: Int = 0,
    val reply: String = "",
    val blockedReason: String = "",
    val actions: List<AgentAction> = emptyList(),
)

/**
 * On-device observation → decision → safety re-check → execution → fresh-frame readback loop.
 * Pure Kotlin so JVM tests drive the exact loop the App wires to frames, VLM and HID.
 */
internal class LocalAgentRuntime(
    private val config: AgentRunConfig,
    private val frames: FrameSource,
    private val observer: UiObserver,
    private val decider: Decider,
    private val actuator: Actuator,
    private val feedback: AgentFeedback,
    private val stop: HardStopController,
    private val memory: () -> List<String> = { emptyList() },
) {
    fun run(goal: String): RunResult {
        if (goal.isBlank()) {
            feedback.notify("任务为空", FeedbackCategory.ERROR)
            return RunResult(STATUS_BLOCKED_GOAL, blockedReason = "任务为空")
        }

        val intent = IntentFastPath.resolve(goal)
        if (intent != null) return runFastPath(intent, goal)

        val executed = mutableListOf<AgentAction>()
        var lastDigest: String? = null
        var stuck = 0

        repeat(config.maxSteps) { stepIndex ->
            if (stop.isStopped()) return@repeat
            val before = observer.snapshot()
            RiskGuard.reason(before)?.let {
                feedback.notify("检测到$it，已暂停，请本人操作", FeedbackCategory.RISK_PAUSE)
                return RunResult(STATUS_BLOCKED_RISK, executed.size, blockedReason = it, actions = executed)
            }
            val frame = frames.latest() ?: run {
                if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)
                RiskGuard.reason(observer.snapshot())?.let { riskReason ->
                    feedback.notify("检测到$riskReason，已暂停，请本人操作", FeedbackCategory.RISK_PAUSE)
                    return RunResult(STATUS_BLOCKED_RISK, executed.size, blockedReason = riskReason, actions = executed)
                }
                feedback.notify("任务受阻：无可用屏幕帧", FeedbackCategory.ERROR)
                return RunResult(STATUS_BLOCKED_STALE, executed.size, blockedReason = "无可用屏幕帧", actions = executed)
            }
            if (lastDigest == null) lastDigest = frame.digest

            val observation = ObservationView(
                foregroundPackage = before.foregroundPackage,
                foregroundLabel = before.foregroundPackage,
                elements = observer.elements(),
                locked = before.locked,
                secureFrame = before.secureFrame,
                passwordField = before.passwordField,
            )
            val decision = decider.decide(goal, frame, observation, memory(), stepIndex + 1)
            if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)
            if (decision.error != null) {
                stuck++
                if (stuck >= config.stuckThreshold) {
                    feedback.notify("模型连续解析失败，已停止", FeedbackCategory.ERROR)
                    return RunResult(STATUS_STOPPED_STUCK, executed.size, blockedReason = decision.error, actions = executed)
                }
                return@repeat
            }

            if (decision.frameSeq != null && decision.frameSeq != frame.seq) {
                feedback.notify("任务受阻：决策帧已过期", FeedbackCategory.ERROR)
                return RunResult(STATUS_BLOCKED_STALE, executed.size, blockedReason = "决策帧已过期", actions = executed)
            }

            if (decision.risk) {
                feedback.notify("检测到高风险，已暂停，请本人操作", FeedbackCategory.RISK_PAUSE)
                return RunResult(STATUS_BLOCKED_RISK, executed.size, blockedReason = "模型标记高风险", actions = executed)
            }

            val after = observer.snapshot()
            if (after.foregroundPackage != before.foregroundPackage || after.locked) {
                feedback.notify("任务受阻：前台或锁屏状态已变化", FeedbackCategory.ERROR)
                return RunResult(STATUS_BLOCKED_STALE, executed.size, blockedReason = "前台或锁屏状态已变化", actions = executed)
            }

            decision.askUser?.let {
                feedback.notify(it, FeedbackCategory.ASK_USER)
                return RunResult(STATUS_ASK_USER, executed.size, reply = it, actions = executed)
            }

            val action = decision.action ?: run {
                feedback.notify("任务受阻：模型未给出动作", FeedbackCategory.ERROR)
                return RunResult(STATUS_BLOCKED_DECISION, executed.size, blockedReason = "模型未给出动作", actions = executed)
            }

            if (action == AgentAction.Finish) {
                val reply = decision.reply.orEmpty()
                feedback.notify(reply.ifBlank { "任务完成" }, FeedbackCategory.FINAL_RESULT)
                return RunResult(STATUS_FINISHED, executed.size, reply = reply, actions = executed)
            }

            RiskGuard.reason(after.copy(suspiciousText = textOf(action)))?.let {
                feedback.notify("检测到$it，已暂停，请本人操作", FeedbackCategory.RISK_PAUSE)
                return RunResult(STATUS_BLOCKED_RISK, executed.size, blockedReason = it, actions = executed)
            }

            val result = actuator.execute(action)
            if (!result.ok) {
                if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)
                val reason = result.reason.ifBlank { "执行失败" }
                feedback.notify("任务受阻：$reason", FeedbackCategory.ERROR)
                return RunResult(STATUS_BLOCKED_EXECUTION, executed.size, blockedReason = result.reason, actions = executed)
            }
            executed += action
            feedback.notify(
                decision.thought.ifBlank { "已完成第${executed.size}步" },
                FeedbackCategory.STEP_PROGRESS,
            )

            val newer = frames.waitNewerThan(frame.seq, config.frameTimeoutMs) ?: run {
                if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)
                RiskGuard.reason(observer.snapshot())?.let { riskReason ->
                    feedback.notify("检测到$riskReason，已暂停，请本人操作", FeedbackCategory.RISK_PAUSE)
                    return RunResult(STATUS_BLOCKED_RISK, executed.size, blockedReason = riskReason, actions = executed)
                }
                feedback.notify("任务受阻：执行后无新帧回读", FeedbackCategory.ERROR)
                return RunResult(STATUS_BLOCKED_STALE, executed.size, blockedReason = "执行后无新帧回读", actions = executed)
            }
            if (newer.digest == lastDigest) stuck++ else stuck = 0
            lastDigest = newer.digest
            if (stuck >= config.stuckThreshold) {
                feedback.notify("连续无变化，已停止", FeedbackCategory.ERROR)
                return RunResult(STATUS_STOPPED_STUCK, executed.size, actions = executed)
            }
        }

        if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)
        feedback.notify("已达步数上限，任务停止", FeedbackCategory.ERROR)
        return RunResult(STATUS_MAX_STEPS, executed.size, actions = executed)
    }

    /** Abort in-flight work and release every HID key; returns elapsed milliseconds. */
    fun stopAndRelease(): Long {
        val elapsed = stop.trigger()
        actuator.releaseAll()
        feedback.notify("已急停")
        return elapsed
    }

    private fun runFastPath(intent: SystemIntent, goal: String): RunResult {
        RiskGuard.reason(observer.snapshot().copy(suspiciousText = goal))?.let {
            feedback.notify("检测到$it，已暂停，请本人操作", FeedbackCategory.RISK_PAUSE)
            return RunResult(STATUS_BLOCKED_RISK, 0, blockedReason = it)
        }
        val action = when (intent) {
            is SystemIntent.Launch -> AgentAction.Launch(intent.packageName)
            is SystemIntent.DeepLink -> AgentAction.Launch(intent.uri)
            SystemIntent.Home -> AgentAction.Home
            SystemIntent.Back -> AgentAction.Back
        }
        val result = actuator.execute(action)
        if (!result.ok && stop.isStopped()) {
            return RunResult(STATUS_STOPPED, 0)
        }
        val status = if (result.ok) STATUS_FINISHED else STATUS_BLOCKED_EXECUTION
        feedback.notify(
            if (result.ok) "已直达目标界面" else "直达失败：${result.reason}",
            if (result.ok) FeedbackCategory.FINAL_RESULT else FeedbackCategory.ERROR,
        )
        return RunResult(status, 1, reply = goal, blockedReason = result.reason, actions = listOf(action))
    }

    private fun textOf(action: AgentAction): String = when (action) {
        is AgentAction.Type -> action.text
        is AgentAction.Key -> action.combo
        is AgentAction.Launch -> action.packageName
        else -> ""
    }

    companion object {
        const val STATUS_FINISHED = "finished"
        const val STATUS_ASK_USER = "ask_user"
        const val STATUS_BLOCKED_GOAL = "blocked_goal"
        const val STATUS_BLOCKED_RISK = "blocked_risk"
        const val STATUS_BLOCKED_STALE = "blocked_stale"
        const val STATUS_BLOCKED_DECISION = "blocked_decision"
        const val STATUS_BLOCKED_EXECUTION = "blocked_execution"
        const val STATUS_STOPPED_STUCK = "stopped_stuck"
        const val STATUS_STOPPED = "stopped"
        const val STATUS_MAX_STEPS = "max_steps"
    }
}
