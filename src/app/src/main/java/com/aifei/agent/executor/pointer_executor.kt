package com.aifei.agent.executor

import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.HidMode
import com.aifei.agent.bridge.HidProtocol
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

class ExecutorAborted(message: String) : Exception(message)

data class ExecutorConfig(
    val width: Int = 1080,
    val height: Int = 2400,
    val gain: Double = 2.04167,
    val axisStep: Int = 4,
    val diagStep: Int = 2,
    val maxAxisChunk: Int = 600,
    val maxDiagChunk: Int = 300,
    val homeDelta: Int = -656,
    val homeStep: Int = 40,
    val maxSteps: Int = 400,
    val tolerancePx: Double = 6.0,
    val maxCorrections: Int = 3,
)

/**
 * 三路径统一执行器：
 * - 有线连接优先使用 USB 绝对直点（`USB_ABS`）；
 * - 蓝牙无线默认优先使用蓝牙绝对触控（`BLE_ABS`），并在首轮通过能力探测验证目标机型是否响应；
 * - 探测确认目标机型不响应或用户手动切回相对模式时，自动切回蓝牙相对鼠标步进（`BLE_REL`）并持久化偏好。
 * 任一路径切换都会清空相对光标记忆，异常或断连立即释放按住状态，绝不盲点。
 */
