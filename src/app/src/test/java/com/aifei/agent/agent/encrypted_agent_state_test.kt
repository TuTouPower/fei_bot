package com.aifei.agent.agent

import android.content.Context
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class EncryptedAgentStateTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val legacy get() = context.getSharedPreferences("local_agent", Context.MODE_PRIVATE)

    @Test
    fun `existing plaintext state is retired only after a single committed snapshot`() {
        val secrets = InMemorySecretStore()
        legacy.edit()
            .putString("vlm_model", "private-model")
            .putString("task_records", """[{"id":"old","goal":"private goal","status":"finished","reply":"","steps":0,"createdAtMs":1000}]""")
            .putString("user_memory", """{"profile":"private memory"}""")
            .commit()

        val store = LocalAgentStore(context, secrets)
        assertEquals("private-model", store.loadConfig().vlmModel)
        assertEquals("private goal", store.loadRecords().single().goal)
        assertEquals("private memory", store.loadMemory()["profile"])
        assertFalse(legacy.contains("vlm_model"))
        assertFalse(legacy.contains("task_records"))
        assertFalse(legacy.contains("user_memory"))
        assertEquals("private goal", LocalAgentStore(context, secrets).loadRecords().single().goal)
    }

    @Test
    fun `invalid legacy history cannot be overwritten by appending a task`() {
        val damaged = "{unreadable history"
        legacy.edit().putString("task_records", damaged).commit()
        val store = LocalAgentStore(context, InMemorySecretStore())
        assertThrows(Exception::class.java) {
            store.append(TaskRecord("new", "goal", "finished", createdAtMs = 1000), 1000)
        }
        assertEquals(damaged, legacy.getString("task_records", null))
    }

    @Test
    fun `invalid legacy memory cannot be overwritten by storing a preference`() {
        val damaged = """{"profile":{}}"""
        legacy.edit().putString("user_memory", damaged).commit()
        val store = LocalAgentStore(context, InMemorySecretStore())
        assertThrows(Exception::class.java) { store.putMemory("name", "value") }
        assertEquals(damaged, legacy.getString("user_memory", null))
    }

    @Test
    fun `configuration task history and memory never reappear in ordinary preferences`() {
        val store = LocalAgentStore(context, InMemorySecretStore())
        store.saveConfig(AgentConfig(vlmModel = "private-model"))
        store.append(TaskRecord("id", "private goal", "finished", createdAtMs = 1000), 1000)
        store.putMemory("profile", "private memory")
        assertTrue(legacy.all.isEmpty())
    }
    @Test
    fun `one snapshot includes complete config secrets and retained data`() {
        val secrets = InMemorySecretStore()
        val store = LocalAgentStore(context, secrets)
        val config = AgentConfig(
            vlmBaseUrl = "https://vlm.example.com",
            vlmApiKey = "vlm-secret",
            hidToken = "hid-secret",
            vlmModel = "private-model",
        )
        store.saveConfig(config)
        store.append(TaskRecord("test", "private task", "finished", createdAtMs = 20), 20)
        store.putMemory("language", "中文")
        val restored = LocalAgentStore(context, secrets)
        assertEquals(config, restored.loadConfig())
        assertEquals("private task", restored.loadRecords().single().goal)
        assertEquals(mapOf("language" to "中文"), restored.loadMemory())
        assertEquals(setOf(LocalAgentStore.STATE), secrets.values.keys)
    }

    @Test
    fun `migration failure preserves plaintext source for a retry`() {
        legacy.edit().putString("vlm_model", "before").commit()
        val broken = object : SecretStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) = error("injected write failure")
        }
        assertThrows(IllegalStateException::class.java) {
            LocalAgentStore(context, broken).loadConfig()
        }
        assertEquals("before", legacy.getString("vlm_model", null))
        assertEquals("before", LocalAgentStore(context, InMemorySecretStore()).loadConfig().vlmModel)
    }


    @Test
    fun `legacy settings secrets and pairing migrate together`() {
        val secrets = InMemorySecretStore()
        secrets.write("hid_token", "legacy-hid-token")
        legacy.edit().putString("scope_mode", "DEV_TEST").commit()
        val pairingPrefs = context.getSharedPreferences("screen_receiver", Context.MODE_PRIVATE)
        val certificate = checkNotNull(javaClass.getResourceAsStream("/share_test_cert.pem"))
            .bufferedReader().use { it.readText() }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32))
        val pairing = JSONObject()
            .put("url", "https://192.168.0.1:8443/frame")
            .put("token", token)
            .put("certificate", certificate)
            .toString()
        pairingPrefs.edit().putString("pairing", pairing).putInt("self_heal_attempts", 2).commit()
        val store = LocalAgentStore(context, secrets)

        assertEquals("legacy-hid-token", store.loadConfig().hidToken)
        assertEquals(AgentScopeMode.DEV_TEST, store.loadConfig().scopeMode)
        assertEquals(pairing, store.loadPairing())
        assertFalse(pairingPrefs.contains("pairing"))
        assertEquals(2, pairingPrefs.getInt("self_heal_attempts", -1))
    }

    @Test
    fun `malformed pairing stops migration and preserves old preferences`() {
        val pairingPrefs = context.getSharedPreferences("screen_receiver", Context.MODE_PRIVATE)
        pairingPrefs.edit().putString("pairing", "broken").commit()
        legacy.edit().putString("vlm_model", "before").commit()
        val secrets = InMemorySecretStore()

        assertThrows(Exception::class.java) { LocalAgentStore(context, secrets).loadConfig() }

        assertTrue(secrets.values.isEmpty())
        assertEquals("broken", pairingPrefs.getString("pairing", ""))
        assertEquals("before", legacy.getString("vlm_model", ""))
    }

    @Test
    fun `portable backup verifies before replacing present data`() {
        val source = LocalAgentStore(context, InMemorySecretStore())
        source.saveConfig(AgentConfig(vlmModel = "old model", hidToken = "private token"))
        source.append(TaskRecord("test", "private task", "finished", createdAtMs = 50), 50)
        source.putMemory("profile", "private memory")
        val passphrase = "fixture backup passphrase".toCharArray()
        val backup = source.exportBackup(passphrase)
        assertFalse(backup.contains("private"))
        val target = LocalAgentStore(context, InMemorySecretStore())
        target.saveConfig(AgentConfig(vlmModel = "current model"))
        assertThrows(IllegalArgumentException::class.java) {
            target.restoreBackup(backup, "wrong backup passphrase".toCharArray())
        }
        assertEquals("current model", target.loadConfig().vlmModel)
        val tampered = JSONObject(backup)
        val cryptogram = Base64.getDecoder().decode(tampered.getString("payload"))
        cryptogram[cryptogram.lastIndex] = (cryptogram.last().toInt() xor 1).toByte()
        tampered.put("payload", Base64.getEncoder().encodeToString(cryptogram))
        assertThrows(IllegalArgumentException::class.java) {
            target.restoreBackup(tampered.toString(), passphrase)
        }
        assertEquals("current model", target.loadConfig().vlmModel)
        source.verifyBackup(backup, passphrase)
        target.restoreBackup(backup, passphrase)
        assertEquals(source.loadConfig(), target.loadConfig())
        assertEquals(source.loadRecords(), target.loadRecords())
        assertEquals(source.loadMemory(), target.loadMemory())
    }

}
