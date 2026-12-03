package com.aifei.agent.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Looper
import android.widget.Button
import com.aifei.agent.R
import com.aifei.agent.agent.InMemorySecretStore
import com.aifei.agent.net.ReceiverPairing
import com.aifei.agent.service.AiFeiAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayInputStream
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class SharingLaunchTest {
    private val prefs
        get() = RuntimeEnvironment.getApplication()
            .getSharedPreferences("screen_receiver", Context.MODE_PRIVATE)
    private var service: ServiceController<AiFeiAccessibilityService>? = null

    @Before
    fun pairTestReceiver() {
        val secrets = InMemorySecretStore()
        MainActivity.secretStoreFactory = { secrets }
        val cert = checkNotNull(javaClass.getResourceAsStream("/share_test_cert.pem"))
            .bufferedReader().use { it.readText() }
        val token = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val pairing = JSONObject()
            .put("url", "https://192.168.0.1:8443/frame")
            .put("token", Base64.getUrlEncoder().withoutPadding().encodeToString(token))
            .put("certificate", cert)
        val json = pairing.toString()
        ReceiverPairing.fromJson(json)
        prefs.edit().putString("pairing", json).commit()
    }

    @After
    fun destroyService() {
        MainActivity.secretStoreFactory = null
        service?.destroy()
        idle()
    }

    @Test
    fun `launch before capture service connects does not queue sharing`() {
        val (states, tracker) = trackSharing()
        Robolectric.buildActivity(MainActivity::class.java, wakeIntents().first()).setup().use { activity ->
            connectCaptureService()
            idle()
            assertTrue(activity.get().findViewById<Button>(R.id.btnShare).isEnabled)
            assertFalse(AiFeiAccessibilityService.state.value.sharing)
            assertFalse("Connecting the capture service must never start sharing", states.any { it })
        }
        tracker.cancel()
    }

    @Test
    fun `importing a pairing after launch does not start sharing`() {
        val pairingJson = checkNotNull(prefs.getString("pairing", null))
        prefs.edit().remove("pairing").commit()
        connectCaptureService()
        val (states, tracker) = trackSharing()
        Robolectric.buildActivity(MainActivity::class.java, wakeIntents().first()).setup().use { controller ->
            val activity = controller.get()
            val shareButton = activity.findViewById<Button>(R.id.btnShare)
            assertFalse(shareButton.isEnabled)

            val imported = CountDownLatch(1)
            val uri = Uri.parse("content://test/pairing.json")
            shadowOf(activity.contentResolver).registerInputStreamSupplier(uri) {
                object : ByteArrayInputStream(pairingJson.toByteArray()) {
                    override fun close() {
                        super.close()
                        imported.countDown()
                    }
                }
            }
            activity.findViewById<Button>(R.id.btnImport).performClick()
            val launched = shadowOf(activity).nextStartedActivityForResult
            shadowOf(activity).receiveResult(launched.intent, Activity.RESULT_OK, Intent().setData(uri))

            // The file is read on Dispatchers.IO; wait for that read, then drain the main looper.
            assertTrue("Pairing file was not read", imported.await(10, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!shareButton.isEnabled && System.nanoTime() < deadline) {
                idle()
                Thread.sleep(5)
            }
            idle()
            assertTrue("Imported pairing did not enable the share button", shareButton.isEnabled)
            assertEquals("开始共享画面", shareButton.text)
            assertFalse(AiFeiAccessibilityService.state.value.sharing)
            assertFalse("Importing a pairing must never start sharing", states.any { it })
        }
        tracker.cancel()
    }

    private fun trackSharing(): Pair<MutableList<Boolean>, Job> {
        val states = mutableListOf<Boolean>()
        val job = Job()
        CoroutineScope(Dispatchers.Unconfined + job).launch {
            AiFeiAccessibilityService.state.collect { states += it.sharing }
        }
        return states to job
    }

    private fun connectCaptureService() {
        val controller = Robolectric.buildService(AiFeiAccessibilityService::class.java).create()
        service = controller
        ReflectionHelpers.callInstanceMethod<Void>(controller.get(), "onServiceConnected")
        idle()
        assertTrue("Capture service is connected", AiFeiAccessibilityService.state.value.connected)
    }

    private fun wakeIntents() = listOf(
        Intent(Intent.ACTION_VIEW, Uri.parse("aifei://wake")),
        Intent(NfcAdapter.ACTION_NDEF_DISCOVERED, Uri.parse("aifei://wake")),
        Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)
    )

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
}
