package com.aifei.agent.agent

import org.json.JSONArray
import org.json.JSONObject

internal data class AgentState(
    val config: AgentConfig = AgentConfig(),
    val records: List<TaskRecord> = emptyList(),
    val memory: Map<String, String> = emptyMap(),
    val pairing: String? = null,
) {
    fun encode(): String = JSONObject()
        .put("version", VERSION)
        .put("config", JSONObject()
            .put("asr_base_url", config.asrBaseUrl)
            .put("asr_api_key", config.asrApiKey)
            .put("asr_model", config.asrModel)
            .put("vlm_base_url", config.vlmBaseUrl)
            .put("vlm_api_key", config.vlmApiKey)
            .put("vlm_model", config.vlmModel)
            .put("hid_token", config.hidToken)
            .put("scope_mode", config.scopeMode.name)
            .put("announce_steps", config.announceSteps)
            .put("max_steps", config.maxSteps)
            .put("stuck_threshold", config.stuckThreshold)
            .put("capture_short_side", config.captureMaxShortSide)
            .put("max_history", config.maxHistory)
            .put("history_days", config.historyMaxAgeDays))
        .put("task_records", JSONArray().apply {
            records.forEach { record ->
                put(JSONObject()
                    .put("id", record.id)
                    .put("goal", record.goal)
                    .put("status", record.status)
                    .put("reply", record.reply)
                    .put("steps", record.steps)
                    .put("createdAtMs", record.createdAtMs)
                    .put("notes", JSONArray(record.notes))
                    .put("note_progress", record.noteProgress ?: JSONObject.NULL))
            }
        })
        .put("user_memory", JSONObject(memory))
        .put("pairing", pairing ?: JSONObject.NULL)
        .toString()

    companion object {
        private const val VERSION = 1

        fun decode(raw: String): AgentState {
            val root = JSONObject(raw)
            require(root.get("version") == VERSION) { "此版本无法读取存储格式" }
            val config = root.getJSONObject("config")
            return AgentState(
                config = AgentConfig(
                    asrBaseUrl = config.string("asr_base_url"),
                    asrApiKey = config.string("asr_api_key"),
                    asrModel = config.string("asr_model"),
                    vlmBaseUrl = config.string("vlm_base_url"),
                    vlmApiKey = config.string("vlm_api_key"),
                    vlmModel = config.string("vlm_model"),
                    hidToken = config.string("hid_token"),
                    scopeMode = AgentScopeMode.valueOf(config.string("scope_mode")),
                    announceSteps = config.get("announce_steps") as Boolean,
                    maxSteps = config.int("max_steps"),
                    stuckThreshold = config.int("stuck_threshold"),
                    captureMaxShortSide = if (config.has("capture_short_side")) {
                        config.int("capture_short_side").also {
                            require(it in AgentConfig.MIN_CAPTURE_SHORT_SIDE..AgentConfig.MAX_CAPTURE_SHORT_SIDE)
                        }
                    } else {
                        AgentConfig.DEFAULT_CAPTURE_SHORT_SIDE
                    },
                    maxHistory = config.int("max_history").also { require(it > 0) },
                    historyMaxAgeDays = config.int("history_days").also { require(it > 0) },
                ),
                records = readRecords(root.getJSONArray("task_records")),
                memory = readMemory(root.getJSONObject("user_memory")),
                pairing = if (root.isNull("pairing")) null else root.string("pairing"),
            )
        }

        fun readRecords(array: JSONArray): List<TaskRecord> = (0 until array.length()).map { index ->
            val record = array.getJSONObject(index)
            val rawNotes = if (record.has("notes") && !record.isNull("notes")) {
                val arrayNotes = record.getJSONArray("notes")
                (0 until arrayNotes.length()).map { idx -> arrayNotes.get(idx) as String }
            } else {
                emptyList()
            }
            val noteProgress = if (record.has("note_progress") && !record.isNull("note_progress")) {
                record.string("note_progress")
            } else {
                null
            }
            TaskRecord(
                id = record.string("id"),
                goal = record.string("goal"),
                status = record.string("status"),
                reply = record.string("reply"),
                steps = record.int("steps"),
                createdAtMs = record.integral("createdAtMs"),
                notes = rawNotes,
                noteProgress = noteProgress,
            )
        }

        fun readMemory(memory: JSONObject): Map<String, String> =
            memory.keys().asSequence().associateWith { memory.string(it) }

        private fun JSONObject.string(key: String): String = get(key) as String

        private fun JSONObject.int(key: String): Int = get(key) as Int

        private fun JSONObject.integral(key: String): Long = when (val value = get(key)) {
            is Long -> value
            is Int -> value.toLong()
            else -> error("无效存储字段：$key")
        }
    }
}
