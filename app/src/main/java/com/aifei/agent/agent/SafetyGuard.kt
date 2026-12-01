package com.aifei.agent.agent

import com.aifei.agent.model.ActionType
import com.aifei.agent.model.AgentDecision
import com.aifei.agent.model.ScreenSnapshot

/**
 * Elderly-safety guard before executing clicks/inputs on payment, password, or destructive screens.
 */
object SafetyGuard {

    private val highRiskKeywords = listOf(
        "确认支付", "立即支付", "付款", "去支付", "转账", "输入密码", "支付密码",
        "免密支付", "立即购买", "确认下单", "发红包", "提现", "注销账号",
        "永久删除", "清空聊天", "恢复出厂", "卸载", "同意授权"
    )

    fun evaluateRisk(decision: AgentDecision, snapshot: ScreenSnapshot): String? {
        if (decision.action != ActionType.TAP &&
            decision.action != ActionType.LONG_PRESS &&
            decision.action != ActionType.INPUT_TEXT
        ) {
            return null
        }

        if (decision.riskWarning.isNotBlank()) {
            return decision.riskWarning
        }

        // Check nodes near the target coordinate first, then full screen warning words.
        val nearTarget = snapshot.uiNodes.filter { node ->
            kotlin.math.abs(node.nx - decision.nx) <= 140 &&
                kotlin.math.abs(node.ny - decision.ny) <= 90
        }
        for (node in nearTarget) {
            val hit = highRiskKeywords.firstOrNull { node.label.contains(it) }
            if (hit != null) {
                return "即将点击敏感按钮「${node.label}」，涉及「$hit」，请您确认是否继续？"
            }
        }

        val thoughtHit = highRiskKeywords.firstOrNull {
            decision.thought.contains(it) || decision.text.contains(it)
        }
        if (thoughtHit != null) {
            return "当前操作涉及敏感动作（$thoughtHit），请您确认后继续。"
        }

        return null
    }
}
