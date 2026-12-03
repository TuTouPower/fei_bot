package com.aifei.agent.voice

import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.HardStopController
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject

internal enum class AsrError { MISSING_CONFIG, HTTP_ERROR, TIMEOUT, EMPTY_TEXT, TRANSPORT_ERROR }

internal sealed class AsrResult {
    data class Success(val text: String) : AsrResult()
    data class Failure(val error: AsrError, val detail: String? = null) : AsrResult()
}

internal data class AsrConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val language: String? = null,
    val timeoutMs: Long = 30_000L
) {
    fun validationError(): AsrError? = when {
        baseUrl.isBlank() || apiKey.isBlank() || model.isBlank() -> AsrError.MISSING_CONFIG
        else -> null
    }

    fun endpoint(): String = AgentConfig.endpoint(baseUrl, "/v1/audio/transcriptions")
}

internal class AsrClient(
    private val config: AsrConfig,
    private val client: OkHttpClient = defaultHttpClient(config.timeoutMs),
    private val stop: HardStopController? = null,
) {
    fun transcribe(wav: ByteArray): AsrResult {
        config.validationError()?.let { return AsrResult.Failure(it) }
        if (wav.isEmpty()) return AsrResult.Failure(AsrError.EMPTY_TEXT, "空音频")
        if (stop?.isStopped() == true) return AsrResult.Failure(AsrError.TRANSPORT_ERROR, "已取消")

        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", config.model)
            .apply {
                config.language?.takeIf { it.isNotBlank() }?.let { addFormDataPart("language", it) }
            }
            .addFormDataPart("file", "voice.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .build()
        val request = Request.Builder()
            .url(config.endpoint())
            .header("Authorization", "Bearer ${config.apiKey}")
            .post(form)
            .build()

        val call = client.newCall(request)
        val cancel = { call.cancel() }
        stop?.register(cancel)
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return AsrResult.Failure(AsrError.HTTP_ERROR, response.code.toString())
                }
                val text = JSONObject(response.body?.string().orEmpty()).optString("text").trim()
                if (text.isEmpty()) AsrResult.Failure(AsrError.EMPTY_TEXT) else AsrResult.Success(text)
            }
        } catch (_: SocketTimeoutException) {
            AsrResult.Failure(AsrError.TIMEOUT)
        } catch (e: IOException) {
            AsrResult.Failure(AsrError.TRANSPORT_ERROR, e.message)
        } catch (_: JSONException) {
            AsrResult.Failure(AsrError.HTTP_ERROR, "响应不是合法 JSON")
        } finally {
            stop?.unregister(cancel)
        }
    }

    companion object {
        fun defaultHttpClient(timeoutMs: Long = 30_000L): OkHttpClient = OkHttpClient.Builder()
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
    }
}
