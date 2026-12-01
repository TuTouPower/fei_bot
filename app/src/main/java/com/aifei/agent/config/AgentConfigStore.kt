package com.aifei.agent.config

import android.content.Context
import com.aifei.agent.BuildConfig

data class AgentConfig(
    val llmBaseUrl: String,
    val llmApiKey: String,
    val llmModel: String,
    val whisperUrl: String,
    val whisperApiKey: String,
    val whisperModel: String,
    val proxyHost: String,
    val proxyPort: Int,
    val ttsEnabled: Boolean,
    val safetyGuardEnabled: Boolean,
    val autoHealEnabled: Boolean,
    val maxSteps: Int
)

class AgentConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): AgentConfig {
        return AgentConfig(
            llmBaseUrl = prefs.getString(KEY_LLM_BASE_URL, BuildConfig.DEFAULT_LLM_BASE_URL)
                ?.trim().orEmpty().ifBlank { BuildConfig.DEFAULT_LLM_BASE_URL },
            llmApiKey = prefs.getString(KEY_LLM_API_KEY, BuildConfig.DEFAULT_LLM_API_KEY)
                ?.trim().orEmpty().ifBlank { BuildConfig.DEFAULT_LLM_API_KEY },
            llmModel = prefs.getString(KEY_LLM_MODEL, BuildConfig.DEFAULT_LLM_MODEL)
                ?.trim().orEmpty().ifBlank { BuildConfig.DEFAULT_LLM_MODEL },
            whisperUrl = prefs.getString(KEY_WHISPER_URL, BuildConfig.DEFAULT_WHISPER_URL)
                ?.trim().orEmpty().ifBlank { BuildConfig.DEFAULT_WHISPER_URL },
            whisperApiKey = prefs.getString(KEY_WHISPER_API_KEY, BuildConfig.DEFAULT_WHISPER_API_KEY)
                ?.trim().orEmpty().ifBlank { BuildConfig.DEFAULT_WHISPER_API_KEY },
            whisperModel = prefs.getString(KEY_WHISPER_MODEL, BuildConfig.DEFAULT_WHISPER_MODEL)
                ?.trim().orEmpty().ifBlank { BuildConfig.DEFAULT_WHISPER_MODEL },
            proxyHost = prefs.getString(KEY_PROXY_HOST, BuildConfig.DEFAULT_PROXY_HOST)?.trim().orEmpty(),
            proxyPort = prefs.getInt(KEY_PROXY_PORT, BuildConfig.DEFAULT_PROXY_PORT),
            ttsEnabled = prefs.getBoolean(KEY_TTS_ENABLED, true),
            safetyGuardEnabled = prefs.getBoolean(KEY_SAFETY_GUARD, true),
            autoHealEnabled = prefs.getBoolean(KEY_AUTO_HEAL, true),
            maxSteps = prefs.getInt(KEY_MAX_STEPS, 20)
        )
    }

    fun save(config: AgentConfig) {
        prefs.edit()
            .putString(KEY_LLM_BASE_URL, config.llmBaseUrl.trim().trimEnd('/'))
            .putString(KEY_LLM_API_KEY, config.llmApiKey.trim())
            .putString(KEY_LLM_MODEL, config.llmModel.trim())
            .putString(KEY_WHISPER_URL, config.whisperUrl.trim())
            .putString(KEY_WHISPER_API_KEY, config.whisperApiKey.trim())
            .putString(KEY_WHISPER_MODEL, config.whisperModel.trim())
            .putString(KEY_PROXY_HOST, config.proxyHost.trim())
            .putInt(KEY_PROXY_PORT, config.proxyPort)
            .putBoolean(KEY_TTS_ENABLED, config.ttsEnabled)
            .putBoolean(KEY_SAFETY_GUARD, config.safetyGuardEnabled)
            .putBoolean(KEY_AUTO_HEAL, config.autoHealEnabled)
            .putInt(KEY_MAX_STEPS, config.maxSteps.coerceIn(5, 40))
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "ai_fei_config"
        private const val KEY_LLM_BASE_URL = "llm_base_url"
        private const val KEY_LLM_API_KEY = "llm_api_key"
        private const val KEY_LLM_MODEL = "llm_model"
        private const val KEY_WHISPER_URL = "whisper_url"
        private const val KEY_WHISPER_API_KEY = "whisper_api_key"
        private const val KEY_WHISPER_MODEL = "whisper_model"
        private const val KEY_PROXY_HOST = "proxy_host"
        private const val KEY_PROXY_PORT = "proxy_port"
        private const val KEY_TTS_ENABLED = "tts_enabled"
        private const val KEY_SAFETY_GUARD = "safety_guard"
        private const val KEY_AUTO_HEAL = "auto_heal"
        private const val KEY_MAX_STEPS = "max_steps"
    }
}
