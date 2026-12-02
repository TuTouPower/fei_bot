package com.aifei.agent.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File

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
                commands.forEach { command ->
                    runCatching { session.client.send(command) }
                        .onSuccess { Log.i(TAG, "reply $command => $it") }
                        .onFailure { Log.w(TAG, "reply $command => ERR ${it.message}") }
                }
            }.onFailure { Log.w(TAG, "failed: ${it.message}") }
            transport.close()
        }.apply { isDaemon = true }.start()
    }

    private companion object {
        const val TAG = "BleHidDebug"
        const val ACTION = "com.aifei.agent.action.BLE_HID_COMMAND"
        const val TOKEN_FILE = "ble_hid_debug_token"
        const val EXTRA_COMMANDS = "commands"
    }
}
