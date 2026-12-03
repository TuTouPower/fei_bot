package com.aifei.agent.agent

import kotlin.math.hypot

/** 归一化屏幕矩形区域（0..1000 坐标系）。 */
internal data class NormalizedRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val area: Int
        get() = (right - left).coerceAtLeast(0) * (bottom - top).coerceAtLeast(0)

    fun contains(x: Int, y: Int, margin: Int = 0): Boolean =
        x in (left - margin)..(right + margin) && y in (top - margin)..(bottom + margin)

    fun intersectsSegment(x1: Int, y1: Int, x2: Int, y2: Int): Boolean {
        if (contains(x1, y1) || contains(x2, y2)) return true
        val dx = (x2 - x1).toDouble()
        val dy = (y2 - y1).toDouble()
        var range = 0.0 to 1.0
        val axes = arrayOf(
            -dx to (x1 - left).toDouble(),
            dx to (right - x1).toDouble(),
            -dy to (y1 - top).toDouble(),
            dy to (bottom - y1).toDouble(),
        )
        for ((p, q) in axes) {
            range = clipLiangBarskyAxis(p, q, range.first, range.second) ?: return false
        }
        return range.first <= range.second
    }

    private fun clipLiangBarskyAxis(
        p: Double,
        q: Double,
        t0: Double,
        t1: Double,
    ): Pair<Double, Double>? {
        if (p == 0.0) return if (q < 0.0) null else t0 to t1
        val r = q / p
        val nextT0 = if (p < 0.0) maxOf(t0, r) else t0
        val nextT1 = if (p > 0.0) minOf(t1, r) else t1
        return if (nextT0 > nextT1) null else nextT0 to nextT1
    }

    override fun toString(): String = "($left,$top)-($right,$bottom)"
}

/** 活动窗口中单个可编辑输入框的实际文本（已排除 placeholder/hint）与焦点状态。 */
internal data class EditableFieldState(
    val text: String,
    val focused: Boolean = false,
    val bounds: NormalizedRect? = null,
)

/** 活动窗口中可点击控件摘要，用于识别发送/提交/发布类按钮及坐标归属。 */
internal data class ClickableTarget(
    val label: String,
    val bounds: NormalizedRect,
    val viewId: String = "",
)

/** 执行前安全门禁判定结果。 */
internal sealed class GuardOutcome {
    object Allow : GuardOutcome()

    /** 来电横幅等高风险即时阻断，立即暂停任务。 */
    data class BlockRiskImmediate(
        val reason: String,
        val feedbackMessage: String,
    ) : GuardOutcome()

    /** 可恢复门禁拦截（如自身界面防自噬、未上屏防误发、防重复发送），向模型反馈原因供改写或达阈值中止。 */
    data class BlockRecoverable(
        val terminalStatus: String,
        val reason: String,
        val feedbackMessage: String,
    ) : GuardOutcome()
}

internal data class TypeAttemptState(
    val text: String,
    val committed: Boolean,
    val failureReason: String = "",
)

internal data class SubmittedTarget(
    val x: Int,
    val y: Int,
    val label: String,
    val bounds: NormalizedRect?,
    val explicitSendLabel: Boolean,
)

/**
 * 端侧执行前防呆状态机：
 * 1. 禁止点击或划入顶栏来电悬浮横幅；
 * 2. 前台在本助手自身界面时仅允许 home / 切往目标应用 / finish，拦截自点与自填；
 * 3. 发送/提交/发布前校验文本是否真正上屏；
 * 4. 拦截紧邻上一轮同一发送按钮（含无文字图标短窗同坐标与软键盘收起后的同标签按钮）的连续重复点击。
 */
internal class ActionGuardrailState {
    private var lastTypeAttempt: TypeAttemptState? = null
    private var lastSubmittedTarget: SubmittedTarget? = null
    private var lastExecutedAction: AgentAction? = null

