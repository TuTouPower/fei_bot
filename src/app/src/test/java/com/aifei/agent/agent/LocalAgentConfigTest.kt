package com.aifei.agent.agent

import java.io.File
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

    @Test
    fun `screenshot cleanup only removes files past the age window`() {
        val now = System.currentTimeMillis()
        val dir = File(System.getProperty("java.io.tmpdir"), "aifei_cleanup_${System.nanoTime()}")
        dir.mkdirs()
        val old = File(dir, "old.jpg").apply { createNewFile(); setLastModified(now - 8 * 24 * 60 * 60 * 1000L) }
        val fresh = File(dir, "fresh.jpg").apply { createNewFile(); setLastModified(now - 1_000L) }
        val expired = ScreenshotCleanup.expired(dir.listFiles()?.asSequence().orEmpty(), now, 7 * 24 * 60 * 60 * 1000L)
        assertEquals(listOf(old), expired)
        assertTrue(fresh !in expired)
        old.delete(); fresh.delete(); dir.delete()
    }
}
