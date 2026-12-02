package com.aifei.agent.bridge

enum class LinkState { CONNECTED, DISCONNECTED }

interface HidTransport {
    fun write(line: String): String
    fun state(): LinkState
    fun close()
}

class HidLinkException(message: String) : Exception(message)

/**
 * BLE GATT 控制客户端的协议层：编号指令、鉴权、队列上限、断连复位与急停。
 * 传输实现由 [HidTransport] 注入，便于 JVM 单测覆盖全部状态迁移。
 */
class BleHidClient(
    private val transport: HidTransport,
    private val token: String,
    private val maxPending: Int = 4,
) {
    private var nextId = 1
    private val pending = mutableListOf<Int>()
    private var authenticated = false
    private var resetOnReconnect = false
    var disconnectCount: Int = 0
        private set

    val connected: Boolean
        get() = transport.state() == LinkState.CONNECTED && authenticated

    val pendingCount: Int
        get() = pending.size

    fun connect() {
        if (transport.state() != LinkState.CONNECTED) {
            throw HidLinkException("BLE 链路未连接，拒绝鉴权")
        }
        val reply = transport.write("hello $token").trim()
        if (reply != "ok hello") {
            throw HidLinkException("鉴权失败: $reply")
        }
        authenticated = true
        if (resetOnReconnect) {
            resetOnReconnect = false
            send("reset")
        }
    }

    fun send(command: String): String {
        if (!connected) throw HidLinkException("链路不可用，拒绝指令")
        if (pending.size >= maxPending) {
            throw HidLinkException("待发队列已满（上限 $maxPending），拒绝堆积")
        }
        val id = nextId++
        pending.add(id)
        return try {
            val reply = transport.write(HidProtocol.buildRequest(id, command))
            HidProtocol.replyPayload(reply, id) ?: throw HidLinkException("收到非本指令回复: $reply")
        } catch (error: HidProtocolException) {
            throw HidLinkException(error.message ?: "指令被拒绝")
        } catch (error: HidLinkException) {
            throw error
        } catch (error: Exception) {
            markDisconnected()
            throw HidLinkException("指令收发失败: ${error.message}")
        } finally {
            pending.remove(id)
        }
    }

    fun status(): HidMode = HidProtocol.parseMode(send("status"))

    /** 急停：先清空待发队列，再下发物理全键释放（固件 reset）。 */
    fun emergencyStop() {
        pending.clear()
        if (connected) {
            try {
                send("reset")
                return
            } catch (_: HidLinkException) {
            }
        }
        resetOnReconnect = true
    }

    /** 由 GATT 回调在断连时调用：清队列并要求重连后先复位释放。 */
    fun onDisconnected() {
        markDisconnected()
    }

    private fun markDisconnected() {
        authenticated = false
        pending.clear()
        resetOnReconnect = true
        disconnectCount++
    }

    fun close() {
        transport.close()
        markDisconnected()
    }
}
