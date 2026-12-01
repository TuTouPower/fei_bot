package com.aifei.agent.hardware

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.util.Log
import com.aifei.agent.model.ScreenSnapshot

/**
 * BLE HID bridge placeholder for ESP32-S3-DevKitC-1 N16R8 (arriving soon).
 * Keeps hardware transport isolated from the vision-action loop so switching or hybrid fallback
 * needs zero changes inside AgentCoordinator.
 */
class Esp32BleStub(private val context: Context) : InputDriver {

    override val name: String = "ESP32-S3 BLE HID (未配对预留)"

    fun isBluetoothAvailable(): Boolean {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = manager?.adapter
        return adapter != null && adapter.isEnabled
    }

    override suspend fun isReady(): Boolean = false

    override suspend fun captureScreen(): ScreenSnapshot? = null

    override suspend fun tap(nx: Int, ny: Int): Boolean {
        Log.d(TAG, "ESP32 BLE tap stub ($nx, $ny)")
        return false
    }

    override suspend fun longPress(nx: Int, ny: Int): Boolean = false

    override suspend fun swipe(nx1: Int, ny1: Int, nx2: Int, ny2: Int, durationMs: Long): Boolean = false

    override suspend fun inputText(nx: Int, ny: Int, text: String): Boolean = false

    override suspend fun pressBack(): Boolean = false

    override suspend fun pressHome(): Boolean = false

    override suspend fun pressRecents(): Boolean = false

    override suspend fun openApp(appQuery: String): Boolean = false

    companion object {
        private const val TAG = "Esp32BleStub"
        const val DEVICE_NAME_PREFIX = "ESP32-S3-AiFei"
    }
}
