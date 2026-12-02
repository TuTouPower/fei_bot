package com.aifei.agent.bridge

import android.bluetooth.BluetoothDevice
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 装配 GATT 传输、设备记忆与协议客户端：断连回调必须落到客户端，
 * 否则空闲态断连后重连不会触发 reset 释放（AC-001）。
 */
class BleBridgeSession(
    private val transport: BleGattTransport,
    private val discovery: BleDeviceDiscovery,
    token: String,
    private val onStateChanged: (String) -> Unit = {},
) {
    val client: BleHidClient = BleHidClient(transport, token)
    private val reconnecting = AtomicBoolean(false)

    init {
        transport.onDisconnected = {
            client.onDisconnected()
            onStateChanged("disconnected")
            autoReconnect()
        }
    }

    fun connect(): Boolean {
        val device = discovery.resolveLastDevice() ?: discovery.bondedCandidates().firstOrNull()
            ?: return false
        return connect(device)
    }

    fun connect(device: BluetoothDevice): Boolean {
        if (!transport.connect(device)) {
            onStateChanged("connect_failed")
            return false
        }
        discovery.remember(device.address)
        client.connect()
        onStateChanged("connected")
        return true
    }

    private fun autoReconnect() {
        if (!reconnecting.compareAndSet(false, true)) return
        Thread {
            repeat(BleControlGatt.MAX_RECONNECT_ATTEMPTS) {
                Thread.sleep(BleControlGatt.RECONNECT_DELAY_MS)
                val device = discovery.resolveLastDevice() ?: return@repeat
                if (transport.connect(device)) {
                    discovery.remember(device.address)
                    client.connect()
                    onStateChanged("reconnected")
                    reconnecting.set(false)
                    return@Thread
                }
            }
            onStateChanged("reconnect_failed")
            reconnecting.set(false)
        }.apply { isDaemon = true }.start()
    }
}
