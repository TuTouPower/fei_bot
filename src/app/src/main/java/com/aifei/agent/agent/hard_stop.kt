package com.aifei.agent.agent

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/** Global hard stop: cancels in-flight requests and releases HID keys within one second. */
internal class HardStopController(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val stopped = AtomicBoolean(false)
    private val cancellables = CopyOnWriteArrayList<() -> Unit>()

    fun register(cancel: () -> Unit) {
        if (stopped.get()) {
            cancel()
            return
        }
        cancellables.add(cancel)
    }

    fun unregister(cancel: () -> Unit) {
        cancellables.remove(cancel)
    }

    fun isStopped(): Boolean = stopped.get()

    internal fun registeredCount(): Int = cancellables.size

    /** Returns elapsed milliseconds; callers assert it stays below the one-second budget. */
    fun trigger(): Long {
        val started = nowMs()
        stopped.set(true)
        cancellables.forEach { cancel ->
            runCatching { cancel() }
        }
        cancellables.clear()
        return nowMs() - started
    }

    fun reset() {
        cancellables.clear()
        stopped.set(false)
    }
}

/** Global integration point for voice / notification / UI hard stop entry points. */
internal object AgentStopHub {
    private val controller = HardStopController()
    @Volatile
    private var hid: HidControl = NoOpHidControl

    fun controller(): HardStopController = controller

    fun installHid(control: HidControl) {
        hid = control
    }

    fun isDefaultHid(): Boolean = hid === NoOpHidControl

    fun hardStop(): Long {
        val elapsed = controller.trigger()
        hid.releaseAll()
        return elapsed
    }
}

/** Integration seam: t036 owns the real HID channel; this task defines the release contract. */
internal interface HidControl {
    fun releaseAll()
}

internal object NoOpHidControl : HidControl {
    override fun releaseAll() = Unit
}
