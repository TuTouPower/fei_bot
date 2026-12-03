package com.aifei.agent.agent

internal enum class AgentScopeMode {
    DAILY,
    DEV_TEST,
    ;

    companion object {
        fun fromStored(raw: String?): AgentScopeMode =
            entries.firstOrNull { it.name == raw } ?: DAILY
    }
}

/** Local, on-device configuration. API keys are never kept in plain values here. */
internal data class AgentConfig(
    val asrBaseUrl: String = "",
    val asrApiKey: String = "",
    val asrModel: String = "",
    val vlmBaseUrl: String = "",
    val vlmApiKey: String = "",
    val vlmModel: String = "",
    val hidToken: String = "",
    val wakeWord: String = "",
    val scopeMode: AgentScopeMode = AgentScopeMode.DAILY,
    val announceSteps: Boolean = false,
    val maxSteps: Int = DEFAULT_MAX_STEPS,
    val stuckThreshold: Int = DEFAULT_STUCK_THRESHOLD,
    val maxHistory: Int = DEFAULT_MAX_HISTORY,
    val historyMaxAgeDays: Int = DEFAULT_HISTORY_MAX_AGE_DAYS,
    val screenshotMaxAgeDays: Int = DEFAULT_SCREENSHOT_MAX_AGE_DAYS,
) {
    fun isStandaloneReady(): Boolean = validationError() == null
    fun validationError(): String? = when {
        vlmBaseUrl.isBlank() || vlmApiKey.isBlank() || vlmModel.isBlank() -> "缺少多模态模型配置"
        !isHttpUrl(vlmBaseUrl) -> "多模态接口地址须以 http:// 或 https:// 开头"
        asrBaseUrl.isNotBlank() && !isHttpUrl(asrBaseUrl) -> "语音接口地址须以 http:// 或 https:// 开头"
        maxSteps !in 1..MAX_STEPS_LIMIT -> "步数上限需在 1..$MAX_STEPS_LIMIT"
        stuckThreshold !in 1..maxSteps -> "无变化阈值需在 1..$maxSteps"
        maxHistory < 1 -> "历史条数上限须为正数"
        historyMaxAgeDays < 1 || screenshotMaxAgeDays < 1 -> "清理天数须为正数"
        else -> null
    }

    private fun isHttpUrl(raw: String): Boolean {
        val trimmed = raw.trim().lowercase()
        return trimmed.startsWith("http://") || trimmed.startsWith("https://")
    }

    fun vlmEndpoint(): String = endpoint(vlmBaseUrl, "/v1/chat/completions")

    fun asrEndpoint(): String = endpoint(asrBaseUrl, "/v1/audio/transcriptions")

    companion object {
        const val DEFAULT_MAX_STEPS = 8
        const val DEFAULT_STUCK_THRESHOLD = 3
        const val DEFAULT_MAX_HISTORY = 50
        const val DEFAULT_HISTORY_MAX_AGE_DAYS = 30
        const val DEFAULT_SCREENSHOT_MAX_AGE_DAYS = 7
        const val MAX_STEPS_LIMIT = 30

        internal fun endpoint(baseUrl: String, path: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            return if (trimmed.endsWith("/v1")) "$trimmed${path.removePrefix("/v1")}" else "$trimmed$path"
        }
    }
}

internal data class TaskRecord(
    val id: String,
    val goal: String,
    val status: String,
    val reply: String = "",
    val steps: Int = 0,
    val createdAtMs: Long,
)

/** Pure retention logic shared by the Android store and its JVM tests. */
internal object HistoryPruner {
    fun prune(
        records: List<TaskRecord>,
        nowMs: Long,
        maxAgeMs: Long,
        maxCount: Int,
    ): List<TaskRecord> = records
        .filter { nowMs - it.createdAtMs <= maxAgeMs }
        .sortedByDescending { it.createdAtMs }
        .take(maxCount)
}
