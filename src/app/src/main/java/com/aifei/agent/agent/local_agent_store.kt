package com.aifei.agent.agent

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** Deletes cached frames older than the retention window; pure for JVM tests. */
internal object ScreenshotCleanup {
    fun expired(files: Sequence<File>, nowMs: Long, maxAgeMs: Long): List<File> =
        files.filter { nowMs - it.lastModified() > maxAgeMs }.toList()
}

internal class LocalAgentStore(
    private val context: Context,
    private val secrets: SecretStore,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadConfig(): AgentConfig = AgentConfig(
        asrBaseUrl = prefs.getString(ASR_BASE_URL, "").orEmpty(),
        asrApiKey = secrets.read(ASR_KEY).orEmpty(),
        asrModel = prefs.getString(ASR_MODEL, "").orEmpty(),
        vlmBaseUrl = prefs.getString(VLM_BASE_URL, "").orEmpty(),
        vlmApiKey = secrets.read(VLM_KEY).orEmpty(),
        vlmModel = prefs.getString(VLM_MODEL, "").orEmpty(),
        hidToken = secrets.read(HID_TOKEN).orEmpty(),
        wakeWord = prefs.getString(WAKE_WORD, "").orEmpty(),
        scopeMode = AgentScopeMode.fromStored(prefs.getString(SCOPE_MODE, null)),
        announceSteps = prefs.getBoolean(ANNOUNCE_STEPS, false),
        maxSteps = prefs.getInt(MAX_STEPS, AgentConfig.DEFAULT_MAX_STEPS),
        stuckThreshold = prefs.getInt(STUCK_THRESHOLD, AgentConfig.DEFAULT_STUCK_THRESHOLD),
        maxHistory = prefs.getInt(MAX_HISTORY, AgentConfig.DEFAULT_MAX_HISTORY),
        historyMaxAgeDays = prefs.getInt(HISTORY_DAYS, AgentConfig.DEFAULT_HISTORY_MAX_AGE_DAYS),
        screenshotMaxAgeDays = prefs.getInt(SCREENSHOT_DAYS, AgentConfig.DEFAULT_SCREENSHOT_MAX_AGE_DAYS),
    )

    fun saveConfig(config: AgentConfig) {
        secrets.write(ASR_KEY, config.asrApiKey)
        secrets.write(VLM_KEY, config.vlmApiKey)
        secrets.write(HID_TOKEN, config.hidToken)
        prefs.edit()
            .putString(ASR_BASE_URL, config.asrBaseUrl)
            .putString(ASR_MODEL, config.asrModel)
            .putString(VLM_BASE_URL, config.vlmBaseUrl)
            .putString(VLM_MODEL, config.vlmModel)
            .putString(WAKE_WORD, config.wakeWord)
            .putString(SCOPE_MODE, config.scopeMode.name)
            .putBoolean(ANNOUNCE_STEPS, config.announceSteps)
            .putInt(MAX_STEPS, config.maxSteps)
            .putInt(STUCK_THRESHOLD, config.stuckThreshold)
            .putInt(MAX_HISTORY, config.maxHistory)
            .putInt(HISTORY_DAYS, config.historyMaxAgeDays)
            .putInt(SCREENSHOT_DAYS, config.screenshotMaxAgeDays)
            .apply()
    }

    fun loadRecords(): List<TaskRecord> {
        val raw = prefs.getString(RECORDS, null) ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            TaskRecord(
                id = item.optString("id"),
                goal = item.optString("goal"),
                status = item.optString("status"),
                reply = item.optString("reply"),
                steps = item.optInt("steps"),
                createdAtMs = item.optLong("createdAtMs"),
            )
        }
    }

    fun append(record: TaskRecord, nowMs: Long = System.currentTimeMillis()) {
        val config = loadConfig()
        val kept = HistoryPruner.prune(
            loadRecords() + record,
            nowMs,
            config.historyMaxAgeDays * DAY_MS,
            config.maxHistory,
        )
        prefs.edit().putString(RECORDS, JSONArray().apply {
            kept.forEach {
                put(JSONObject().apply {
                    put("id", it.id)
                    put("goal", it.goal)
                    put("status", it.status)
                    put("reply", it.reply)
                    put("steps", it.steps)
                    put("createdAtMs", it.createdAtMs)
                })
            }
        }.toString()).apply()
    }

    /** Returns the number of expired frames actually removed. */
    fun cleanupScreenshots(nowMs: Long = System.currentTimeMillis()): Int {
        val directory = screenshotDir()
        if (!directory.isDirectory) return 0
        val ageMs = loadConfig().screenshotMaxAgeDays * DAY_MS
        val expired = ScreenshotCleanup.expired(directory.listFiles()?.asSequence().orEmpty(), nowMs, ageMs)
        var removed = 0
        expired.forEach { if (it.delete()) removed++ }
        return removed
    }

    fun screenshotDir(): File = File(context.filesDir, "agent_frames")

    fun loadMemory(): Map<String, String> {
        val raw = prefs.getString(MEMORY, null) ?: return emptyMap()
        val object_ = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        return (0 until object_.length()).associate { index ->
            val key = object_.names()?.optString(index).orEmpty()
            key to object_.optString(key)
        }
    }

    fun putMemory(key: String, value: String, nowMs: Long = System.currentTimeMillis()) {
        val entries = loadMemory().toMutableMap()
        entries[key] = value
        val object_ = JSONObject()
        entries.forEach { object_.put(it.key, it.value) }
        prefs.edit().putString(MEMORY, object_.toString()).putLong(MEMORY_UPDATED, nowMs).apply()
    }

    private companion object {
        const val PREFS = "local_agent"
        const val ASR_BASE_URL = "asr_base_url"
        const val ASR_KEY = "asr_api_key"
        const val ASR_MODEL = "asr_model"
        const val VLM_BASE_URL = "vlm_base_url"
        const val VLM_KEY = "vlm_api_key"
        const val VLM_MODEL = "vlm_model"
        const val HID_TOKEN = "hid_token"
        const val WAKE_WORD = "wake_word"
        const val SCOPE_MODE = "scope_mode"
        const val ANNOUNCE_STEPS = "announce_steps"
        const val MAX_STEPS = "max_steps"
        const val STUCK_THRESHOLD = "stuck_threshold"
        const val MAX_HISTORY = "max_history"
        const val HISTORY_DAYS = "history_days"
        const val SCREENSHOT_DAYS = "screenshot_days"
        const val RECORDS = "task_records"
        const val MEMORY = "user_memory"
        const val MEMORY_UPDATED = "memory_updated_ms"
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
