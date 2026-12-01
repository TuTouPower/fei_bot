package com.aifei.agent.net

import com.aifei.agent.config.AgentConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class WhisperResult(
    val text: String,
    val durationSec: Double
)

/**
 * Mirrors omni_media's Groq Whisper client protocol:
 * POST /openai/v1/audio/transcriptions (multipart/form-data)
 * fields: file, model=whisper-large-v3, response_format=verbose_json, language=zh, prompt, temperature=0
 */
class GroqWhisperClient {

    suspend fun transcribeWav(wavBytes: ByteArray, config: AgentConfig): WhisperResult =
        withContext(Dispatchers.IO) {
            require(wavBytes.isNotEmpty()) { "录音内容为空" }
            require(config.whisperApiKey.isNotBlank()) { "未配置 Groq Whisper API Key" }

            val client = buildClient(config)
            val bodyBuilder = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    "voice.wav",
                    wavBytes.toRequestBody("audio/wav".toMediaType())
                )
                .addFormDataPart("model", config.whisperModel)
                .addFormDataPart("response_format", "verbose_json")
                .addFormDataPart("language", "zh")
                .addFormDataPart("temperature", "0")
                .addFormDataPart("prompt", PUNCTUATION_HINT)

            val request = Request.Builder()
                .url(config.whisperUrl)
                .header("Authorization", "Bearer ${config.whisperApiKey}")
                .post(bodyBuilder.build())
                .build()

            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code == 403) {
                    throw IllegalStateException("Groq 拒绝访问 (403)：直连中国 IP 可能被拦截，请在设置中填写代理或开启手机 VPN")
                }
                if (resp.code == 429) {
                    throw IllegalStateException("Groq 语音转写触发限流 (429)，请稍后再试")
                }
                if (!resp.isSuccessful) {
                    val msg = extractErrorMessage(raw) ?: "HTTP ${resp.code}"
                    throw IllegalStateException("Groq 转写失败: $msg")
                }

                val json = JSONObject(raw)
                val text = json.optString("text", "").trim()
                if (text.isBlank()) {
                    throw IllegalStateException("未识别出有效语音，请靠近麦克风重说")
                }
                val duration = json.optDouble("duration", 0.0)
                WhisperResult(text = text, durationSec = duration)
            }
        }

    private fun buildClient(config: AgentConfig): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)

        if (config.proxyHost.isNotBlank() && config.proxyPort in 1..65535) {
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(config.proxyHost, config.proxyPort)))
        }
        return builder.build()
    }

    private fun extractErrorMessage(raw: String): String? {
        return try {
            val root = JSONObject(raw)
            val errObj = root.optJSONObject("error")
            errObj?.optString("message")?.takeIf { it.isNotBlank() }
                ?: root.optString("error").takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val PUNCTUATION_HINT = "请根据中英文标点规范为转写文本添加标点符号。"
    }
}
