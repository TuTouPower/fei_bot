package com.aifei.agent.agent

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class VlmClientTest {
    private fun config() = AgentConfig(
        vlmBaseUrl = "https://api.example.com",
        vlmApiKey = "key",
        vlmModel = "vlm-1",
    )

    private fun response(request: okhttp3.Request, content: String, code: Int = 200): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code == 200) "OK" else "ERR")
        .body(content.toResponseBody("application/json".toMediaType()))
        .build()

    private val tapResponse = org.json.JSONObject().put(
        "choices", org.json.JSONArray().put(
            org.json.JSONObject().put(
                "message", org.json.JSONObject()
                    .put("role", "assistant")
                    .put(
                        "content", org.json.JSONObject().put(
                            "action", org.json.JSONObject().put("type", "tap").put("x", 100).put("y", 200)
                        ).toString()
                    )
            )
        )
    ).toString()

    @Test
    fun `sends bearer token and parses the action while registering cancellation`() {
        val stop = HardStopController()
        var seenCount = -1
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            seenCount = stop.registeredCount()
            val body = Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            assertTrue(body, body.contains("base64,QUJD"))
            assertEquals("Bearer key", chain.request().header("Authorization"))
            response(chain.request(), tapResponse)
        }).build()
        val decision = VlmClient(config(), client, stop).decide(
            goal = "点击", frame = AgentFrame(1, "QUJD", "d1", 1),
            observation = ObservationView("com.aifei.testapp"), memory = emptyList(), step = 1, frameSeq = 1L,
        )
        assertEquals("decision=$decision", AgentAction.Tap(100, 200), decision.action)
        assertEquals(1, seenCount)
        assertEquals(0, stop.registeredCount())
    }

    @Test
    fun `http failures are reported as explicit errors`() {
        val client = OkHttpClient.Builder().addInterceptor { chain -> response(chain.request(), "{}", 503) }.build()
        val decision = VlmClient(config(), client).decide(
            "x", AgentFrame(1, "b", "d", 1), ObservationView("com.aifei.testapp"), emptyList(), 1, 1L
        )
        assertEquals("http_503", decision.error)
    }
}
