package com.aifei.agent.bridge

enum class LinkState { CONNECTED, DISCONNECTED }

data class PeripheralIdentity(
    val address: String,
    val name: String? = null,
)

data class HidStatus(
    val mode: HidMode,
    val bleAbsCapable: Boolean,
    val pathGuard: Boolean,
    val keyboardEnabled: Boolean = false,
    val blePaired: Boolean? = null,
    val pairingWindowOpen: Boolean? = null,
    val pairingWindowRemainingSec: Int? = null,
)

interface HidTransport {
    fun write(line: String): String
    fun writeCurrent(line: String, isCurrent: () -> Boolean): String {
        if (!isCurrent()) throw HidLinkException("指令已由急停或断连取消")
        return write(line)
    }
    fun writeEmergency(line: String): String = write(line)
    fun state(): LinkState
    fun peripheralIdentity(): PeripheralIdentity? = null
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
    private class SessionAuthExpiredException : Exception()

    private val stateLock = Any()
    private val authLock = Any()
    private var nextId = 1
    private var authEpoch = 0
    private val pending = mutableListOf<Int>()
    private var authenticated = false
    private var resetOnReconnect = false
    private var stopping = false
    @Volatile internal var stopEpoch = 0
        private set
    @Volatile
    var disconnectCount: Int = 0
        private set

    val connected: Boolean
        get() = synchronized(stateLock) { transport.state() == LinkState.CONNECTED && authenticated }

    val peripheralIdentity: PeripheralIdentity?
        get() = transport.peripheralIdentity()

    val pendingCount: Int
        get() = synchronized(stateLock) { pending.size }

    fun connect() = authenticateSession(expectedAuthEpoch = null, expectedStopEpoch = null)

    private fun authenticateSession(expectedAuthEpoch: Int?, expectedStopEpoch: Int?) {
        synchronized(authLock) {
            val shouldHandshake = synchronized(stateLock) {
                if (stopping || (expectedStopEpoch != null && expectedStopEpoch != stopEpoch)) {
                    throw HidLinkException("指令已由急停或断连取消")
                }
                expectedAuthEpoch == null || authEpoch == expectedAuthEpoch
            }
            if (!shouldHandshake) return
            if (transport.state() != LinkState.CONNECTED) {
                if (expectedAuthEpoch != null) markDisconnected()
                throw HidLinkException("BLE 链路未连接，拒绝鉴权")
            }
            val reply = try {
                transport.write("hello $token").trim()
            } catch (error: Exception) {
                markDisconnected()
                throw HidLinkException("BLE 鉴权通信失败: ${error.message}")
            }
            if (reply != "ok hello") {
                markDisconnected()
                throw HidLinkException("BLE 鉴权失败")
            }
            val needsReset = synchronized(stateLock) {
                if (stopping || transport.state() != LinkState.CONNECTED ||
                    (expectedStopEpoch != null && expectedStopEpoch != stopEpoch)
                ) {
                    if (transport.state() != LinkState.CONNECTED || expectedStopEpoch != null) {
                        markDisconnected()
                    }
                    throw HidLinkException("指令已由急停或断连取消")
                }
                authenticated = true
                resetOnReconnect
            }
            if (needsReset) {
                try {
                    send("reset", expectedStopEpoch = expectedStopEpoch, allowReauth = false)
                } catch (error: Exception) {
                    markDisconnected()
                    throw error
                }
            }
            synchronized(stateLock) {
                if (needsReset) resetOnReconnect = false
                authEpoch++
            }
        }
    }

    fun send(command: String): String = send(command, expectedStopEpoch = null)

    internal fun sendInGesture(command: String, expectedStopEpoch: Int): String =
        send(command, expectedStopEpoch)

