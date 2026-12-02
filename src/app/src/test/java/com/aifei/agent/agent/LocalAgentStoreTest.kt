package com.aifei.agent.agent

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class LocalAgentStoreTest {
    private class FakeSecrets : SecretStore {
        val values = mutableMapOf<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) { values[key] = value }
    }

    @Test
    fun `config survives reload while api keys stay in the secret store`() {
        val context = RuntimeEnvironment.getApplication()
        val secrets = FakeSecrets()
        val store = LocalAgentStore(context, secrets)
        val config = AgentConfig(
            asrBaseUrl = "https://asr.example.com",
            asrApiKey = "asr-secret",
            asrModel = "whisper-1",
            vlmBaseUrl = "https://vlm.example.com",
            vlmApiKey = "vlm-secret",
            vlmModel = "vlm-1",
            maxSteps = 5,
        )
        store.saveConfig(config)

        assertEquals("asr-secret", secrets.values["asr_api_key"])
        assertEquals("vlm-secret", secrets.values["vlm_api_key"])
        val prefs = context.getSharedPreferences("local_agent", Context.MODE_PRIVATE)
        assertFalse(prefs.all.values.any { it == "asr-secret" || it == "vlm-secret" })
        assertEquals(config, store.loadConfig())
    }

    @Test
    fun `task history persists and is bounded by count and age`() {
        val context = RuntimeEnvironment.getApplication()
        val store = LocalAgentStore(context, FakeSecrets())
        val now = 100_000L
        val old = TaskRecord("old", "旧任务", "finished", createdAtMs = now - 31L * 24 * 60 * 60 * 1000)
        val fresh = TaskRecord("new", "新任务", "ask_user", createdAtMs = now)
        store.append(old, now)
        store.append(fresh, now)

        val records = store.loadRecords()
        assertEquals(listOf("new"), records.map { it.id })
        assertEquals("ask_user", records.first().status)
    }

    @Test
    fun `memory entries persist across reloads`() {
        val store = LocalAgentStore(RuntimeEnvironment.getApplication(), FakeSecrets())
        store.putMemory("偏好", "中文", 100L)
        assertEquals(mapOf("偏好" to "中文"), store.loadMemory())
    }

    @Test
    fun `screenshot cleanup removes expired files only`() {
        val store = LocalAgentStore(RuntimeEnvironment.getApplication(), FakeSecrets())
        val directory = store.screenshotDir()
        directory.mkdirs()
        val now = System.currentTimeMillis()
        val old = java.io.File(directory, "old.jpg").apply {
            createNewFile(); setLastModified(now - 8L * 24 * 60 * 60 * 1000)
        }
        val fresh = java.io.File(directory, "fresh.jpg").apply {
            createNewFile(); setLastModified(now - 1_000L)
        }
        assertEquals(1, store.cleanupScreenshots(now))
        assertFalse(old.exists())
        assertTrue(fresh.exists())
    }
}
