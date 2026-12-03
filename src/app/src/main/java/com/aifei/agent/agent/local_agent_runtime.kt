package com.aifei.agent.agent

internal data class AgentFrame(
    val seq: Long,
    val jpegBase64: String,
    val digest: String,
    val capturedAtMs: Long,
    val width: Int = 1080,
    val height: Int = 2400,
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

internal data class ExecutionResult(
    val ok: Boolean,
    val reason: String = "",
    val textCommitted: Boolean = ok,
)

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
    private class LoopSession {
        val executed = mutableListOf<AgentAction>()
        val guardrails = ActionGuardrailState()
        var lastDigest: String? = null
        var stuck = 0
        var guardBlocks = 0
        var pendingGuardBlock: GuardOutcome.BlockRecoverable? = null
        var lastActionSummary: String? = null
        var lastScreenChanged: Boolean? = null
    }

    private sealed class StepResolution {
        object Continue : StepResolution()
        data class Terminate(val result: RunResult) : StepResolution()
    }

    fun run(goal: String): RunResult {
        if (goal.isBlank()) {
            feedback.notify("任务为空", FeedbackCategory.ERROR)
            return RunResult(STATUS_BLOCKED_GOAL, blockedReason = "任务为空")
        }

        val intent = IntentFastPath.resolve(goal)
        if (intent != null) return runFastPath(intent, goal)

        val session = LoopSession()
        repeat(config.maxSteps) { stepIndex ->
            if (stop.isStopped()) return@repeat
            when (val resolution = runSingleStep(goal, stepIndex + 1, session)) {
                is StepResolution.Terminate -> return resolution.result
                StepResolution.Continue -> Unit
            }
        }
        return finishLoopExhausted(session)
    }

    private fun runSingleStep(goal: String, step: Int, session: LoopSession): StepResolution {
        val before = observer.snapshot()
        checkRiskPause(before, session.executed)?.let { return StepResolution.Terminate(it) }

        val frame = frames.latest()
            ?: return StepResolution.Terminate(terminateMissingFrame(session.executed, "无可用屏幕帧"))
        if (session.lastDigest == null) session.lastDigest = frame.digest

        val observation = buildObservation(before, session)
        val decision = decider.decide(goal, frame, observation, memory(), step)
        if (stop.isStopped()) {
            return StepResolution.Terminate(RunResult(STATUS_STOPPED, session.executed.size, actions = session.executed))
        }

        checkDecisionValidity(decision, frame, session)?.let { return it }

        val after = observer.snapshot()
        checkAfterSnapshot(before, after, session.executed)?.let { return StepResolution.Terminate(it) }

        val nextAction = resolveExecutableAction(decision)
            ?: return StepResolution.Terminate(resolveTerminalAction(decision, session.executed))

        val afterRisk = after.copy(suspiciousText = textOf(nextAction))
        checkRiskPause(afterRisk, session.executed)?.let { return StepResolution.Terminate(it) }

        evaluateGuardrails(nextAction, after, session)?.let { return it }

        return executeAndReadback(nextAction, decision, frame, after, session)
    }

    private fun checkDecisionValidity(
        decision: Decision,
        frame: AgentFrame,
        session: LoopSession,
    ): StepResolution? {
        if (decision.error != null) {
            session.stuck++
            if (session.stuck >= config.stuckThreshold) {
                feedback.notify("模型连续解析失败，已停止", FeedbackCategory.ERROR)
                return StepResolution.Terminate(
                    RunResult(STATUS_STOPPED_STUCK, session.executed.size, blockedReason = decision.error, actions = session.executed)
                )
            }
            return StepResolution.Continue
        }
        if (decision.risk) {
            feedback.notify("检测到高风险，已暂停，请本人操作", FeedbackCategory.RISK_PAUSE)
            return StepResolution.Terminate(
                RunResult(STATUS_BLOCKED_RISK, session.executed.size, blockedReason = "模型标记高风险", actions = session.executed)
            )
        }
        if (decision.frameSeq == null || decision.frameSeq != frame.seq) {
            val reason = if (decision.frameSeq == null) "决策缺少帧序号" else "决策帧已过期"
            feedback.notify("任务受阻：$reason", FeedbackCategory.ERROR)
            return StepResolution.Terminate(
                RunResult(STATUS_BLOCKED_STALE, session.executed.size, blockedReason = reason, actions = session.executed)
            )
        }
        return null
    }

    private fun checkAfterSnapshot(
        before: UiSnapshot,
        after: UiSnapshot,
        executed: List<AgentAction>,
    ): RunResult? {
        // 模型推理期间若到来电或命中风险条件，必须优先于前台切台/锁屏过期检查立即报风险暂停
        checkRiskPause(after, executed)?.let { return it }
        if (after.foregroundPackage != before.foregroundPackage || after.locked) {
            feedback.notify("任务受阻：前台或锁屏状态已变化", FeedbackCategory.ERROR)
            return RunResult(STATUS_BLOCKED_STALE, executed.size, blockedReason = "前台或锁屏状态已变化", actions = executed)
        }
        return null
    }

    private fun resolveExecutableAction(decision: Decision): AgentAction? {
        if (decision.askUser != null) return null
        val action = decision.action ?: return null
        return if (action == AgentAction.Finish) null else action
    }

    private fun resolveTerminalAction(decision: Decision, executed: List<AgentAction>): RunResult {
        decision.askUser?.let { question ->
            feedback.notify(question, FeedbackCategory.ASK_USER)
            return RunResult(STATUS_ASK_USER, executed.size, reply = question, actions = executed)
        }
        val action = decision.action ?: run {
            feedback.notify("任务受阻：模型未给出动作", FeedbackCategory.ERROR)
            return RunResult(STATUS_BLOCKED_DECISION, executed.size, blockedReason = "模型未给出动作", actions = executed)
        }
        check(action == AgentAction.Finish)
        val reply = decision.reply.orEmpty()
        feedback.notify(reply.ifBlank { "任务完成" }, FeedbackCategory.FINAL_RESULT)
        return RunResult(STATUS_FINISHED, executed.size, reply = reply, actions = executed)
    }

    private fun evaluateGuardrails(
        action: AgentAction,
        after: UiSnapshot,
        session: LoopSession,
    ): StepResolution? = when (val outcome = session.guardrails.evaluateBeforeExecute(action, after)) {
        is GuardOutcome.BlockRiskImmediate -> {
            feedback.notify(outcome.feedbackMessage, FeedbackCategory.RISK_PAUSE)
            StepResolution.Terminate(
                RunResult(STATUS_BLOCKED_RISK, session.executed.size, blockedReason = outcome.reason, actions = session.executed)
            )
        }
        is GuardOutcome.BlockRecoverable -> {
            session.guardBlocks++
            session.pendingGuardBlock = outcome
            session.lastActionSummary = "已拦截 ${formatAction(action)}：${outcome.reason}"
            session.lastScreenChanged = false
            if (session.guardBlocks >= config.stuckThreshold) {
                feedback.notify("任务受阻：${outcome.reason}", FeedbackCategory.ERROR)
                StepResolution.Terminate(
                    RunResult(outcome.terminalStatus, session.executed.size, blockedReason = outcome.reason, actions = session.executed)
                )
            } else {
                feedback.notify(outcome.feedbackMessage, FeedbackCategory.STEP_PROGRESS)
                StepResolution.Continue
            }
        }
        GuardOutcome.Allow -> null
    }

    private fun executeAndReadback(
        action: AgentAction,
        decision: Decision,
        frame: AgentFrame,
        after: UiSnapshot,
        session: LoopSession,
    ): StepResolution {
        val result = actuator.execute(action)
        if (!result.ok) {
            if (stop.isStopped()) {
                return StepResolution.Terminate(RunResult(STATUS_STOPPED, session.executed.size, actions = session.executed))
            }
            val reason = result.reason.ifBlank { "执行失败" }
            feedback.notify("任务受阻：$reason", FeedbackCategory.ERROR)
            return StepResolution.Terminate(
                RunResult(STATUS_BLOCKED_EXECUTION, session.executed.size, blockedReason = result.reason, actions = session.executed)
            )
        }

        session.guardBlocks = 0
        session.pendingGuardBlock = null
        session.guardrails.recordExecuted(action, result, after)
        session.executed += action
        session.lastActionSummary = buildExecutedSummary(action, result)
        feedback.notify(decision.thought.ifBlank { "已完成第${session.executed.size}步" }, FeedbackCategory.STEP_PROGRESS)

        val newer = frames.waitNewerThan(frame.seq, config.frameTimeoutMs)
            ?: return StepResolution.Terminate(terminateMissingFrame(session.executed, "执行后无新帧回读"))
        session.lastScreenChanged = newer.digest != frame.digest
        if (newer.digest == session.lastDigest) session.stuck++ else session.stuck = 0
        session.lastDigest = newer.digest
        if (session.stuck >= config.stuckThreshold) {
            feedback.notify("连续无变化，已停止", FeedbackCategory.ERROR)
            return StepResolution.Terminate(RunResult(STATUS_STOPPED_STUCK, session.executed.size, actions = session.executed))
        }
        return StepResolution.Continue
    }

    private fun finishLoopExhausted(session: LoopSession): RunResult {
        if (stop.isStopped()) return RunResult(STATUS_STOPPED, session.executed.size, actions = session.executed)
        session.pendingGuardBlock?.let { block ->
            feedback.notify("任务受阻：${block.reason}", FeedbackCategory.ERROR)
            return RunResult(block.terminalStatus, session.executed.size, blockedReason = block.reason, actions = session.executed)
        }
        feedback.notify("已达步数上限，任务停止", FeedbackCategory.ERROR)
        return RunResult(STATUS_MAX_STEPS, session.executed.size, actions = session.executed)
    }

    private fun buildObservation(before: UiSnapshot, session: LoopSession): ObservationView {
        val typeWarning = session.guardrails.describeTypeWarningIfUnlanded(before)
        val effectiveSummary = if (typeWarning != null && session.lastActionSummary != null) {
            "${session.lastActionSummary}（$typeWarning）"
        } else {
            session.lastActionSummary
        }
        val callBannerHint = if (before.callBannerRegions.isNotEmpty()) {
            "顶栏存在来电悬浮横幅（禁点区域：${before.callBannerRegions.joinToString()}），严禁点击或滑动该区域"
        } else {
            null
        }
        return ObservationView(
            foregroundPackage = before.foregroundPackage,
            foregroundLabel = before.foregroundPackage,
            elements = observer.elements(),
            locked = before.locked,
            secureFrame = before.secureFrame,
            passwordField = before.passwordField,
            lastActionSummary = effectiveSummary,
            screenChangedSinceLastAction = session.lastScreenChanged,
            callBannerPresent = before.callBannerRegions.isNotEmpty(),
            callBannerHint = callBannerHint,
            selfAppForeground = AgentPackages.isSelfPackage(before.foregroundPackage),
        )
    }

    private fun checkRiskPause(snapshot: UiSnapshot, executed: List<AgentAction>): RunResult? {
        val reason = RiskGuard.reason(snapshot) ?: return null
        feedback.notify(riskPrompt(snapshot, reason), FeedbackCategory.RISK_PAUSE)
        return RunResult(STATUS_BLOCKED_RISK, executed.size, blockedReason = reason, actions = executed)
    }

    private fun terminateMissingFrame(executed: List<AgentAction>, staleReason: String): RunResult {
        if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)
        val latestSnap = observer.snapshot()
        checkRiskPause(latestSnap, executed)?.let { return it }
        feedback.notify("任务受阻：$staleReason", FeedbackCategory.ERROR)
        return RunResult(STATUS_BLOCKED_STALE, executed.size, blockedReason = staleReason, actions = executed)
    }

    private fun runFastPath(intent: SystemIntent, goal: String): RunResult {
        val snap = observer.snapshot().copy(suspiciousText = goal)
        checkRiskPause(snap, emptyList())?.let { return it }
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

    private fun riskPrompt(snapshot: UiSnapshot, reason: String): String = if (snapshot.incomingCall) {
        "检测到全屏来电界面，已暂停，请本人操作处理来电"
    } else {
        "检测到$reason，已暂停，请本人操作"
    }

    private fun formatAction(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> "tap(${action.x}, ${action.y})"
        is AgentAction.LongPress -> "long_press(${action.x}, ${action.y})"
        is AgentAction.Swipe -> "swipe(${action.x1}, ${action.y1} -> ${action.x2}, ${action.y2})"
        is AgentAction.Type -> "type(${action.text.take(20)})"
        is AgentAction.Key -> "key(${action.combo})"
        is AgentAction.Launch -> "launch(${action.packageName})"
        is AgentAction.Wait -> "wait(${action.ms}ms)"
        AgentAction.Back -> "back"
        AgentAction.Home -> "home"
        AgentAction.Finish -> "finish"
    }

    private fun buildExecutedSummary(action: AgentAction, result: ExecutionResult): String = when {
        action is AgentAction.Type && !result.textCommitted ->
            "${formatAction(action)} 未确认上屏（${result.reason.ifBlank { "目标输入框可能未填入" }}）"
        else -> "${formatAction(action)} 已执行"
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
