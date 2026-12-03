package com.aifei.agent.agent

internal data class UiSnapshot(
    val foregroundPackage: String,
    val locked: Boolean = false,
    val secureFrame: Boolean = false,
    val passwordField: Boolean = false,
    val suspiciousText: String = "",
    val allowedPackage: Boolean = true,
    val incomingCall: Boolean = false,
    val callBannerRegions: List<NormalizedRect> = emptyList(),
    val editableFields: List<EditableFieldState> = emptyList(),
    val clickableTargets: List<ClickableTarget> = emptyList(),
)

internal enum class RiskVerdict { ALLOW, PAUSE }

/** Hard safety gate: never emit an input action when any protected condition holds. */
internal object RiskGuard {
    private val HIGH_RISK_KEYWORDS = listOf("支付", "转账", "密码", "删除", "付款")

    fun reason(snapshot: UiSnapshot): String? = when {
        snapshot.incomingCall -> "全屏来电界面"
        snapshot.locked -> "设备已锁定"
        snapshot.secureFrame -> "受保护黑屏帧（FLAG_SECURE）"
        snapshot.passwordField -> "检测到密码输入框"
        !snapshot.allowedPackage -> "前台不在允许清单：${snapshot.foregroundPackage}"
        HIGH_RISK_KEYWORDS.any { snapshot.suspiciousText.contains(it) } -> "动作含高风险关键词"
        else -> null
    }

    fun evaluate(snapshot: UiSnapshot): RiskVerdict =
        if (reason(snapshot) == null) RiskVerdict.ALLOW else RiskVerdict.PAUSE
}