    private fun send(
        command: String,
        expectedStopEpoch: Int?,
        allowReauth: Boolean = true,
    ): String {
        val (id, capturedAuthEpoch, capturedStopEpoch) = synchronized(stateLock) {
            if (stopping || (expectedStopEpoch != null && expectedStopEpoch != stopEpoch)) {
                throw HidLinkException("指令已由急停或断连取消")
            }
            if (!connected) throw HidLinkException("链路不可用，拒绝指令")
            if (pending.size >= maxPending) {
                throw HidLinkException("待发队列已满（上限 $maxPending），拒绝堆积")
            }
            Triple(nextId++.also { pending.add(it) }, authEpoch, stopEpoch)
        }
        return try {
            exchange(id, command) { request ->
                transport.writeCurrent(request) {
                    synchronized(stateLock) { id in pending }
                }
            }
        } catch (_: SessionAuthExpiredException) {
            synchronized(stateLock) { pending.remove(id) }
            val canRetry = allowReauth &&
                expectedStopEpoch == null &&
                transport.state() == LinkState.CONNECTED &&
                synchronized(stateLock) { !stopping && stopEpoch == capturedStopEpoch }
            if (canRetry) {
                authenticateSession(
                    expectedAuthEpoch = capturedAuthEpoch,
                    expectedStopEpoch = capturedStopEpoch,
                )
                return send(
                    command,
                    expectedStopEpoch = capturedStopEpoch,
                    allowReauth = false,
                )
            }
            markDisconnected()
            throw HidLinkException("BLE 会话鉴权已失效")
        } finally {
            synchronized(stateLock) { pending.remove(id) }
        }
    }

    private fun exchange(id: Int, command: String, write: (String) -> String): String {
        return try {
            val reply = write(HidProtocol.buildRequest(id, command))
            HidProtocol.replyPayload(reply, id) ?: run {
                if (reply.trim() == "err auth") throw SessionAuthExpiredException()
                throw HidLinkException("收到非本指令回复: $reply")
            }
        } catch (error: SessionAuthExpiredException) {
            throw error
        } catch (error: HidProtocolException) {
            throw HidLinkException(error.message ?: "指令被拒绝")
        } catch (error: HidLinkException) {
            throw error
        } catch (error: Exception) {
            markDisconnected()
            throw HidLinkException("指令收发失败: ${error.message}")
        }
    }

    fun statusInfo(): HidStatus = try {
        HidProtocol.parseStatus(send("status"))
    } catch (error: HidProtocolException) {
        throw HidLinkException(error.message ?: "状态响应非法")
    }

    fun status(): HidMode = statusInfo().mode

    fun wakeList(): WakeWordCatalog = try {
        HidProtocol.parseWakeList(send("wake_list"))
    } catch (error: HidProtocolException) {
        throw HidLinkException(error.message ?: "唤醒词列表响应非法")
    }

    fun wakeSet(wordId: String): Boolean {
        val normalized = wordId.trim()
        if (normalized.isEmpty() || normalized.any { it.isWhitespace() }) {
            throw HidLinkException("非法唤醒词标识: $wordId")
        }
        return send("wake_set $normalized") == "ok"
    }

    /** 受控解除当前主人绑定并重开外设 3 分钟配对窗口。 */
    fun unpair(): Boolean {
        val ok = send("unpair") == "ok"
        if (ok) {
            synchronized(stateLock) {
                authenticated = false
                stopEpoch++
                pending.clear()
                resetOnReconnect = false
            }
        }
        return ok
    }

    /** 急停可越过正在等待应答的手势，且不占普通待发队列。 */
    fun emergencyStop() {
        val id = synchronized(stateLock) {
            if (stopping) return
            stopEpoch++
            pending.clear()
            if (!connected) {
                resetOnReconnect = true
                return
            }
            stopping = true
            nextId++
        }
        try {
            exchange(id, "reset", transport::writeEmergency)
        } catch (_: SessionAuthExpiredException) {
            synchronized(stateLock) { resetOnReconnect = true }
        } catch (_: HidLinkException) {
            synchronized(stateLock) { resetOnReconnect = true }
        } finally {
            synchronized(stateLock) { stopping = false }
        }
    }

    /** 由 GATT 回调在断连时调用：清队列并要求重连后先复位释放。 */
    fun onDisconnected() {
        markDisconnected()
    }

    private fun markDisconnected() {
        synchronized(stateLock) {
            authenticated = false
            stopEpoch++
            pending.clear()
            resetOnReconnect = true
            disconnectCount++
        }
    }

    fun close() {
        transport.close()
        markDisconnected()
    }
}
