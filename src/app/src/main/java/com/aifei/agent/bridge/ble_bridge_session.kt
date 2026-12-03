package com.aifei.agent.bridge

import android.bluetooth.BluetoothDevice
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 装配 GATT 传输、设备记忆与协议客户端：断连回调必须落到客户端，
 * 否则空闲态断连后重连不会触发 reset 释放（AC-001）。
 */
class BleBridgeSession internal constructor(
    private val transport: BleGattTransport,
    private val discovery: BleDeviceDiscovery,
    token: String,
    private val reconnectDelayMs: Long,
    private val resolveReconnectDevice: () -> BluetoothDevice?,
    private val connectTransport: (BluetoothDevice) -> Boolean,
    private val onStateChanged: (String) -> Unit = {},
) {
    constructor(
        transport: BleGattTransport,
        discovery: BleDeviceDiscovery,
        token: String,
        onStateChanged: (String) -> Unit = {},
    ) : this(
        transport = transport,
        discovery = discovery,
        token = token,
        reconnectDelayMs = BleControlGatt.RECONNECT_DELAY_MS,
        resolveReconnectDevice = { discovery.resolveLastDevice() },
        connectTransport = { transport.connect(it) },
        onStateChanged = onStateChanged,
    )
    val client: BleHidClient = BleHidClient(transport, token)
    private val reconnecting = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    @Volatile var autoReconnectEnabled: Boolean = true
    @Volatile
    private var reconnectThread: Thread? = null

    init {
        transport.onDisconnected = {
            if (!closed.get()) {
                client.onDisconnected()
                onStateChanged("disconnected")
                if (autoReconnectEnabled) autoReconnect()
            }
        }
    }

    fun connect(): Boolean {
        if (closed.get()) return false
        val device = discovery.resolveLastDevice() ?: discovery.bondedCandidates().firstOrNull()
            ?: return false
        return connect(device)
    }

    fun connect(device: BluetoothDevice): Boolean {
        if (closed.get()) return false
        if (!transport.connect(device)) {
            onStateChanged("connect_failed")
            return false
        }
        discovery.remember(device.address)
        client.connect()
        onStateChanged("connected")
        return true
    }

    /** 显式关闭会话并终止后台重连线程，防止旧会话重连后污染新会话状态。 */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        transport.onDisconnected = {}
        reconnectThread?.interrupt()
        reconnectThread = null
        runCatching { client.close() }
    }

    private fun autoReconnect() {
        if (!autoReconnectEnabled || closed.get() || !reconnecting.compareAndSet(false, true)) return
        val thread = Thread {
            try {
                repeat(BleControlGatt.MAX_RECONNECT_ATTEMPTS) {
                    if (closed.get()) return@Thread
                    try {
                        Thread.sleep(reconnectDelayMs)
                    } catch (_: InterruptedException) {
                        return@Thread
                    }
                    if (closed.get()) return@Thread
                    val device = resolveReconnectDevice() ?: return@repeat
                    val reconnected = try {
                        if (!connectTransport(device)) {
                            false
                        } else if (closed.get()) {
                            runCatching { transport.close() }
                            return@Thread
                        } else {
                            discovery.remember(device.address)
                            client.connect()
                            if (closed.get()) {
                                runCatching { client.close() }
                                return@Thread
                            }
                            true
                        }
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        runCatching { client.close() }
                        return@Thread
                    } catch (_: Exception) {
                        runCatching { transport.close() }
                        if (closed.get()) return@Thread
                        false
                    }
                    if (reconnected) {
                        onStateChanged("reconnected")
                        return@Thread
                    }
                }
                if (!closed.get()) {
                    onStateChanged("reconnect_failed")
                }
            } finally {
                reconnecting.set(false)
            }
        }.apply { isDaemon = true }
        reconnectThread = thread
        thread.start()
    }
}
