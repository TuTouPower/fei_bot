package com.aifei.agent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAgentConfigTest {
    @Test
    fun `endpoint appends v1 path once`() {
        assertEquals("https://api.example.com/v1/chat/completions", AgentConfig.endpoint("https://api.example.com/", "/v1/chat/completions"))
        assertEquals("https://api.example.com/v1/chat/completions", AgentConfig.endpoint("https://api.example.com/v1", "/v1/chat/completions"))
    }

    @Test
    fun `validation requires model config and bounds`() {
        val base = AgentConfig(vlmBaseUrl = "https://api.example.com", vlmApiKey = "k", vlmModel = "m")
        assertEquals(null, base.validationError())
        assertEquals("缺少多模态模型配置", base.copy(vlmApiKey = "").validationError())
        assertEquals("步数上限需在 1..30", base.copy(maxSteps = 0).validationError())
        assertEquals("无变化阈值需在 1..8", base.copy(stuckThreshold = 9).validationError())
        assertEquals(AgentConfig.DEFAULT_CAPTURE_SHORT_SIDE, base.captureMaxShortSide)
        assertEquals(null, base.copy(captureMaxShortSide = 480).validationError())
        assertEquals(null, base.copy(captureMaxShortSide = 540).validationError())
        assertEquals(null, base.copy(captureMaxShortSide = 1080).validationError())
        assertTrue(base.copy(captureMaxShortSide = 479).validationError() != null)
        assertTrue(base.copy(captureMaxShortSide = 1081).validationError() != null)
    }

    @Test
    fun `history pruner drops expired and keeps newest within count`() {
        val now = 10_000L
        val records = listOf(
            TaskRecord("old", "old", "finished", createdAtMs = now - 10_001L),
            TaskRecord("a", "a", "finished", createdAtMs = now - 100L),
            TaskRecord("b", "b", "finished", createdAtMs = now - 50L),
            TaskRecord("future", "f", "finished", createdAtMs = now + 100L),
        )
        val kept = HistoryPruner.prune(records, now, maxAgeMs = 10_000L, maxCount = 2)
        assertEquals(listOf("future", "b"), kept.map { it.id })
    }

}
