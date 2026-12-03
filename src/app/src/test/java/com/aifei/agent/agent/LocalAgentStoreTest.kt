package com.aifei.agent.agent

import org.junit.Assert.assertEquals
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

}
