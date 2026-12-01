package com.aifei.agent.service

import com.aifei.agent.net.BackoffFailure
import com.aifei.agent.net.ConnectionPhase

internal data class SharingStatusText(
    val message: String,
    val detail: String? = null
)

internal object SharingStatusFormatter {
    fun connected(
        sentCount: Int,
        isThrottled: Boolean,
        lastSuccessTime: String?
    ): SharingStatusText {
        val message = if (isThrottled) {
            "已连接 · 画面静止节流中"
        } else {
            "已连接 · 正在共享"
        }
        val detail = buildString {
            append("已发送 ")
            append(sentCount)
            append(" 帧")
            if (!lastSuccessTime.isNullOrBlank()) {
                append(" · 最近上送 ")
                append(lastSuccessTime)
            }
        }
        return SharingStatusText(message = message, detail = detail)
    }

    fun failure(failure: BackoffFailure): SharingStatusText {
        val message = if (failure.phase == ConnectionPhase.ERROR) {
            "连接异常 · 持续重试中（第 ${failure.attempt} 次）"
        } else {
            "重连中（第 ${failure.attempt} 次）"
        }
        val delaySeconds = (failure.delayMs + 999L) / 1_000L
        val detail = "${delaySeconds}s 后重试 · ${failure.errorMessage}"
        return SharingStatusText(message = message, detail = detail)
    }
}
