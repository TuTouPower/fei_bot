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
    fun clearAllDeviceProbes()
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

    override fun clearAllDeviceProbes() {
        val editor = prefs.edit()
        for (key in prefs.all.keys) {
            if (key.startsWith(PROBE_PREFIX)) editor.remove(key)
        }
        editor.apply()
    }

    private fun probeKey(deviceKey: String): String = "$PROBE_PREFIX${deviceKey.trim().ifEmpty { DEFAULT_DEVICE_KEY }}"

    companion object {
        private const val PREFS_NAME = "ble_pointer_prefs"
        private const val KEY_POLICY = "ble_pointer_policy"
        private const val PROBE_PREFIX = "probe_"
        const val DEFAULT_DEVICE_KEY = "default"

        fun currentDeviceKey(peripheralAddress: String? = null): String {
            val host = "${Build.MANUFACTURER.orEmpty()}:${Build.MODEL.orEmpty()}".ifBlank { DEFAULT_DEVICE_KEY }
            val normalizedAddr = peripheralAddress?.trim()?.lowercase().orEmpty()
            return if (normalizedAddr.isEmpty()) host else "$host@$normalizedAddr"
        }
    }
}

/** 系统输入设备只读快照，便于隔离 Android InputDevice 枚举与匹配测试。 */
internal data class InputDeviceSnapshot(
    val name: String,
    val descriptor: String,
    val isVirtual: Boolean,
    val isExternal: Boolean,
    val hasDirectTouchscreen: Boolean,
)

/** 探测当前手机系统是否原生响应当前已连接蓝牙外设的直驱绝对触控报告。 */
fun interface BleAbsProbe {
    fun verifyBleAbs(client: BleHidClient): Boolean
}

/**
 * Android 真机探测实现：结合当前已连接外设会话（状态能力与蓝牙设备身份）核验系统输入子系统是否已将该外设
 * 枚举为外接直驱触控屏（具备 SOURCE_TOUCHSCREEN 及有效 X/Y 坐标范围）；多台同名外设无法唯一绑定时保守拒绝。
 */
class AndroidBleAbsProbe internal constructor(
    private val deviceNamePrefix: String = "AI Fei",
    private val inputDevicesProvider: () -> List<InputDeviceSnapshot>,
) : BleAbsProbe {
    constructor(deviceNamePrefix: String = "AI Fei") : this(
        deviceNamePrefix = deviceNamePrefix,
        inputDevicesProvider = ::readSystemInputDevices,
    )

    override fun verifyBleAbs(client: BleHidClient): Boolean {
        if (!client.connected) return false
        val status = runCatching { client.statusInfo() }.getOrNull() ?: return false
        if (!status.bleAbsCapable) return false

        val identity = client.peripheralIdentity ?: return false
        if (identity.address.isBlank()) return false
        val expectedName = identity.name?.trim().orEmpty()

        // 仅筛查外接直驱触控子节点，避免将同一复合外设的 Consumer Control / 鼠标子节点误判为冲突设备。
        val externalTouchscreens = inputDevicesProvider().filter {
            !it.isVirtual && it.isExternal && it.hasDirectTouchscreen
        }
        val matchedTouchscreens = externalTouchscreens.filter { device ->
            if (expectedName.isNotEmpty()) {
                device.name.equals(expectedName, ignoreCase = true)
            } else {
                device.name.startsWith(deviceNamePrefix, ignoreCase = true)
            }
        }
        if (matchedTouchscreens.isEmpty()) return false

        // Android InputDevice.descriptor 为 40 位 SHA-1 摘要，不含明文 MAC：
        // 若出现多个不同 descriptor 的同名外接触控屏，无法唯一归属当前已连接外设，保守返回 false。
        val distinctDescriptors = matchedTouchscreens
            .map { it.descriptor.trim().lowercase().ifEmpty { it.name.lowercase() } }
            .toSet()
        return distinctDescriptors.size == 1
    }

    private companion object {
        fun readSystemInputDevices(): List<InputDeviceSnapshot> {
            val ids = InputDevice.getDeviceIds()
            val out = ArrayList<InputDeviceSnapshot>(ids.size)
            for (id in ids) {
                val device = InputDevice.getDevice(id) ?: continue
                val name = device.name ?: continue
                val isTouchscreen =
                    (device.sources and InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN
                val xRange = device.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_TOUCHSCREEN)
                val yRange = device.getMotionRange(MotionEvent.AXIS_Y, InputDevice.SOURCE_TOUCHSCREEN)
                val hasTouch = isTouchscreen && xRange != null && yRange != null && xRange.max > 0f && yRange.max > 0f
                val external = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) device.isExternal else !device.isVirtual
                out.add(
                    InputDeviceSnapshot(
                        name = name,
                        descriptor = device.descriptor.orEmpty(),
                        isVirtual = device.isVirtual,
                        isExternal = external,
                        hasDirectTouchscreen = hasTouch,
                    )
                )
            }
            return out
        }
    }
}