class PointerExecutor(
    private val client: BleHidClient,
    private val config: ExecutorConfig = ExecutorConfig(),
    private val cursorReader: (() -> Pair<Double, Double>)? = null,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val preferenceStore: BlePointerPreferenceStore? = null,
    private val deviceKey: String = SharedPrefsBlePointerPreferenceStore.DEFAULT_DEVICE_KEY,
    private val bleAbsProbe: BleAbsProbe? = null,
) {
    private var cursorCounts: Pair<Int, Int>? = null
    private var lastEffectiveMode: HidMode? = null
    private var lastDisconnectCount = client.disconnectCount
    private var steps = 0
    private var gestureEpoch = 0
    private var guardedMode: HidMode? = null

    fun tap(nx: Int, ny: Int) = withMode { mode ->
        if (isAbsolute(mode)) {
            sendPointer("tap ${HidProtocol.axis(nx)} ${HidProtocol.axis(ny)}")
        } else {
            moveTo(nx, ny)
            sendPointer("click")
        }
    }

    fun longPress(nx: Int, ny: Int, ms: Int) = withMode { mode ->
        if (isAbsolute(mode)) {
            sendPointer("hold ${HidProtocol.axis(nx)} ${HidProtocol.axis(ny)} $ms")
        } else {
            moveTo(nx, ny)
            sendPointer("press")
            sleeper(ms.toLong())
            sendPointer("release")
        }
    }

    fun swipe(nx1: Int, ny1: Int, nx2: Int, ny2: Int, durationMs: Int) = withMode { mode ->
        if (isAbsolute(mode)) {
            sendPointer(
                "swipe ${HidProtocol.axis(nx1)} ${HidProtocol.axis(ny1)} " +
                    "${HidProtocol.axis(nx2)} ${HidProtocol.axis(ny2)} $durationMs"
            )
        } else {
            moveTo(nx1, ny1)
            val target = targetCounts(nx2, ny2)
            val current = cursorCounts!!
            sendPointer("press")
            moveDiagonal(target.first - current.first, target.second - current.second)
            cursorCounts = target
            sleeper(durationMs.toLong())
            sendPointer("release")
        }
    }

    private fun isAbsolute(mode: HidMode): Boolean =
        mode == HidMode.USB_ABS || mode == HidMode.BLE_ABS

    private inline fun withMode(action: (HidMode) -> Unit) {
        gestureEpoch = client.stopEpoch
        val status = try {
            client.statusInfo()
        } catch (error: Exception) {
            safeRelease()
            throw ExecutorAborted("状态读取失败，拒绝动作: ${error.message}")
        }
        if (status.mode == HidMode.UNKNOWN) {
            safeRelease()
            throw ExecutorAborted("未知执行模式，拒绝动作")
        }
        steps = 0
        try {
            val effectiveMode = resolveEffectiveMode(status.mode, status.bleAbsCapable)
            if (status.mode != lastEffectiveMode || effectiveMode != lastEffectiveMode ||
                isAbsolute(effectiveMode) || lastDisconnectCount != client.disconnectCount
            ) {
                cursorCounts = null
            }
            lastEffectiveMode = effectiveMode
            lastDisconnectCount = client.disconnectCount
            guardedMode = effectiveMode.takeIf { status.pathGuard }
            action(effectiveMode)
        } catch (error: ExecutorAborted) {
            safeRelease()
            throw error
        } catch (error: Exception) {
            safeRelease()
            throw ExecutorAborted("执行失败: ${error.message}")
        } finally {
            guardedMode = null
        }
    }

    private fun resolveEffectiveMode(reported: HidMode, bleAbsCapable: Boolean): HidMode {
        if (reported == HidMode.USB_ABS) return reported

        return when (preferenceStore?.loadPolicy() ?: BlePointerPolicy.AUTO) {
            BlePointerPolicy.FORCE_REL -> switchToBleRel(reported)
            BlePointerPolicy.FORCE_ABS -> {
                if (reported == HidMode.BLE_ABS) return reported
                if (!bleAbsCapable) throw ExecutorAborted("当前外设固件不支持蓝牙绝对触控")
                val actual = switchBleMode("abs")
                if (actual == HidMode.BLE_REL) throw ExecutorAborted("当前蓝牙触控报告不可用")
                actual
            }
            BlePointerPolicy.AUTO -> resolveAutoBleMode(reported, bleAbsCapable)
        }
    }

    private fun resolveAutoBleMode(reported: HidMode, bleAbsCapable: Boolean): HidMode {
        if (!bleAbsCapable && reported != HidMode.BLE_ABS) return reported

        val outcome = preferenceStore?.loadDeviceProbe(deviceKey) ?: BleAbsProbeOutcome.UNKNOWN
        return when (outcome) {
            BleAbsProbeOutcome.UNSUPPORTED -> switchToBleRel(reported)
            BleAbsProbeOutcome.SUPPORTED ->
                if (reported == HidMode.BLE_ABS) reported else switchBleMode("abs")
            BleAbsProbeOutcome.UNKNOWN -> {
                val probe = bleAbsProbe ?: return reported
                val supported = probe.verifyBleAbs(client)
                if (!supported) {
                    val actual = switchToBleRel(reported)
                    if (actual == HidMode.BLE_REL) {
                        preferenceStore?.saveDeviceProbe(deviceKey, BleAbsProbeOutcome.UNSUPPORTED)
                    }
                    return actual
                }
                val actual = if (reported == HidMode.BLE_ABS) reported else switchBleMode("abs")
                if (actual == HidMode.BLE_ABS) {
                    preferenceStore?.saveDeviceProbe(deviceKey, BleAbsProbeOutcome.SUPPORTED)
                }
                actual
            }
        }
    }

    private fun switchToBleRel(current: HidMode): HidMode =
        if (current == HidMode.BLE_ABS) switchBleMode("rel") else current

    private fun switchBleMode(mode: String): HidMode {
        client.sendInGesture("ble_mode $mode", gestureEpoch)
        val actual = client.status()
        if (actual == HidMode.UNKNOWN) throw ExecutorAborted("模式切换后无法确认执行路径")
        return actual
    }

    private fun targetCounts(nx: Int, ny: Int): Pair<Int, Int> {
        val x = HidProtocol.axis(nx).toDouble() / 32767.0 * config.width / config.gain
        val y = HidProtocol.axis(ny).toDouble() / 32767.0 * config.height / config.gain
        val maxX = (config.width / config.gain).roundToInt()
        val maxY = (config.height / config.gain).roundToInt()
        return Pair(x.roundToInt().coerceIn(0, maxX), y.roundToInt().coerceIn(0, maxY))
    }

    private fun moveTo(nx: Int, ny: Int) {
        val target = targetCounts(nx, ny)
        if (cursorCounts == null) home()
        val current = cursorCounts!!
        moveAxis(target.first - current.first, target.second - current.second)
        cursorCounts = target
        if (cursorReader != null) calibrate(target)
    }

    private fun home() {
        sendMove(config.homeDelta, config.homeDelta, config.homeStep)
        sleeper(30)
        sendMove(config.homeDelta, config.homeDelta, config.homeStep)
        sleeper(30)
        cursorCounts = Pair(0, 0)
    }

    private fun moveAxis(dx: Int, dy: Int) {
        moveOneAxis("x", dx)
        moveOneAxis("y", dy)
    }

    private fun moveOneAxis(name: String, delta: Int) {
        var remaining = delta
        while (remaining != 0) {
            val chunk = remaining.coerceIn(-config.maxAxisChunk, config.maxAxisChunk)
            if (name == "x") {
                sendMove(chunk, 0, config.axisStep)
            } else {
                sendMove(0, chunk, config.axisStep)
            }
            remaining -= chunk
        }
    }

    private fun moveDiagonal(dx: Int, dy: Int) {
        if (dx == 0 || dy == 0) {
            moveAxis(dx, dy)
            return
        }
        val segments = maxOf(
            ceil(abs(dx).toDouble() / config.maxDiagChunk).toInt(),
            ceil(abs(dy).toDouble() / config.maxDiagChunk).toInt(),
        ).coerceAtLeast(1)
        var sentX = 0
        var sentY = 0
        for (index in 1..segments) {
            val nextX = (dx.toDouble() * index / segments).roundToInt()
            val nextY = (dy.toDouble() * index / segments).roundToInt()
            sendMove(nextX - sentX, nextY - sentY, config.diagStep)
            sentX = nextX
            sentY = nextY
        }
    }

    private fun calibrate(target: Pair<Int, Int>) {
        val reader = cursorReader ?: return
        val targetPx = Pair(target.first * config.gain, target.second * config.gain)
        repeat(config.maxCorrections.coerceAtLeast(0)) {
            val (actualX, actualY) = reader()
            val errorX = targetPx.first - actualX
            val errorY = targetPx.second - actualY
            if (hypot(errorX, errorY) <= config.tolerancePx) return
            val correctionX = (errorX / config.gain).roundToInt()
            val correctionY = (errorY / config.gain).roundToInt()
            if (correctionX == 0 && correctionY == 0) return
            moveAxis(correctionX, correctionY)
        }
        val (actualX, actualY) = reader()
        val error = hypot(targetPx.first - actualX, targetPx.second - actualY)
        if (error > config.tolerancePx) {
            throw ExecutorAborted("相对鼠标校准超限: 偏差 ${error.toInt()} px > ${config.tolerancePx.toInt()} px")
        }
    }

    private fun sendMove(dx: Int, dy: Int, step: Int) {
        if (steps >= config.maxSteps) {
            throw ExecutorAborted("相对移动步数超限（上限 ${config.maxSteps}）")
        }
        sendPointer("move $dx $dy $step")
        steps++
    }

    private fun sendPointer(command: String) {
        val mode = guardedMode
        val request = if (mode == null) command else "in_mode ${mode.name.lowercase()} $command"
        client.sendInGesture(request, gestureEpoch)
    }

    private fun safeRelease() {
        cursorCounts = null
        try {
            client.send("release")
        } catch (_: Exception) {
            // 断连或队列异常时尽力释放，原始失败保持可见。
        }
    }
}
