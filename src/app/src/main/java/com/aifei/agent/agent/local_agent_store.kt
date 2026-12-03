package com.aifei.agent.agent

import android.content.Context
import com.aifei.agent.net.ReceiverPairing
import org.json.JSONArray
import org.json.JSONObject

internal class LocalAgentStore(
    context: Context,
    private val secrets: SecretStore,
) {
    private val prefs = context.getSharedPreferences("local_agent", Context.MODE_PRIVATE)
    private val receiverPrefs = context.getSharedPreferences("screen_receiver", Context.MODE_PRIVATE)

    fun loadSnapshot(): AgentState = synchronized(lock) { load() }

    fun loadConfig(): AgentConfig = loadSnapshot().config

    fun saveConfig(config: AgentConfig) = update { it.copy(config = config) }

    fun loadRecords(): List<TaskRecord> = loadSnapshot().records

    fun append(record: TaskRecord, nowMs: Long = System.currentTimeMillis()) = update { state ->
        val config = state.config
        state.copy(records = HistoryPruner.prune(
            listOf(record) + state.records,
            nowMs,
            config.historyMaxAgeDays * DAY_MS,
            config.maxHistory,
        ))
    }

    fun loadMemory(): Map<String, String> = synchronized(lock) { load().memory }

    fun putMemory(key: String, value: String) = update { it.copy(memory = it.memory + (key to value)) }

    fun loadPairing(): String? = synchronized(lock) { load().pairing }

    fun savePairing(json: String): ReceiverPairing {
        val pairing = ReceiverPairing.fromJson(json)
        update { it.copy(pairing = json) }
        return pairing
    }

    fun exportBackup(passphrase: CharArray): String {
        val state = synchronized(lock) { load() }
        return AgentBackup.seal(state.encode(), passphrase)
    }

    fun verifyBackup(backup: String, passphrase: CharArray) {
        decodedBackup(backup, passphrase)
    }

    fun restoreBackup(backup: String, passphrase: CharArray) {
        val replacement = decodedBackup(backup, passphrase)
        synchronized(lock) {
            persist(replacement)
            retireLegacy()
        }
    }

    private fun decodedBackup(backup: String, passphrase: CharArray): AgentState =
        AgentState.decode(AgentBackup.open(backup, passphrase)).also { state ->
            state.pairing?.let(ReceiverPairing::validateStored)
        }

    private fun update(transform: (AgentState) -> AgentState) = synchronized(lock) {
        persist(transform(load()))
    }

    private fun load(): AgentState {
        val saved = secrets.read(STATE)
        if (saved != null) {
            val state = AgentState.decode(saved)
            retireLegacy()
            return state
        }

        val legacyConfig = AgentConfig(
            asrBaseUrl = prefs.getString("asr_base_url", "").orEmpty(),
            asrApiKey = secrets.read("asr_api_key").orEmpty(),
            asrModel = prefs.getString("asr_model", "").orEmpty(),
            vlmBaseUrl = prefs.getString("vlm_base_url", "").orEmpty(),
            vlmApiKey = secrets.read("vlm_api_key").orEmpty(),
            vlmModel = prefs.getString("vlm_model", "").orEmpty(),
            hidToken = secrets.read("hid_token").orEmpty(),
            scopeMode = prefs.getString("scope_mode", null)?.let(AgentScopeMode::valueOf) ?: AgentScopeMode.DAILY,
            announceSteps = prefs.getBoolean("announce_steps", false),
            maxSteps = prefs.getInt("max_steps", AgentConfig.DEFAULT_MAX_STEPS),
            stuckThreshold = prefs.getInt("stuck_threshold", AgentConfig.DEFAULT_STUCK_THRESHOLD),
            captureMaxShortSide = prefs.getInt("capture_short_side", AgentConfig.DEFAULT_CAPTURE_SHORT_SIDE),
            maxHistory = prefs.getInt("max_history", AgentConfig.DEFAULT_MAX_HISTORY),
            historyMaxAgeDays = prefs.getInt("history_days", AgentConfig.DEFAULT_HISTORY_MAX_AGE_DAYS),
        )
        val state = AgentState(
            config = legacyConfig,
            records = prefs.getString("task_records", null)?.let { AgentState.readRecords(JSONArray(it)) }.orEmpty(),
            memory = prefs.getString("user_memory", null)?.let { AgentState.readMemory(JSONObject(it)) }.orEmpty(),
            pairing = receiverPrefs.getString("pairing", null)?.also(ReceiverPairing::validateStored),
        )
        if (prefs.all.isNotEmpty() || state != AgentState()) {
            persist(state)
            retireLegacy()
        }
        return state
    }

    private fun persist(state: AgentState) {
        val encoded = state.encode()
        check(AgentState.decode(encoded) == state) { "加密存储数据验证失败" }
        secrets.write(STATE, encoded)
        check(secrets.read(STATE) == encoded) { "无法读回已提交的加密存储" }
    }

    private fun retireLegacy() {
        val settingsExist = prefs.all.isNotEmpty()
        val pairingExists = receiverPrefs.contains("pairing")
        if (settingsExist || pairingExists) secrets.ensureDurable()
        if (settingsExist) {
            check(prefs.edit().clear().commit()) { "无法清理已迁移的配置" }
        }
        if (pairingExists) {
            check(receiverPrefs.edit().remove("pairing").commit()) { "无法清理已迁移的配对" }
        }
        secrets.retireLegacy()
    }

    internal companion object {
        private val lock = Any()
        private const val DAY_MS = 24L * 60 * 60 * 1000
        const val STATE = "agent_state"
    }
}
