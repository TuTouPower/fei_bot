package com.aifei.agent.service

import com.aifei.agent.net.BackoffFailure
import com.aifei.agent.net.ConnectionPhase
import org.junit.Assert.assertEquals
import org.junit.Test

class SharingStatusFormatterTest {

    @Test
    fun `connected formatter reflects active and throttled states`() {
        val active = SharingStatusFormatter.connected(
            sentCount = 5,
            isThrottled = false,
            lastSuccessTime = "12:00:01"
        )
        assertEquals("已连接 · 正在共享", active.message)
        assertEquals("已发送 5 帧 · 最近上送 12:00:01", active.detail)

        val throttled = SharingStatusFormatter.connected(
            sentCount = 6,
            isThrottled = true,
            lastSuccessTime = "12:00:05"
        )
        assertEquals("已连接 · 画面静止节流中", throttled.message)
        assertEquals("已发送 6 帧 · 最近上送 12:00:05", throttled.detail)
    }

    @Test
    fun `failure formatter distinguishes reconnecting and error phases`() {
        val reconnecting = SharingStatusFormatter.failure(
            BackoffFailure(
                attempt = 2,
                delayMs = 2_000L,
                phase = ConnectionPhase.RECONNECTING,
                errorMessage = "timeout"
            )
        )
        assertEquals("重连中（第 2 次）", reconnecting.message)
        assertEquals("2s 后重试 · timeout", reconnecting.detail)

        val error = SharingStatusFormatter.failure(
            BackoffFailure(
                attempt = 4,
                delayMs = 8_000L,
                phase = ConnectionPhase.ERROR,
                errorMessage = "HTTP 503"
            )
        )
        assertEquals("连接异常 · 持续重试中（第 4 次）", error.message)
        assertEquals("8s 后重试 · HTTP 503", error.detail)
    }

    @Test
    fun `connected formatter omits last success time when unavailable`() {
        val active = SharingStatusFormatter.connected(
            sentCount = 5,
            isThrottled = false,
            lastSuccessTime = null
        )

        assertEquals("已连接 · 正在共享", active.message)
        assertEquals("已发送 5 帧", active.detail)
    }
}
