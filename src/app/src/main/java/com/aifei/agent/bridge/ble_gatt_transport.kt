package com.aifei.agent.bridge

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object BleControlGatt {
    const val DEVICE_NAME_PREFIX = "AI Fei"
    const val PREFS_NAME = "aifei_ble"
    const val KEY_LAST_ADDRESS = "last_address"
    const val REPLY_TIMEOUT_MS = 8_000L
    const val CONNECT_TIMEOUT_MS = 12_000L
    const val MAX_WRITE_RETRIES = 1
    const val SCAN_TIMEOUT_MS = 10_000L
    const val MAX_RECONNECT_ATTEMPTS = 3
    const val RECONNECT_DELAY_MS = 1_000L

    // 与 ESP32 BLE GATT 控制服务约定一致；t033 收尾后如 UUID 变动只需改此处。
    val SERVICE_UUID: UUID = UUID.fromString("0000ff00-0000-1000-8000-00805f9b34fb")
    val WRITE_UUID: UUID = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
    val NOTIFY_UUID: UUID = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")
}

/** 设备发现与绑定记忆：优先已配对设备，其次短时 BLE 扫描。 */
class BleDeviceDiscovery(private val context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(BleControlGatt.PREFS_NAME, Context.MODE_PRIVATE)

    @SuppressLint("MissingPermission")
    fun bondedCandidates(): List<BluetoothDevice> =
        (BluetoothAdapter.getDefaultAdapter()?.bondedDevices ?: emptySet())
            .filter { it.name?.startsWith(BleControlGatt.DEVICE_NAME_PREFIX) == true }

    private val scanHandler = Handler(Looper.getMainLooper())
    private var scanCallback: ScanCallback? = null

    @SuppressLint("MissingPermission")
    fun startScan(onFound: (BluetoothDevice) -> Unit) {
        stopScan()
        val scanner = BluetoothAdapter.getDefaultAdapter()?.bluetoothLeScanner ?: return
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                val device = result?.device ?: return
                if (device.name?.startsWith(BleControlGatt.DEVICE_NAME_PREFIX) == true) {
                    stopScan()
                    onFound(device)
                }
            }
        }
        scanCallback = callback
        scanner.startScan(callback)
        scanHandler.postDelayed({ stopScan() }, BleControlGatt.SCAN_TIMEOUT_MS)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanHandler.removeCallbacksAndMessages(null)
        scanCallback?.let { BluetoothAdapter.getDefaultAdapter()?.bluetoothLeScanner?.stopScan(it) }
        scanCallback = null
    }

    fun remember(address: String) {
        prefs.edit().putString(BleControlGatt.KEY_LAST_ADDRESS, address).apply()
    }

    fun lastAddress(): String? = prefs.getString(BleControlGatt.KEY_LAST_ADDRESS, null)

    fun resolveLastDevice(): BluetoothDevice? {
        val address = lastAddress() ?: return null
        return bondedCandidates().firstOrNull { it.address == address }
    }
}

/** GATT 传输：编号指令走写入特征，回复经通知特征回收；断连回调驱动复位重连。 */
@SuppressLint("MissingPermission")
class BleGattTransport(
    private val context: Context,
) : HidTransport {
    private val adapter: BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter()
    private var gatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private val replies = LinkedBlockingQueue<String>()
    private val connected = AtomicBoolean(false)
    private var writeAck = java.util.concurrent.CountDownLatch(1)
    private var ready = java.util.concurrent.CountDownLatch(1)

    var onDisconnected: (() -> Unit)? = null

    private fun offerReply(line: String) {
        if (line.startsWith("status ") || line.startsWith("warn ")) return
        replies.offer(line)
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt?, status: Int, newState: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                connected.set(true)
                this@BleGattTransport.gatt?.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connected.set(false)
                replies.clear()
                ready.countDown()
                onDisconnected?.invoke()
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt?, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                ready.countDown()
                return
            }
            val service = gatt?.getService(BleControlGatt.SERVICE_UUID)
            writeCharacteristic = service?.getCharacteristic(BleControlGatt.WRITE_UUID)
            val notify = service?.getCharacteristic(BleControlGatt.NOTIFY_UUID)
            if (notify != null) {
                gatt?.setCharacteristicNotification(notify, true)
                val descriptor = notify.getDescriptor(
                    UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
                )
                descriptor?.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                if (descriptor != null) gatt?.writeDescriptor(descriptor)
            }
            ready.countDown()
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt?,
            characteristic: BluetoothGattCharacteristic?,
            status: Int,
        ) {
            writeAck.countDown()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT < 33) {
                characteristic.value?.let { offerReply(String(it, StandardCharsets.UTF_8).trim()) }
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            offerReply(String(value, StandardCharsets.UTF_8).trim())
        }
    }

    fun connect(device: BluetoothDevice): Boolean {
        close()
        ready = java.util.concurrent.CountDownLatch(1)
        gatt = device.connectGatt(context, false, callback)
        return ready.await(BleControlGatt.CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS) &&
            writeCharacteristic != null && connected.get()
    }

    override fun write(line: String): String {
        val characteristic = writeCharacteristic
            ?: throw HidLinkException("GATT 写入特征不可用")
        repeat(BleControlGatt.MAX_WRITE_RETRIES + 1) { attempt ->
            writeAck = java.util.concurrent.CountDownLatch(1)
            characteristic.setValue(line.toByteArray(StandardCharsets.UTF_8))
            gatt?.writeCharacteristic(characteristic)
            if (!writeAck.await(BleControlGatt.REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                if (attempt == BleControlGatt.MAX_WRITE_RETRIES) {
                    throw HidLinkException("GATT 写入超时")
                }
                return@repeat
            }
            val reply = replies.poll(BleControlGatt.REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (reply != null) {
                replies.clear()
                return reply
            }
            if (attempt == BleControlGatt.MAX_WRITE_RETRIES) {
                throw HidLinkException("GATT 回复超时")
            }
        }
        throw HidLinkException("GATT 回复超时")
    }

    override fun state(): LinkState =
        if (connected.get() && writeCharacteristic != null) LinkState.CONNECTED else LinkState.DISCONNECTED

    override fun close() {
        connected.set(false)
        val current = gatt
        gatt = null
        writeCharacteristic = null
        replies.clear()
        current?.close()
    }
}
