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
        service?.destroy()
        idle()
    }

    @Test
    fun `wake link and accessories open the controls without starting sharing`() {
        connectCaptureService()
        for (intent in wakeIntents()) {
            val (states, tracker) = trackSharing()
            val activity = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
            idle()
            val shareButton = activity.get().findViewById<Button>(R.id.btnShare)
            assertTrue(shareButton.isEnabled)
            assertEquals("开始共享画面", shareButton.text)
            assertFalse("Launch must not share for ${intent.action}", AiFeiAccessibilityService.state.value.sharing)
            assertFalse("Launch must never share for ${intent.action}", states.any { it })
            tracker.cancel()
            activity.pause().stop().destroy()
        }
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

    @Test
    fun `explicit start and stop work and subsequent wake intents cannot restart sharing`() {
        connectCaptureService()
        val (states, tracker) = trackSharing()
        Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
            val shareButton = activity.get().findViewById<Button>(R.id.btnShare)
            shareButton.performClick()
            idle()
            assertTrue(AiFeiAccessibilityService.state.value.sharing)
            assertEquals("停止共享", shareButton.text)
            assertTrue("Explicit start must reach sharing", states.contains(true))

            shareButton.performClick()
            idle()
            assertFalse(AiFeiAccessibilityService.state.value.sharing)
            assertEquals("开始共享画面", shareButton.text)
            assertFalse("Stop must end sharing", states.last())

            val afterStop = states.size
            for (intent in wakeIntents()) {
                activity.newIntent(intent)
                idle()
                assertFalse("Re-entry must not share for ${intent.action}", AiFeiAccessibilityService.state.value.sharing)
            }
            activity.recreate()
            idle()
            assertFalse(AiFeiAccessibilityService.state.value.sharing)
            assertFalse("No wake intent may restart sharing", states.drop(afterStop).any { it })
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
