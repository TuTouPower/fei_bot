package com.aifei.agent.executor

import android.content.Context
import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent
import com.aifei.agent.bridge.BleHidClient

/** 用户可选的蓝牙指针策略：默认自动优先绝对触控，不兼容机型自动降级相对鼠标。 */
enum class BlePointerPolicy(val storageValue: String) {
    AUTO("auto"),
    FORCE_ABS("ble_abs"),
    FORCE_REL("ble_rel");

    companion object {
        fun fromStorage(raw: String?): BlePointerPolicy =
            entries.firstOrNull { it.storageValue == raw } ?: AUTO
    }
}

/** 目标手机对蓝牙绝对触控的实机探测结果。 */
enum class BleAbsProbeOutcome(val storageValue: String) {
    UNKNOWN("unknown"),
    SUPPORTED("supported"),
    UNSUPPORTED("unsupported");

    companion object {
        fun fromStorage(raw: String?): BleAbsProbeOutcome =
            entries.firstOrNull { it.storageValue == raw } ?: UNKNOWN
    }
}

interface BlePointerPreferenceStore {
    fun loadPolicy(): BlePointerPolicy
    fun savePolicy(policy: BlePointerPolicy)
    fun loadDeviceProbe(deviceKey: String): BleAbsProbeOutcome
    fun saveDeviceProbe(deviceKey: String, outcome: BleAbsProbeOutcome)
    fun clearDeviceProbe(deviceKey: String)
}

class InMemoryBlePointerPreferenceStore : BlePointerPreferenceStore {
    private var policy: BlePointerPolicy = BlePointerPolicy.AUTO
    private val probes = mutableMapOf<String, BleAbsProbeOutcome>()

    override fun loadPolicy(): BlePointerPolicy = policy

    override fun savePolicy(policy: BlePointerPolicy) {
        this.policy = policy
    }

    override fun loadDeviceProbe(deviceKey: String): BleAbsProbeOutcome =
        probes[deviceKey] ?: BleAbsProbeOutcome.UNKNOWN

    override fun saveDeviceProbe(deviceKey: String, outcome: BleAbsProbeOutcome) {
        probes[deviceKey] = outcome
    }

    override fun clearDeviceProbe(deviceKey: String) {
        probes.remove(deviceKey)
    }
}

class SharedPrefsBlePointerPreferenceStore(context: Context) : BlePointerPreferenceStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadPolicy(): BlePointerPolicy =
        BlePointerPolicy.fromStorage(prefs.getString(KEY_POLICY, null))

    override fun savePolicy(policy: BlePointerPolicy) {
        prefs.edit().putString(KEY_POLICY, policy.storageValue).apply()
    }

    override fun loadDeviceProbe(deviceKey: String): BleAbsProbeOutcome =
        BleAbsProbeOutcome.fromStorage(prefs.getString(probeKey(deviceKey), null))

    override fun saveDeviceProbe(deviceKey: String, outcome: BleAbsProbeOutcome) {
        prefs.edit().putString(probeKey(deviceKey), outcome.storageValue).apply()
    }

    override fun clearDeviceProbe(deviceKey: String) {
        prefs.edit().remove(probeKey(deviceKey)).apply()
    }

    private fun probeKey(deviceKey: String): String = "$PROBE_PREFIX${deviceKey.trim().ifEmpty { DEFAULT_DEVICE_KEY }}"

    companion object {
        private const val PREFS_NAME = "ble_pointer_prefs"
        private const val KEY_POLICY = "ble_pointer_policy"
        private const val PROBE_PREFIX = "probe_"
        const val DEFAULT_DEVICE_KEY = "default"

        fun currentDeviceKey(): String =
            "${Build.MANUFACTURER.orEmpty()}:${Build.MODEL.orEmpty()}".ifBlank { DEFAULT_DEVICE_KEY }
    }
}

/** 探测当前手机系统是否原生响应蓝牙外设的直驱绝对触控报告。 */
fun interface BleAbsProbe {
    fun verifyBleAbs(client: BleHidClient): Boolean
}

/**
 * Android 真机探测实现：检查系统输入子系统是否已将 AI Fei 外设枚举为外接直驱触控屏
 * （具备 SOURCE_TOUCHSCREEN 及有效的 X/Y 坐标范围），不发送盲点事件。
 */
class AndroidBleAbsProbe(
    private val deviceNamePrefix: String = "AI Fei",
) : BleAbsProbe {
    override fun verifyBleAbs(client: BleHidClient): Boolean {
        val ids = InputDevice.getDeviceIds()
        for (id in ids) {
            val device = InputDevice.getDevice(id) ?: continue
            if (device.isVirtual) continue
            val name = device.name ?: continue
            if (!name.startsWith(deviceNamePrefix, ignoreCase = true)) continue
            val isTouchscreen = (device.sources and InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN
            val xRange = device.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_TOUCHSCREEN)
            val yRange = device.getMotionRange(MotionEvent.AXIS_Y, InputDevice.SOURCE_TOUCHSCREEN)
            if (isTouchscreen && xRange != null && yRange != null && xRange.max > 0f && yRange.max > 0f) {
                return true
            }
        }
        return false
    }
}
