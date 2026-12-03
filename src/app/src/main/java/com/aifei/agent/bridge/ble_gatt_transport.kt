package com.aifei.agent.bridge

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
    const val REQUESTED_MTU = 517
    const val DEFAULT_MTU = 23
    const val ATT_HEADER_BYTES = 3

    // 必须与 src/firmware/hid_bridge/gatt_control.h 的私有服务保持一致（t033）。
    val SERVICE_UUID: UUID = UUID.fromString("a1fe0000-5a1e-4c1f-9a20-3d0b1c2e4f01")
    val WRITE_UUID: UUID = UUID.fromString("a1fe0001-5a1e-4c1f-9a20-3d0b1c2e4f01")
    val NOTIFY_UUID: UUID = UUID.fromString("a1fe0002-5a1e-4c1f-9a20-3d0b1c2e4f01")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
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

/** GATT 控制特征同时承载写入与回复通知，断连回调驱动复位重连。 */
@SuppressLint("MissingPermission")
class BleGattTransport(
    private val context: Context,
) : HidTransport {
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var connectedDevice: PeripheralIdentity? = null
    @Volatile private var writeCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile private var voiceControlCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile private var otaDataCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile private var otaNotifyCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile private var mtu = BleControlGatt.DEFAULT_MTU
    @Volatile private var writeStatus = BluetoothGatt.GATT_FAILURE
    private val commandLock = Any()
    private val emergencyLock = Any()
    private val attWriteLock = Any()
    private val commandEpoch = AtomicInteger()
    @Volatile private var commandReply: ReplySlot? = null
    @Volatile private var emergencyReply: ReplySlot? = null
    private val otaNotifyQueue = LinkedBlockingQueue<String>(32)
    private val connected = AtomicBoolean(false)
    private val serviceDiscoveryStarted = AtomicBoolean(false)
    private val serviceCacheRefreshed = AtomicBoolean(false)
    @Volatile private var writeAck = CountDownLatch(1)
    @Volatile private var ready = CountDownLatch(1)

    var onDisconnected: (() -> Unit)? = null
    var onAudioPacket: ((ByteArray) -> Unit)? = null

    private class ReplySlot(request: String) {
        val requestId = request.substringBefore(' ').toIntOrNull()
        val lines = LinkedBlockingQueue<String>(1)
    }

    private fun offerReply(line: String) {
        if (line.startsWith("status ") || line.startsWith("warn ")) return
        val id = line.substringBefore(' ').toIntOrNull()
        val urgent = emergencyReply
        val normal = commandReply
        when {
            urgent != null && id != null && urgent.requestId == id -> urgent.lines.offer(line)
            normal != null && (id == null || normal.requestId == id) -> normal.lines.offer(line)
            urgent != null && id == null -> urgent.lines.offer(line)
        }
    }

    private fun interruptWaiters() {
        commandEpoch.incrementAndGet()
        commandReply?.lines?.offer("")
        emergencyReply?.lines?.offer("")
        otaNotifyQueue.offer("")
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt?, status: Int, newState: Int) {
            if (gatt == null || gatt !== this@BleGattTransport.gatt) return
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                if (!gatt.requestMtu(BleControlGatt.REQUESTED_MTU)) ready.countDown()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val wasConnected = connected.getAndSet(false)
                interruptWaiters()
                writeStatus = BluetoothGatt.GATT_FAILURE
                writeAck.countDown()
                ready.countDown()
                if (wasConnected) onDisconnected?.invoke()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (gatt !== this@BleGattTransport.gatt) return
            // An existing Android ACL can report its negotiated MTU more than once.
            if (!serviceDiscoveryStarted.compareAndSet(false, true)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                ready.countDown()
                return
            }
            this@BleGattTransport.mtu = mtu
            if (!gatt.discoverServices()) ready.countDown()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt?, status: Int) {
            if (gatt == null || gatt !== this@BleGattTransport.gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                ready.countDown()
                return
            }
            if (gatt.getService(BleOtaGatt.SERVICE_UUID) == null &&
                serviceCacheRefreshed.compareAndSet(false, true) &&
                refreshGattCache(gatt) &&
                gatt.discoverServices()
            ) {
                android.util.Log.i("BleGattTransport", "Refreshed GATT cache for OTA service discovery")
                return
            }
            val characteristic = gatt.getService(BleControlGatt.SERVICE_UUID)
                ?.getCharacteristic(BleControlGatt.WRITE_UUID)
            val descriptor = characteristic?.getDescriptor(BleControlGatt.CCCD_UUID)
            if (descriptor == null || !gatt.setCharacteristicNotification(characteristic, true)) {
                ready.countDown()
                return
            }
            val started = BleVoiceGatt.writeDescriptorCompat(
                gatt, descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            )
            if (!started) ready.countDown()
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (gatt !== this@BleGattTransport.gatt || descriptor.uuid != BleControlGatt.CCCD_UUID) return
            when (descriptor.characteristic.uuid) {
                BleControlGatt.WRITE_UUID -> {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        ready.countDown()
                        return
                    }
                    writeCharacteristic = descriptor.characteristic
                    if (!subscribeVoiceIfPresent(gatt) && !subscribeOtaIfPresent(gatt)) {
                        connected.set(true)
                        ready.countDown()
                    }
                }
                BleVoiceGatt.AUDIO_UUID -> {
                    if (!subscribeOtaIfPresent(gatt)) {
                        connected.set(true)
                        ready.countDown()
                    }
                }
                BleOtaGatt.NOTIFY_UUID -> {
                    android.util.Log.i("BleGattTransport", "OTA notify CCCD write status=$status")
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        val otaSvc = gatt.getService(BleOtaGatt.SERVICE_UUID)
                        otaDataCharacteristic = otaSvc?.getCharacteristic(BleOtaGatt.DATA_UUID)
                        otaNotifyCharacteristic = descriptor.characteristic
                    } else {
                        otaDataCharacteristic = null
                        otaNotifyCharacteristic = null
                    }
                    connected.set(true)
                    ready.countDown()
                }
            }
        }

        private fun subscribeVoiceIfPresent(gatt: BluetoothGatt): Boolean {
            val voiceSvc = gatt.getService(BleVoiceGatt.SERVICE_UUID) ?: return false
            voiceControlCharacteristic = voiceSvc.getCharacteristic(BleVoiceGatt.CONTROL_UUID)
            val audioChar = voiceSvc.getCharacteristic(BleVoiceGatt.AUDIO_UUID) ?: return false
            val cccd = audioChar.getDescriptor(BleControlGatt.CCCD_UUID) ?: return false
            if (!gatt.setCharacteristicNotification(audioChar, true)) return false
            return BleVoiceGatt.writeDescriptorCompat(
                gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            )
        }

        private fun subscribeOtaIfPresent(gatt: BluetoothGatt): Boolean {
            otaDataCharacteristic = null
            otaNotifyCharacteristic = null
            val otaSvc = gatt.getService(BleOtaGatt.SERVICE_UUID) ?: run {
                android.util.Log.w("BleGattTransport", "OTA service unavailable services=${gatt.services.map { it.uuid }}")
                return false
            }
            otaSvc.getCharacteristic(BleOtaGatt.DATA_UUID) ?: run {
                android.util.Log.w("BleGattTransport", "OTA DATA_UUID missing")
                return false
            }
            val notifyChar = otaSvc.getCharacteristic(BleOtaGatt.NOTIFY_UUID) ?: run {
                android.util.Log.w("BleGattTransport", "OTA NOTIFY_UUID missing")
                return false
            }
            val cccd = notifyChar.getDescriptor(BleControlGatt.CCCD_UUID) ?: run {
                android.util.Log.w("BleGattTransport", "OTA NOTIFY CCCD missing")
                return false
            }
            if (!gatt.setCharacteristicNotification(notifyChar, true)) {
                android.util.Log.w("BleGattTransport", "setCharacteristicNotification failed for OTA NOTIFY")
                return false
            }
            val started = BleVoiceGatt.writeDescriptorCompat(
                gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            )
            if (!started) android.util.Log.w("BleGattTransport", "writeDescriptorCompat failed for OTA NOTIFY")
            return started
        }

        private fun refreshGattCache(gatt: BluetoothGatt): Boolean = runCatching {
            (gatt.javaClass.getMethod("refresh").invoke(gatt) as? Boolean) == true
        }.getOrDefault(false)

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt?,
            characteristic: BluetoothGattCharacteristic?,
            status: Int,
        ) {
            val uuid = characteristic?.uuid
            if (gatt == null || gatt !== this@BleGattTransport.gatt ||
                (uuid != BleControlGatt.WRITE_UUID &&
                    uuid != BleVoiceGatt.CONTROL_UUID &&
                    uuid != BleOtaGatt.DATA_UUID)
            ) return
            writeStatus = status
            writeAck.countDown()
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT >= 33 || gatt !== this@BleGattTransport.gatt) return
            when (characteristic.uuid) {
                BleControlGatt.WRITE_UUID -> characteristic.value?.let { offerReply(String(it, StandardCharsets.UTF_8).trim()) }
                BleVoiceGatt.AUDIO_UUID -> characteristic.value?.let { onAudioPacket?.invoke(it) }
                BleOtaGatt.NOTIFY_UUID -> characteristic.value?.let { otaNotifyQueue.offer(String(it, StandardCharsets.UTF_8).trim()) }
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (gatt !== this@BleGattTransport.gatt) return
            when (characteristic.uuid) {
                BleControlGatt.WRITE_UUID -> offerReply(String(value, StandardCharsets.UTF_8).trim())
                BleVoiceGatt.AUDIO_UUID -> onAudioPacket?.invoke(value)
                BleOtaGatt.NOTIFY_UUID -> otaNotifyQueue.offer(String(value, StandardCharsets.UTF_8).trim())
            }
        }
    }

    fun connect(device: BluetoothDevice): Boolean {
        close()
        otaNotifyQueue.clear()
        ready = CountDownLatch(1)
        serviceDiscoveryStarted.set(false)
        serviceCacheRefreshed.set(false)
        connectedDevice = PeripheralIdentity(address = device.address, name = device.name)
        gatt = device.connectGatt(context, false, callback)
        val ok = try {
            gatt != null && ready.await(BleControlGatt.CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS) && connected.get()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (ok) return true
        close()
        return false
    }

    override fun peripheralIdentity(): PeripheralIdentity? = connectedDevice

    override fun write(line: String): String = writeCurrent(line) { true }

    override fun writeCurrent(line: String, isCurrent: () -> Boolean): String {
        val epoch = commandEpoch.get()
        return synchronized(commandLock) {
            if (emergencyReply != null) throw HidLinkException("急停进行中，拒绝指令")
            val slot = ReplySlot(line)
            commandReply = slot
            try {
                exchange(line, slot, epoch, isCurrent)
            } finally {
                commandReply = null
            }
        }
    }

    override fun writeEmergency(line: String): String = synchronized(emergencyLock) {
        val slot = ReplySlot(line)
        emergencyReply = slot
        val epoch = commandEpoch.incrementAndGet()
        try {
            exchange(line, slot, epoch) { true }
        } finally {
            emergencyReply = null
        }
    }

    private fun exchange(
        line: String,
        slot: ReplySlot,
        epoch: Int,
        isCurrent: () -> Boolean,
    ): String {
        val connection = gatt ?: throw HidLinkException("GATT 链路未连接")
        val characteristic = writeCharacteristic
            ?: throw HidLinkException("GATT 写入特征不可用")
        val value = line.toByteArray(StandardCharsets.UTF_8)
        val maxBytes = minOf(mtu - BleControlGatt.ATT_HEADER_BYTES, HidProtocol.MAX_REQUEST_BYTES)
        if (value.size > maxBytes) throw HidLinkException("GATT 帧超过链路可用的 $maxBytes 字节")
        repeat(BleControlGatt.MAX_WRITE_RETRIES + 1) {
            writeFrame(connection, characteristic, value, epoch, isCurrent)
            val reply = slot.lines.poll(BleControlGatt.REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (reply != null) {
                if (reply.isEmpty()) throw HidLinkException("GATT 链路已断开")
                return reply
            }
        }
        throw HidLinkException("GATT 回复超时")
    }

    private fun writeFrame(
        connection: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        epoch: Int,
        isCurrent: () -> Boolean,
    ) = synchronized(attWriteLock) {
        // Android allows one ATT operation at a time. Release this lock after
        // the ATT acknowledgement so emergency reset can precede a gesture reply.
        if (epoch != commandEpoch.get() || !isCurrent()) {
            throw HidLinkException("指令已由急停或断连取消")
        }
        if (!connected.get() || connection !== gatt) throw HidLinkException("GATT 链路已断开")
        writeStatus = BluetoothGatt.GATT_FAILURE
        writeAck = CountDownLatch(1)
        val started = BleVoiceGatt.writeCharacteristicCompat(connection, characteristic, value)
        if (!started) throw HidLinkException("GATT 写入未启动")
        if (!writeAck.await(BleControlGatt.REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            throw HidLinkException("GATT 写入超时")
        }
        if (writeStatus != BluetoothGatt.GATT_SUCCESS) {
            throw HidLinkException("GATT 写入失败（状态 $writeStatus）")
        }
    }

    /** 向外设语音控制特征写入单字节指令：'m' 静音、'u' 解除静音、'l' 开启免唤醒续听。 */
    internal fun hasVoiceControl(): Boolean = voiceControlCharacteristic != null

    fun writeVoiceControl(cmd: Byte): Boolean = synchronized(attWriteLock) {
        val connection = gatt ?: return false
        val chr = voiceControlCharacteristic ?: return false
        if (!connected.get()) return false
        writeStatus = BluetoothGatt.GATT_FAILURE
        writeAck = CountDownLatch(1)
        val started = BleVoiceGatt.writeCharacteristicCompat(connection, chr, byteArrayOf(cmd))
        if (!started) {
            android.util.Log.w("BleGattTransport", "writeVoiceControl start failed cmd=$cmd props=${chr.properties}")
            return false
        }
        val ok = try {
            writeAck.await(BleControlGatt.REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!ok || writeStatus != BluetoothGatt.GATT_SUCCESS) {
            android.util.Log.w("BleGattTransport", "writeVoiceControl cmd=$cmd ok=$ok status=$writeStatus")
        }
        ok && writeStatus == BluetoothGatt.GATT_SUCCESS
    }

    internal fun hasOtaService(): Boolean =
        otaDataCharacteristic != null && otaNotifyCharacteristic != null

    internal fun otaMaxPayloadBytes(): Int =
        (mtu - BleControlGatt.ATT_HEADER_BYTES - BleOtaGatt.PACKET_HEADER_BYTES)
            .coerceAtMost(BleOtaGatt.MAX_CHUNK_PAYLOAD)

    internal fun drainOtaNotifications() {
        otaNotifyQueue.clear()
    }

    internal fun pollOtaNotify(timeoutMs: Long): String {
        if (!connected.get()) throw HidLinkException("GATT 链路已断开")
        val msg = otaNotifyQueue.poll(timeoutMs, TimeUnit.MILLISECONDS)
        if (msg == null) {
            if (!connected.get()) throw HidLinkException("GATT 链路已断开")
            throw HidLinkException("OTA 确认超时")
        }
        if (msg.isEmpty() || !connected.get()) throw HidLinkException("GATT 链路已断开")
        return msg
    }

    internal fun writeOtaChunk(packet: ByteArray, withResponse: Boolean) = synchronized(attWriteLock) {
        val connection = gatt ?: throw HidLinkException("GATT 链路未连接")
        val chr = otaDataCharacteristic ?: throw HidLinkException("外设固件不支持 BLE OTA 服务")
        if (!connected.get() || connection !== gatt) throw HidLinkException("GATT 链路已断开")
        val maxBytes = mtu - BleControlGatt.ATT_HEADER_BYTES
        if (packet.size > maxBytes) throw HidLinkException("OTA 分块超过链路 MTU ($maxBytes 字节)")
        writeStatus = BluetoothGatt.GATT_FAILURE
        writeAck = CountDownLatch(1)
        val writeType = if (withResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        val started = BleVoiceGatt.writeCharacteristicCompat(connection, chr, packet, writeType)
        if (!started) throw HidLinkException("OTA 分块写入未启动")
        if (!writeAck.await(BleControlGatt.REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            throw HidLinkException("OTA 分块写入超时")
        }
        if (writeStatus != BluetoothGatt.GATT_SUCCESS) {
            throw HidLinkException("OTA 分块写入失败（状态 $writeStatus）")
        }
    }

    override fun state(): LinkState =
        if (connected.get() && writeCharacteristic != null) LinkState.CONNECTED else LinkState.DISCONNECTED

    override fun close() {
        connected.set(false)
        val current = gatt
        gatt = null
        connectedDevice = null
        writeCharacteristic = null
        voiceControlCharacteristic = null
        otaDataCharacteristic = null
        otaNotifyCharacteristic = null
        mtu = BleControlGatt.DEFAULT_MTU
        ready.countDown()
        writeStatus = BluetoothGatt.GATT_FAILURE
        writeAck.countDown()
        interruptWaiters()
        current?.close()
    }
}
