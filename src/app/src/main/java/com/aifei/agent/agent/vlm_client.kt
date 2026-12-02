package com.aifei.agent.agent

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** OpenAI-compatible multimodal client; parsing and normalization live in VlmProtocol. */
internal class VlmClient(
    private val config: AgentConfig,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val stop: HardStopController? = null,
) {
    fun decide(
        goal: String,
        frame: AgentFrame,
        observation: ObservationView,
        memory: List<String>,
        step: Int,
        frameSeq: Long,
    ): Decision {
        val body = VlmRequestBuilder.build(
            config, goal, AgentFrameView(frame.jpegBase64, 0, 0), observation, memory, step, frameSeq
        )
        val request = Request.Builder()
            .url(config.vlmEndpoint())
            .header("Authorization", "Bearer ${config.vlmApiKey}")
            .post(body.toRequestBody(JSON))
            .build()
        val call = client.newCall(request)
        val cancel = { call.cancel() }
        stop?.register(cancel)
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) return Decision(error = "http_${response.code}")
                ActionParser.parse(response.body?.string().orEmpty())
            }
        } catch (_: IOException) {
            Decision(error = "transport")
        } finally {
            stop?.unregister(cancel)
        }
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
