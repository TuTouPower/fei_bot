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
 * 双模式统一执行器：绝对模式直接映射坐标，相对模式归零后分段步进并纠偏。
 * 步数、坐标与校准收敛都有硬上限；任一异常都释放按住状态，绝不盲点。
 */
class PointerExecutor(
    private val client: BleHidClient,
    private val config: ExecutorConfig = ExecutorConfig(),
    private val cursorReader: (() -> Pair<Double, Double>)? = null,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) {
    private var cursorCounts: Pair<Int, Int>? = null
    private var steps = 0

    fun tap(nx: Int, ny: Int) = withMode { mode ->
        if (mode == HidMode.USB_ABS) {
            client.send("tap ${HidProtocol.axis(nx)} ${HidProtocol.axis(ny)}")
        } else {
            moveTo(nx, ny)
            client.send("click")
        }
    }

    fun longPress(nx: Int, ny: Int, ms: Int) = withMode { mode ->
        if (mode == HidMode.USB_ABS) {
            client.send("hold ${HidProtocol.axis(nx)} ${HidProtocol.axis(ny)} $ms")
        } else {
            moveTo(nx, ny)
            client.send("press")
            sleeper(ms.toLong())
            client.send("release")
        }
    }

    fun swipe(nx1: Int, ny1: Int, nx2: Int, ny2: Int, durationMs: Int) = withMode { mode ->
        if (mode == HidMode.USB_ABS) {
            client.send(
                "swipe ${HidProtocol.axis(nx1)} ${HidProtocol.axis(ny1)} " +
                    "${HidProtocol.axis(nx2)} ${HidProtocol.axis(ny2)} $durationMs"
            )
        } else {
            moveTo(nx1, ny1)
            val target = targetCounts(nx2, ny2)
            val current = cursorCounts!!
            client.send("press")
            moveDiagonal(target.first - current.first, target.second - current.second)
            cursorCounts = target
            sleeper(durationMs.toLong())
            client.send("release")
        }
    }

    private inline fun withMode(action: (HidMode) -> Unit) {
        val mode = try {
            client.status()
        } catch (error: Exception) {
            safeRelease()
            throw ExecutorAborted("状态读取失败，拒绝动作: ${error.message}")
        }
        if (mode == HidMode.UNKNOWN) {
            safeRelease()
            throw ExecutorAborted("未知执行模式，拒绝动作")
        }
        steps = 0
        try {
            action(mode)
        } catch (error: ExecutorAborted) {
            safeRelease()
            throw error
        } catch (error: Exception) {
            safeRelease()
            throw ExecutorAborted("执行失败: ${error.message}")
        }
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
        client.send("move $dx $dy $step")
        steps++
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
