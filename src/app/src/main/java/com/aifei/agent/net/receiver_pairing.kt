package com.aifei.agent.net

import android.net.InetAddresses
import android.net.Network
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.Proxy
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class ReceiverPairing private constructor(
    val url: HttpUrl,
    private val token: String,
    private val client: OkHttpClient
) {
    private var wifiConnection: Pair<Network, OkHttpClient>? = null

    suspend fun sendFrame(wifi: Network, jpeg: ByteArray, width: Int, height: Int) =
        suspendCancellableCoroutine<Unit> { continuation ->
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("X-Screen-Width", width.toString())
                .header("X-Screen-Height", height.toString())
                .post(jpeg.toRequestBody("image/jpeg".toMediaType()))
                .build()
            val wifiClient = wifiConnection?.takeIf { it.first == wifi }?.second ?: client.newBuilder()
                .socketFactory(wifi.socketFactory)
                .build().also { wifiConnection = wifi to it }
            val call = wifiClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (it.code == 204) {
                            continuation.resume(Unit)
                        } else {
                            continuation.resumeWithException(IOException("接收端返回 HTTP ${it.code}"))
                        }
                    }
                }
            })
        }

    companion object {
        private data class Credentials(val url: HttpUrl, val token: String, val certificate: X509Certificate)

        fun validateStored(input: String) {
            parse(input)
        }

        private fun parse(input: String): Credentials {
            val json = JSONObject(input)
            val url = json.getString("url").toHttpUrl()
            require(url.isHttps && url.encodedPath == "/frame" && url.query == null &&
                url.fragment == null && url.username.isEmpty() && url.password.isEmpty())
            val address = InetAddresses.parseNumericAddress(url.host)
            require(address is Inet4Address && address.isSiteLocalAddress)
            val token = json.getString("token")
            require(token.matches(Regex("[A-Za-z0-9_-]{43}")))

            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(json.getString("certificate").byteInputStream()) as X509Certificate
            return Credentials(url, token, certificate)
        }

        fun fromJson(input: String): ReceiverPairing {
            val (url, token, certificate) = parse(input)
            certificate.checkValidity()
            val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null)
                setCertificateEntry("receiver", certificate)
            }
            val trustManager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                .apply { init(store) }
                .trustManagers.filterIsInstance<X509TrustManager>().single()
            val tls = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf(trustManager), null)
            }
            val client = OkHttpClient.Builder()
                .sslSocketFactory(tls.socketFactory, trustManager)
                .proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(5, TimeUnit.SECONDS)
                .build()
            return ReceiverPairing(url, token, client)
        }
    }
}