    fun evaluateBeforeExecute(action: AgentAction, snapshot: UiSnapshot): GuardOutcome {
        if (snapshot.callBannerRegions.isNotEmpty() && targetsAnyRegion(action, snapshot.callBannerRegions)) {
            return GuardOutcome.BlockRiskImmediate(
                reason = "禁止点击顶栏来电悬浮横幅区域",
                feedbackMessage = "检测到动作指向顶栏来电悬浮横幅，已暂停，请本人操作",
            )
        }
        if (AgentPackages.isSelfPackage(snapshot.foregroundPackage) && !isAllowedOnSelfApp(action)) {
            return GuardOutcome.BlockRecoverable(
                terminalStatus = LocalAgentRuntime.STATUS_BLOCKED_RISK,
                reason = "禁止对本助手自身界面执行点击或输入动作",
                feedbackMessage = "已拦截对本助手自身界面的动作：禁止操作自身按钮或设置项，仅允许 home 回桌面或 launch 切往目标应用",
            )
        }

        val tapCoords = tapCoordinatesOf(action)
        val matchedTarget = tapCoords?.let { (x, y) ->
            findMatchedClickableTarget(x, y, snapshot.clickableTargets)
        }

        if (isDuplicateSendAttempt(action, tapCoords, matchedTarget)) {
            return GuardOutcome.BlockRecoverable(
                terminalStatus = LocalAgentRuntime.STATUS_BLOCKED_DECISION,
                reason = "拦截重复点击同一发送目标，防止重复发送",
                feedbackMessage = "已拦截重复点击同一发送按钮，请核对页面是否已发送或结束任务",
            )
        }

        if (isSendLikeAttempt(action, tapCoords, matchedTarget, snapshot)) {
            verifyTextBeforeSend(snapshot, lastTypeAttempt)?.let { failureReason ->
                return GuardOutcome.BlockRecoverable(
                    terminalStatus = LocalAgentRuntime.STATUS_BLOCKED_DECISION,
                    reason = failureReason,
                    feedbackMessage = failureReason,
                )
            }
        }
        return GuardOutcome.Allow
    }

    fun recordExecuted(action: AgentAction, result: ExecutionResult, snapshotAtExecution: UiSnapshot) {
        when (action) {
            is AgentAction.Type -> recordTypeExecuted(action, result)
            is AgentAction.Tap, is AgentAction.LongPress -> recordTapExecuted(action, snapshotAtExecution)
            is AgentAction.Key -> recordKeyExecuted(action.combo)
            is AgentAction.Wait -> Unit
            is AgentAction.Swipe, is AgentAction.Launch, is AgentAction.Home, is AgentAction.Back, is AgentAction.Finish -> {
                lastSubmittedTarget = null
                lastTypeAttempt = null
            }
        }
        lastExecutedAction = action
    }

    fun describeTypeWarningIfUnlanded(snapshot: UiSnapshot): String? {
        val attempt = lastTypeAttempt ?: return null
        if (lastExecutedAction !is AgentAction.Type) return null
        return verifyTextBeforeSend(snapshot, attempt)
    }

    private fun recordTypeExecuted(action: AgentAction.Type, result: ExecutionResult) {
        lastTypeAttempt = TypeAttemptState(
            text = action.text,
            committed = result.ok && result.textCommitted,
            failureReason = result.reason,
        )
        lastSubmittedTarget = null
    }

    private fun recordTapExecuted(action: AgentAction, snapshot: UiSnapshot) {
        val (x, y) = tapCoordinatesOf(action) ?: return
        val matchedTarget = findMatchedClickableTarget(x, y, snapshot.clickableTargets)
        val hitsEditable = hitsAnyEditable(x, y, snapshot.editableFields)
        val explicitSend = isExplicitSend(matchedTarget)
        val confirmAfterType = isConfirmAfterType(matchedTarget)
        val postTypeIconTap = isPostTypeUnlabeledTap(matchedTarget, hitsEditable)

        lastSubmittedTarget = if (explicitSend || confirmAfterType || postTypeIconTap) {
            SubmittedTarget(
                x = x,
                y = y,
                label = matchedTarget?.label.orEmpty(),
                bounds = matchedTarget?.bounds,
                explicitSendLabel = explicitSend || confirmAfterType,
            )
        } else {
            null
        }
    }

