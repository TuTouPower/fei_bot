package com.aifei.agent.voice

import com.aifei.agent.agent.HardStopController
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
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
class AsrClientTest {
    private val config = AsrConfig(
        baseUrl = "https://asr.example.com",
        apiKey = "test-key",
        model = "whisper-1",
        language = "zh"
    )
    private val wav = WavEncoder.encode(VoiceCapture(byteArrayOf(1, 2, 3, 4)))

    @Test
    fun `missing configuration is rejected before any request`() {
        val result = AsrClient(AsrConfig("", "", ""), client()).transcribe(wav)
        assertEquals(AsrError.MISSING_CONFIG, (result as AsrResult.Failure).error)
    }

    @Test
    fun `empty audio is rejected before any request`() {
        val result = AsrClient(config, client()).transcribe(ByteArray(0))
        assertEquals(AsrError.EMPTY_TEXT, (result as AsrResult.Failure).error)
    }

    @Test
    fun `request carries multipart wav model language and bearer token`() {
        val client = client { request ->
            assertEquals("POST", request.method)
            assertEquals("https://asr.example.com/v1/audio/transcriptions", request.url.toString())
            assertEquals("Bearer test-key", request.header("Authorization"))
            assertTrue(request.body?.contentType()?.toString()?.startsWith("multipart/form-data") == true)
            val body = Buffer().also { request.body?.writeTo(it) }.readByteArray()
                .toString(Charsets.ISO_8859_1)
            assertTrue(body.contains("name=\"model\""))
            assertTrue(body.contains("whisper-1"))
            assertTrue(body.contains("name=\"language\""))
            assertTrue(body.contains("zh"))
            assertTrue(body.contains("name=\"file\""))
            assertTrue(body.contains("voice.wav"))
            assertTrue(body.contains("RIFF"))
            jsonResponse("{\"text\":\"你好，测试\"}")
        }
        val result = AsrClient(config, client).transcribe(wav) as AsrResult.Success
        assertEquals("你好，测试", result.text)
    }

    @Test
    fun `base url ending in v1 is not duplicated`() {
        assertEquals(
            "https://asr.example.com/v1/audio/transcriptions",
            AsrConfig("https://asr.example.com/v1/", "k", "m").endpoint()
        )
    }

    @Test
    fun `base url trims surrounding whitespace via shared endpoint logic`() {
        assertEquals(
            "https://asr.example.com/v1/audio/transcriptions",
            AsrConfig("  https://asr.example.com/v1/  ", "k", "m").endpoint()
        )
    }

    @Test
    fun `hard stop cancels in-flight asr call and unregisters afterward`() {
        val stop = HardStopController()
        val entered = CountDownLatch(1)
        val released = CountDownLatch(1)
        var seenRegistered = -1
        var wasCancelled = false
        val httpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            seenRegistered = stop.registeredCount()
            entered.countDown()
            val call = chain.call()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (!call.isCanceled() && System.nanoTime() < deadline) {
                Thread.sleep(10)
            }
            wasCancelled = call.isCanceled()
            released.countDown()
            throw IOException("canceled")
        }).build()
        val pool = Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit<AsrResult> { AsrClient(config, httpClient, stop).transcribe(wav) }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            stop.trigger()
            assertTrue(released.await(2, TimeUnit.SECONDS))
            val result = future.get(2, TimeUnit.SECONDS) as AsrResult.Failure
            assertEquals(AsrError.TRANSPORT_ERROR, result.error)
            assertEquals(1, seenRegistered)
            assertTrue(wasCancelled)
            assertEquals(0, stop.registeredCount())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `non success status maps to http error`() {
        val client = client { jsonResponse("{}", code = 401) }
        val result = AsrClient(config, client).transcribe(wav) as AsrResult.Failure
        assertEquals(AsrError.HTTP_ERROR, result.error)
        assertEquals("401", result.detail)
    }

    @Test
    fun `timeout and transport failures are distinguished`() {
        val timeout = AsrClient(config, client { throw SocketTimeoutException("slow") }).transcribe(wav)
        assertEquals(AsrError.TIMEOUT, (timeout as AsrResult.Failure).error)
        val transport = AsrClient(config, client { throw java.io.IOException("offline") }).transcribe(wav)
        assertEquals(AsrError.TRANSPORT_ERROR, (transport as AsrResult.Failure).error)
    }

    @Test
    fun `empty text and malformed json are rejected`() {
        val empty = AsrClient(config, client { jsonResponse("{\"text\":\"  \"}") }).transcribe(wav)
        assertEquals(AsrError.EMPTY_TEXT, (empty as AsrResult.Failure).error)
        val broken = AsrClient(config, client { jsonResponse("not json") }).transcribe(wav)
        assertEquals(AsrError.HTTP_ERROR, (broken as AsrResult.Failure).error)
    }

    private fun client(handler: (okhttp3.Request) -> Response = { jsonResponse("{\"text\":\"ok\"}") }) =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun jsonResponse(body: String, code: Int = 200) = Response.Builder()
        .request(okhttp3.Request.Builder().url("https://asr.example.com").build())
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code == 200) "OK" else "ERROR")
        .body(body.toResponseBody())
        .build()
}
