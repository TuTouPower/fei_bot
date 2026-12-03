package com.aifei.agent.agent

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

        decision.askUser?.let { question ->
            feedback.notify(question, FeedbackCategory.ASK_USER)
            return StepResolution.Terminate(
                RunResult(STATUS_ASK_USER, session.executed.size, reply = question, actions = session.executed)
            )
        }
        val resolvedActions = decision.resolvedActions()
        if (resolvedActions.isEmpty()) {
            feedback.notify("任务受阻：模型未给出动作", FeedbackCategory.ERROR)
            return StepResolution.Terminate(
                RunResult(STATUS_BLOCKED_DECISION, session.executed.size, blockedReason = "模型未给出动作", actions = session.executed)
            )
        }
        if (resolvedActions.first() == AgentAction.Finish) {
            return StepResolution.Terminate(finishTask(decision, session.executed))
        }
        return executeActionChain(resolvedActions, decision, frame, after, session)
    }

    private sealed class ChainStepOutcome {
        object Executed : ChainStepOutcome()
        data class AbortAndReadback(val reason: String) : ChainStepOutcome()
        data class ResolveStep(val resolution: StepResolution) : ChainStepOutcome()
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

    private fun finishTask(decision: Decision, executed: List<AgentAction>): RunResult {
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
            session.lastActionSummary = "已拦截 ${ActionChaining.formatAction(action)}：${outcome.reason}"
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

    private fun executeActionChain(
        resolvedActions: List<AgentAction>,
        decision: Decision,
        frame: AgentFrame,
        afterFirst: UiSnapshot,
        session: LoopSession,
    ): StepResolution {
        val chainLimit = ActionParser.MAX_CHAIN_ACTIONS
        val truncatedTo = chainLimit.takeIf { resolvedActions.size > chainLimit }
        val boundedActions = resolvedActions.take(chainLimit)
        val expectedPackage = afterFirst.foregroundPackage
        val priorChain = mutableListOf<AgentAction>()
        val chainSummaries = mutableListOf<String>()
        var abortReason: String? = null

        for ((index, action) in boundedActions.withIndex()) {
            when (
                val outcome = runChainStep(
                    stepIndex = index,
                    action = action,
                    expectedPackage = expectedPackage,
                    afterFirst = afterFirst,
                    priorChain = priorChain,
                    chainSummaries = chainSummaries,
                    decision = decision,
                    session = session,
                )
            ) {
                ChainStepOutcome.Executed -> Unit
                is ChainStepOutcome.AbortAndReadback -> {
                    abortReason = outcome.reason
                    break
                }
                is ChainStepOutcome.ResolveStep -> return outcome.resolution
            }
        }

        session.lastActionSummary = ActionChaining.buildChainSummary(chainSummaries, abortReason, truncatedTo)
        feedback.notify(decision.thought.ifBlank { "已完成第${session.executed.size}步" }, FeedbackCategory.STEP_PROGRESS)
        return waitAndCheckStuck(frame, session)
    }

    private fun runChainStep(
        stepIndex: Int,
        action: AgentAction,
        expectedPackage: String,
        afterFirst: UiSnapshot,
        priorChain: MutableList<AgentAction>,
        chainSummaries: MutableList<String>,
        decision: Decision,
        session: LoopSession,
    ): ChainStepOutcome {
        if (stop.isStopped()) {
            return ChainStepOutcome.ResolveStep(
                StepResolution.Terminate(RunResult(STATUS_STOPPED, session.executed.size, actions = session.executed))
            )
        }
        val stepSnap = if (stepIndex == 0) afterFirst else observer.snapshot()
        val stepRisk = stepSnap.copy(suspiciousText = ActionChaining.textOf(action))
        checkRiskPause(stepRisk, session.executed)?.let {
            return ChainStepOutcome.ResolveStep(StepResolution.Terminate(it))
        }

        ActionChaining.checkMidChainTransition(stepIndex, action, expectedPackage, stepSnap, priorChain)?.let {
            return ChainStepOutcome.AbortAndReadback(it)
        }
        if (action == AgentAction.Finish) {
            return ChainStepOutcome.ResolveStep(StepResolution.Terminate(finishTask(decision, session.executed)))
        }

        evaluateGuardrails(action, stepSnap, session)?.let { guardResolution ->
            return handleGuardResolution(guardResolution, stepIndex, session)
        }

        val result = actuator.execute(action)
        if (!result.ok) {
            return ChainStepOutcome.ResolveStep(StepResolution.Terminate(failureResult(result, session.executed)))
        }

        session.guardBlocks = 0
        session.pendingGuardBlock = null
        session.guardrails.recordExecuted(action, result, stepSnap)
        session.executed += action
        priorChain += action
        chainSummaries += ActionChaining.buildExecutedSummary(action, result)
        if (stop.isStopped()) {
            return ChainStepOutcome.ResolveStep(
                StepResolution.Terminate(RunResult(STATUS_STOPPED, session.executed.size, actions = session.executed))
            )
        }
        return ChainStepOutcome.Executed
    }

    private fun handleGuardResolution(
        resolution: StepResolution,
        stepIndex: Int,
        session: LoopSession,
    ): ChainStepOutcome = when {
        resolution is StepResolution.Terminate -> ChainStepOutcome.ResolveStep(resolution)
        stepIndex == 0 -> ChainStepOutcome.ResolveStep(resolution)
        else -> ChainStepOutcome.AbortAndReadback(session.lastActionSummary.orEmpty())
    }

    private fun failureResult(result: ExecutionResult, executed: List<AgentAction>): RunResult {
        if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)
        val reason = result.reason.ifBlank { "执行失败" }
        feedback.notify("任务受阻：$reason", FeedbackCategory.ERROR)
        return RunResult(STATUS_BLOCKED_EXECUTION, executed.size, blockedReason = result.reason, actions = executed)
    }

    private fun waitAndCheckStuck(frame: AgentFrame, session: LoopSession): StepResolution {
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

    private fun riskPrompt(snapshot: UiSnapshot, reason: String): String = if (snapshot.incomingCall) {
        "检测到全屏来电界面，已暂停，请本人操作处理来电"
    } else {
        "检测到$reason，已暂停，请本人操作"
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