    private fun recordKeyExecuted(combo: String) {
        val normalized = combo.trim().lowercase()
        lastSubmittedTarget = if (normalized in SUBMIT_KEY_COMBOS && lastTypeAttempt != null) {
            SubmittedTarget(x = -1, y = -1, label = normalized, bounds = null, explicitSendLabel = true)
        } else {
            null
        }
    }

    private fun isExplicitSend(target: ClickableTarget?): Boolean =
        target != null && isExplicitSendTarget(target)

    private fun isConfirmAfterType(target: ClickableTarget?): Boolean =
        target != null && isConfirmTarget(target) && lastTypeAttempt != null

    private fun isPostTypeUnlabeledTap(target: ClickableTarget?, hitsEditable: Boolean): Boolean =
        lastExecutedAction is AgentAction.Type &&
            !hitsEditable &&
            (target == null || target.label.isBlank())

    private fun isDuplicateSendAttempt(
        action: AgentAction,
        tapCoords: Pair<Int, Int>?,
        matchedTarget: ClickableTarget?,
    ): Boolean {
        val prev = lastSubmittedTarget ?: return false
        if (action is AgentAction.Key) {
            return prev.x < 0 && action.combo.trim().lowercase() in SUBMIT_KEY_COMBOS
        }
        val (x, y) = tapCoords ?: return false
        if (prev.x < 0 || prev.y < 0) return false
        if (isSameExplicitSendLabel(matchedTarget, prev)) return true
        if (prev.bounds?.contains(x, y, margin = TARGET_MATCH_MARGIN) == true) return true
        return hypot((x - prev.x).toDouble(), (y - prev.y).toDouble()) <= SAME_COORDINATE_RADIUS
    }

    private fun isSameExplicitSendLabel(current: ClickableTarget?, prev: SubmittedTarget): Boolean {
        if (!prev.explicitSendLabel || current == null) return false
        val currentLabel = current.label.trim()
        val prevLabel = prev.label.trim()
        return currentLabel.isNotEmpty() && currentLabel.equals(prevLabel, ignoreCase = true)
    }

    private fun isSendLikeAttempt(
        action: AgentAction,
        tapCoords: Pair<Int, Int>?,
        matchedTarget: ClickableTarget?,
        snapshot: UiSnapshot,
    ): Boolean {
        if (action is AgentAction.Key) {
            return action.combo.trim().lowercase() in SUBMIT_KEY_COMBOS && lastTypeAttempt != null
        }
        val (x, y) = tapCoords ?: return false
        if (hitsAnyEditable(x, y, snapshot.editableFields)) return false
        return isExplicitSend(matchedTarget) || isConfirmAfterType(matchedTarget)
    }

