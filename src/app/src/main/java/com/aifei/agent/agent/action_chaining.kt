package com.aifei.agent.agent

/**
 * 确定性多步动作连发辅助规则：
 * - 单轮连发最多执行 MAX_CHAIN_ACTIONS 步，超出由调用方截断；
 * - 第 2 步起实时复检前台包名是否跳变，以及 `Type` 动作前是否已有聚焦输入框或前序点击；
 * - 统一动作摘要与风险/文本提取，供 Runtime 与 VLM 观察上下文复用。
 */
internal object ActionChaining {

    fun checkMidChainTransition(
        stepIndex: Int,
        action: AgentAction,
        expectedPackage: String,
        snapshot: UiSnapshot,
        priorActions: List<AgentAction>,
    ): String? {
        if (stepIndex <= 0) return null
        if (snapshot.foregroundPackage != expectedPackage) {
            val current = snapshot.foregroundPackage.ifBlank { "未知" }
            return "连发第 ${stepIndex + 1} 步前中止：前台从 $expectedPackage 切换为 $current，已重新取帧决策"
        }
        if (action is AgentAction.Type && !isTypeTargetReady(snapshot, priorActions)) {
            return "连发第 ${stepIndex + 1} 步前中止：输入框未获得聚焦，已重新取帧决策"
        }
        return null
    }

    fun isTypeTargetReady(snapshot: UiSnapshot, priorActions: List<AgentAction>): Boolean {
        if (snapshot.editableFields.isNotEmpty()) {
            return snapshot.editableFields.any { it.focused }
        }
        val lastMeaningful = priorActions.lastOrNull { it !is AgentAction.Wait } ?: return false
        return lastMeaningful is AgentAction.Tap ||
            lastMeaningful is AgentAction.LongPress ||
            lastMeaningful is AgentAction.Type
    }

    fun buildChainSummary(
        executedSummaries: List<String>,
        abortReason: String? = null,
        truncatedTo: Int? = null,
    ): String {
        val base = executedSummaries.joinToString("；")
        val note = when {
            abortReason != null -> abortReason
            truncatedTo != null -> "连发动作超出上限，仅执行前 $truncatedTo 步"
            else -> null
        }
        return when {
            base.isBlank() -> note.orEmpty()
            note.isNullOrBlank() -> base
            else -> "$base；$note"
        }
    }

    fun textOf(action: AgentAction): String = when (action) {
        is AgentAction.Type -> action.text
        is AgentAction.Key -> action.combo
        is AgentAction.Launch -> action.packageName
        else -> ""
    }

    fun formatAction(action: AgentAction): String = when (action) {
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

    fun buildExecutedSummary(action: AgentAction, result: ExecutionResult): String = when {
        action is AgentAction.Type && !result.textCommitted ->
            "${formatAction(action)} 未确认上屏（${result.reason.ifBlank { "目标输入框可能未填入" }}）"
        else -> "${formatAction(action)} 已执行"
    }
}
