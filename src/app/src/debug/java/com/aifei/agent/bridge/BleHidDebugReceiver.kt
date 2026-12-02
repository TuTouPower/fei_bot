package com.aifei.agent.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.aifei.agent.executor.AndroidBleAbsProbe
import com.aifei.agent.executor.PointerExecutor
import com.aifei.agent.executor.SharedPrefsBlePointerPreferenceStore
import com.aifei.agent.input.AccessibilityKeypadLocator
import com.aifei.agent.input.AccessibilityNodeTextWriter
import com.aifei.agent.input.AccessibilityPasteMenuLocator
import com.aifei.agent.input.AccessibilitySubmitActionLocator
import com.aifei.agent.input.AndroidClipboardWriter
import com.aifei.agent.input.MouseMenuClipboardPaster
import com.aifei.agent.input.NormalizedPoint
import com.aifei.agent.input.PointerExecutorTapper
import com.aifei.agent.input.TextInputRouter
import com.aifei.agent.input.TextInputTarget
import com.aifei.agent.service.AiFeiAccessibilityService
import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * 只存在于 debug 变体：把 GATT 控制通道暴露给 ADB 广播，便于真机验收。
 * release 构建不包含本类和对应 receiver。
 */
class BleHidDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val commands = intent.getStringArrayExtra(EXTRA_COMMANDS) ?: return
        Thread {
            val transport = BleGattTransport(context.applicationContext)
            runCatching {
                val tokenFile = File(context.filesDir, TOKEN_FILE)
                val token = try {
                    tokenFile.readText().trim()
                } finally {
                    tokenFile.delete()
                }
                check(token.isNotBlank()) { "缺少真机验收 token" }
                val discovery = BleDeviceDiscovery(context.applicationContext)
                val bonded = discovery.bondedCandidates()
                val session = BleBridgeSession(transport, discovery, token)
                if (bonded.isEmpty()) {
                    Log.i(TAG, "scanning")
                    val found = java.util.concurrent.CountDownLatch(1)
                    var device: android.bluetooth.BluetoothDevice? = null
                    discovery.startScan { candidate ->
                        device = candidate
                        found.countDown()
                    }
                    if (!found.await(BleControlGatt.SCAN_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        Log.w(TAG, "scan_timeout")
                        return@runCatching
                    }
                    device?.let { candidate ->
                        if (candidate.bondState != android.bluetooth.BluetoothDevice.BOND_BONDED) {
                            candidate.createBond()
                            val deadline = System.currentTimeMillis() + 45_000L
                            while (candidate.bondState != android.bluetooth.BluetoothDevice.BOND_BONDED &&
                                System.currentTimeMillis() < deadline
                            ) Thread.sleep(200)
                            Log.i(TAG, "bondState=${candidate.bondState}")
                            Thread.sleep(1_500)
                        }
                    }
                    if (!session.connect(device!!)) {
                        Log.w(TAG, "connect_failed")
                        return@runCatching
                    }
                } else if (!session.connect()) {
                    Log.w(TAG, "connect_failed")
                    return@runCatching
                }
                Log.i(TAG, "connected")
                val prefs = SharedPrefsBlePointerPreferenceStore(context.applicationContext)
                val deviceKey = SharedPrefsBlePointerPreferenceStore.currentDeviceKey()
                val probe = AndroidBleAbsProbe()
                val executor = PointerExecutor(
                    client = session.client,
                    preferenceStore = prefs,
                    deviceKey = deviceKey,
                    bleAbsProbe = probe,
                )
                val pointerTapper = PointerExecutorTapper(executor)
                val nodeWriter = AccessibilityNodeTextWriter(serviceProvider = { AiFeiAccessibilityService.instance })
                val pasteLocator = AccessibilityPasteMenuLocator(serviceProvider = { AiFeiAccessibilityService.instance })
                val keypadLocator = AccessibilityKeypadLocator(serviceProvider = { AiFeiAccessibilityService.instance })
                val submitLocator = AccessibilitySubmitActionLocator(serviceProvider = { AiFeiAccessibilityService.instance })
                val clipboardPaster = MouseMenuClipboardPaster(
                    clipboardWriter = AndroidClipboardWriter(context.applicationContext),
                    pointer = pointerTapper,
                    pasteMenuLocator = pasteLocator,
                    inputAnchorProvider = { nodeWriter.focusedInputCenter() },
                )
                val textRouter = TextInputRouter(
                    pointer = pointerTapper,
                    nodeWriter = nodeWriter,
                    clipboardPaster = clipboardPaster,
                    keypadLocator = keypadLocator,
                    submitLocator = submitLocator,
                )
                val pasteOnlyRouter = TextInputRouter(
                    pointer = pointerTapper,
                    nodeWriter = null,
                    clipboardPaster = clipboardPaster,
                    keypadLocator = keypadLocator,
                    submitLocator = submitLocator,
                )
                commands.forEach { command ->
                    runCatching {
                        when {
                            command == "exec:probe" -> {
                                val ok = probe.verifyBleAbs(session.client)
                                "probe=$ok policy=${prefs.loadPolicy().storageValue} stored=${prefs.loadDeviceProbe(deviceKey).storageValue}"
                            }
                            command.startsWith("exec:tap ") -> {
                                val parts = command.removePrefix("exec:tap ").trim().split(Regex("\\s+"))
                                executor.tap(parts[0].toInt(), parts[1].toInt())
                                "ok (policy=${prefs.loadPolicy().storageValue}, probe=${prefs.loadDeviceProbe(deviceKey).storageValue})"
                            }
                            command == "exec:hold_reset" -> {
                                val gesture = FutureTask {
                                    runCatching { executor.longPress(500, 313, 5_000) }
                                }
                                Thread(gesture).start()
                                Thread.sleep(250)
                                val started = System.nanoTime()
                                session.client.emergencyStop()
                                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                                val error = gesture.get(2, TimeUnit.SECONDS).exceptionOrNull()
                                check(error?.message?.contains("err gesture interrupted") == true) {
                                    "急停未中断长按"
                                }
                                "interrupted after ${elapsedMs}ms"
                            }
                            command.startsWith("exec:hold ") -> {
                                val parts = command.removePrefix("exec:hold ").trim().split(Regex("\\s+"))
                                executor.longPress(parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
                                "ok"
                            }
                            command.startsWith("exec:swipe ") -> {
                                val parts = command.removePrefix("exec:swipe ").trim().split(Regex("\\s+"))
                                executor.swipe(
                                    parts[0].toInt(),
                                    parts[1].toInt(),
                                    parts[2].toInt(),
                                    parts[3].toInt(),
                                    parts[4].toInt(),
                                )
                                "ok"
                            }
                            command.startsWith("exec:text ") -> {
                                val (target, text) = parseDebugTextCommand(command.removePrefix("exec:text "))
                                val route = textRouter.dispatch(text, target)
                                "route=${route.name}"
                            }
                            command.startsWith("exec:paste ") -> {
                                val (target, text) = parseDebugTextCommand(command.removePrefix("exec:paste "))
                                val route = pasteOnlyRouter.dispatch(text, target)
                                "route=${route.name}"
                            }
                            command == "exec:submit" -> {
                                val route = textRouter.submit()
                                "submit=${route.name}"
                            }
                            else -> session.client.send(command)
                        }
                    }
                        .onSuccess { Log.i(TAG, "reply $command => $it") }
                        .onFailure { Log.w(TAG, "reply $command => ERR ${it.message}") }
                }
            }.onFailure { Log.w(TAG, "failed: ${it.message}") }
            transport.close()
        }.apply { isDaemon = true }.start()
    }

    private fun parseDebugTextCommand(payload: String): Pair<TextInputTarget, String> {
        val parts = payload.split(" ", limit = 3)
        val nx = parts.getOrNull(0)?.toIntOrNull()
        val ny = parts.getOrNull(1)?.toIntOrNull()
        return if (parts.size == 3 && nx != null && ny != null && nx in 0..1000 && ny in 0..1000) {
            TextInputTarget(NormalizedPoint(nx, ny)) to parts[2]
        } else {
            TextInputTarget() to payload
        }
    }

    private companion object {
        const val TAG = "BleHidDebug"
        const val ACTION = "com.aifei.agent.action.BLE_HID_COMMAND"
        const val TOKEN_FILE = "ble_hid_debug_token"
        const val EXTRA_COMMANDS = "commands"
    }
}