    companion object {
        private const val HIT_SLOP = 4
        private const val TARGET_MATCH_MARGIN = 20
        private const val SAME_COORDINATE_RADIUS = 40.0

        private val SUBMIT_KEY_COMBOS = setOf("enter", "return", "send", "done", "go", "search")

        private val EXPLICIT_SEND_EXACT = setOf(
            "发送", "提交", "发布", "发表", "立即发送", "立即发布",
            "确认发送", "确认提交", "提交订单", "提交表单", "提交网页表单",
            "发送消息", "send", "submit", "publish", "post",
        )
        private val EXPLICIT_SEND_EXCLUDED = setOf("已发送", "已提交", "已发布", "发送记录", "发送失败")
        private val EXPLICIT_SEND_TOKENS = listOf("发送", "提交", "发布", "发表", "send", "submit", "publish")
        private val SEND_VIEW_ID_REGEX = Regex("(^|_)(send|submit|publish)(_|$)")
        private val CONFIRM_EXACT = setOf("确认", "确定", "完成", "搜索", "评论", "回复", "confirm", "done", "search")

        internal fun isAllowedOnSelfApp(action: AgentAction): Boolean = when (action) {
            AgentAction.Home, AgentAction.Finish -> true
            is AgentAction.Launch -> !AgentPackages.isSelfLaunchTarget(action.packageName)
            else -> false
        }

        internal fun targetsAnyRegion(action: AgentAction, regions: List<NormalizedRect>): Boolean = when (action) {
            is AgentAction.Tap -> regions.any { it.contains(action.x, action.y) }
            is AgentAction.LongPress -> regions.any { it.contains(action.x, action.y) }
            is AgentAction.Swipe -> regions.any { it.intersectsSegment(action.x1, action.y1, action.x2, action.y2) }
            else -> false
        }

        private fun tapCoordinatesOf(action: AgentAction): Pair<Int, Int>? = when (action) {
            is AgentAction.Tap -> action.x to action.y
            is AgentAction.LongPress -> action.x to action.y
            else -> null
        }

        private fun findMatchedClickableTarget(
            x: Int,
            y: Int,
            targets: List<ClickableTarget>,
        ): ClickableTarget? = targets
            .filter { it.bounds.contains(x, y, margin = HIT_SLOP) }
            .minByOrNull { it.bounds.area }

        private fun hitsAnyEditable(x: Int, y: Int, fields: List<EditableFieldState>): Boolean =
            fields.any { it.bounds?.contains(x, y, margin = HIT_SLOP) == true }

        private fun isExplicitSendTarget(target: ClickableTarget): Boolean {
            val clean = target.label.trim().lowercase()
            if (clean in EXPLICIT_SEND_EXACT) return true
            if (clean.isNotEmpty() && clean !in EXPLICIT_SEND_EXCLUDED && clean.length <= 12) {
                if (EXPLICIT_SEND_TOKENS.any { clean.contains(it) }) return true
            }
            val idTail = target.viewId.substringAfterLast('/').lowercase()
            return idTail.isNotEmpty() && SEND_VIEW_ID_REGEX.containsMatchIn(idTail)
        }

        private fun isConfirmTarget(target: ClickableTarget): Boolean =
            target.label.trim().lowercase() in CONFIRM_EXACT

        internal fun verifyTextBeforeSend(snapshot: UiSnapshot, attempt: TypeAttemptState?): String? {
            if (attempt != null && !attempt.committed) {
                val detail = attempt.failureReason.ifBlank { "执行器未确认上屏" }
                return "发送前检查失败：上一轮文本输入未上屏（$detail），请先重新输入确认上屏"
            }
            if (snapshot.editableFields.isEmpty()) return null

            val focused = snapshot.editableFields.firstOrNull { it.focused }
            if (focused != null) return verifyFocusedField(focused, attempt)
            return verifyUnfocusedFields(snapshot.editableFields, attempt)
        }

        private fun verifyFocusedField(focused: EditableFieldState, attempt: TypeAttemptState?): String? {
            if (focused.text.isBlank()) return "发送前检查失败：文本未上屏，当前输入框仍为空"
            if (attempt != null && !textMatches(focused.text, attempt.text)) {
                return "发送前检查失败：文本未上屏，当前输入框内容未包含待输入文本"
            }
            return null
        }

        private fun verifyUnfocusedFields(fields: List<EditableFieldState>, attempt: TypeAttemptState?): String? {
            if (attempt != null && fields.none { textMatches(it.text, attempt.text) }) {
                return "发送前检查失败：文本未上屏，目标输入框为空或未匹配待输入内容"
            }
            if (attempt == null && fields.all { it.text.isBlank() }) {
                return "发送前检查失败：文本未上屏，目标输入框仍为空"
            }
            return null
        }

        private fun textMatches(fieldText: String, typedText: String): Boolean {
            val normalizedTyped = typedText.replace(Regex("\\s+"), "")
            if (normalizedTyped.isEmpty()) return fieldText.isNotBlank()
            val normalizedField = fieldText.replace(Regex("\\s+"), "")
            return normalizedField.contains(normalizedTyped, ignoreCase = true)
        }
    }
}
