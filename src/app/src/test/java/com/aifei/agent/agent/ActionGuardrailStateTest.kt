package com.aifei.agent.agent

import org.junit.Assert.assertTrue
import org.junit.Test

class ActionGuardrailStateTest {
    @Test
    fun `self-app allows home while blocking long press, swipe, key and self-launch`() {
        val selfGuard = ActionGuardrailState()
        val selfSnap = UiSnapshot(AgentPackages.SELF_APP, allowedPackage = true)
        assertTrue(selfGuard.evaluateBeforeExecute(AgentAction.Home, selfSnap) is GuardOutcome.Allow)
        assertTrue(selfGuard.evaluateBeforeExecute(AgentAction.LongPress(100, 200), selfSnap) is GuardOutcome.BlockRecoverable)
        assertTrue(selfGuard.evaluateBeforeExecute(AgentAction.Swipe(100, 500, 100, 200, 300), selfSnap) is GuardOutcome.BlockRecoverable)
        assertTrue(selfGuard.evaluateBeforeExecute(AgentAction.Key("enter"), selfSnap) is GuardOutcome.BlockRecoverable)
        assertTrue(selfGuard.evaluateBeforeExecute(AgentAction.Launch(AgentPackages.SELF_APP), selfSnap) is GuardOutcome.BlockRecoverable)
        assertTrue(selfGuard.evaluateBeforeExecute(AgentAction.Launch("aifei://wake"), selfSnap) is GuardOutcome.BlockRecoverable)
    }

    @Test
    fun `pre-send gate blocks multi-field empty target, enter key, shifted send label, uncommitted text and viewId send while allowing normal labeled buttons`() {
        val guard = ActionGuardrailState()
        val multiFieldSnap = UiSnapshot(
            foregroundPackage = "com.sankuai.meituan",
            allowedPackage = true,
            editableFields = listOf(
                EditableFieldState("张三", focused = false, bounds = NormalizedRect(60, 200, 800, 280)),
                EditableFieldState("", focused = true, bounds = NormalizedRect(60, 320, 800, 400)),
            ),
            clickableTargets = listOf(ClickableTarget("提交", NormalizedRect(700, 800, 950, 900))),
        )
        guard.recordExecuted(AgentAction.Type("备注少辣"), ExecutionResult(true), multiFieldSnap)
        val multiBlocked = guard.evaluateBeforeExecute(AgentAction.Tap(800, 850), multiFieldSnap)
        assertTrue(multiBlocked is GuardOutcome.BlockRecoverable)
        assertTrue((multiBlocked as GuardOutcome.BlockRecoverable).reason.contains("未上屏"))

        val keyBlocked = guard.evaluateBeforeExecute(AgentAction.Key("enter"), multiFieldSnap)
        assertTrue(keyBlocked is GuardOutcome.BlockRecoverable)

        val mixedGuard = ActionGuardrailState()
        val cityButton = ClickableTarget("选择城市", NormalizedRect(100, 400, 350, 480))
        val citySnap = UiSnapshot(
            foregroundPackage = "com.sankuai.meituan",
            allowedPackage = true,
            clickableTargets = listOf(cityButton),
        )
        mixedGuard.recordExecuted(AgentAction.Type("奶茶"), ExecutionResult(true), citySnap)
        assertTrue(mixedGuard.evaluateBeforeExecute(AgentAction.Tap(200, 440), citySnap) is GuardOutcome.Allow)
        mixedGuard.recordExecuted(AgentAction.Tap(200, 440), ExecutionResult(true), citySnap)
        assertTrue(
            "Type 后普通带文字按钮二次点击不得误判为重复发送",
            mixedGuard.evaluateBeforeExecute(AgentAction.Tap(200, 440), citySnap) is GuardOutcome.Allow,
        )

        val shiftedGuard = ActionGuardrailState()
        val sendBeforeImeClose = ClickableTarget("发送", NormalizedRect(820, 500, 960, 570))
        val sendAfterImeClose = ClickableTarget("发送", NormalizedRect(820, 880, 960, 950))
        val snapBefore = UiSnapshot(
            foregroundPackage = "com.tencent.mm",
            allowedPackage = true,
            editableFields = listOf(EditableFieldState("你好", focused = true)),
            clickableTargets = listOf(sendBeforeImeClose),
        )
        val snapAfter = snapBefore.copy(
            editableFields = listOf(EditableFieldState("", focused = true)),
            clickableTargets = listOf(sendAfterImeClose),
        )
        shiftedGuard.recordExecuted(AgentAction.Tap(890, 535), ExecutionResult(true), snapBefore)
        assertTrue(
            "发送按钮因键盘收起纵坐标位移后仍须凭同一发送标签拦截重复点击",
            shiftedGuard.evaluateBeforeExecute(AgentAction.Tap(890, 915), snapAfter) is GuardOutcome.BlockRecoverable,
        )

        val iconViewIdGuard = ActionGuardrailState()
        val iconSendTarget = ClickableTarget("", NormalizedRect(840, 880, 960, 950), viewId = "com.tencent.mm:id/btn_send")
        val iconSnap = UiSnapshot(
            foregroundPackage = "com.tencent.mm",
            allowedPackage = true,
            clickableTargets = listOf(iconSendTarget),
        )
        iconViewIdGuard.recordExecuted(
            AgentAction.Type("你好"),
            ExecutionResult(ok = true, reason = "写入未确认", textCommitted = false),
            iconSnap,
        )
        val uncommittedOutcome = iconViewIdGuard.evaluateBeforeExecute(AgentAction.Tap(900, 915), iconSnap)
        assertTrue(uncommittedOutcome is GuardOutcome.BlockRecoverable)
        assertTrue((uncommittedOutcome as GuardOutcome.BlockRecoverable).reason.contains("未上屏"))
    }
}
