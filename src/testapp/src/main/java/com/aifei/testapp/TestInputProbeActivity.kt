package com.aifei.testapp

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Bundle
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import com.aifei.testapp.databinding.ActivityTestInputBinding
import org.json.JSONObject
import java.io.File

class TestInputProbeActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestInputBinding
    private val log = ArrayDeque<String>()
    private val probeFile by lazy { File(filesDir, "input_probe.jsonl") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestInputBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.tvInputStatus.text = accessibilityStatus()
        binding.inputPad.setOnTouchListener { _, event ->
            record(event)
            true
        }
        binding.btnClearInput.setOnClickListener {
            log.clear()
            binding.tvInputLast.text = "尚未收到触摸事件"
            binding.tvInputLog.text = ""
            probeFile.writeText("")
        }
        binding.btnInputHome.setOnClickListener { finish() }
    }

    private fun accessibilityStatus(): String {
        val manager = getSystemService(AccessibilityManager::class.java)
        val services = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .mapNotNull { it.resolveInfo.serviceInfo.name?.substringAfterLast('.') }
        return "无障碍: ${if (manager.isEnabled) "开启" else "关闭"}" +
            " / 触摸探索: ${if (manager.isTouchExplorationEnabled) "开启" else "关闭"}" +
            " / 服务: ${services.ifEmpty { listOf("无") }.joinToString(", ")}"
    }

    private fun record(event: MotionEvent) {
        val deviceName = event.device?.name ?: "unknown"
        val record = JSONObject()
            .put("action", actionName(event.actionMasked))
            .put("source", sourceName(event.source))
            .put("source_hex", Integer.toHexString(event.source))
            .put("tool", toolName(event.getToolType(0)))
            .put("button_state", event.buttonState)
            .put("pressure", event.getPressure(0).toDouble())
            .put("size", event.getSize(0).toDouble())
            .put("x", event.x.toDouble())
            .put("y", event.y.toDouble())
            .put("pointer_count", event.pointerCount)
            .put("flags", event.flags)
            .put("meta_state", event.metaState)
            .put("device", deviceName)
            .put("event_ms", event.eventTime)
            .put("down_ms", event.downTime)
        probeFile.appendText(record.toString() + "\n")
        val line = buildString {
            append(actionName(event.actionMasked))
            append(" source=").append(sourceName(event.source))
            append(" tool=").append(toolName(event.getToolType(0)))
            append(" button=").append(event.buttonState)
            append(" pressure=").append("%.2f".format(event.getPressure(0)))
            append(" size=").append("%.2f".format(event.getSize(0)))
            append(" x=").append(event.x.toInt()).append(" y=").append(event.y.toInt())
            append(" pointers=").append(event.pointerCount)
            append(" flags=").append(event.flags)
            append(" device=").append(deviceName)
        }
        binding.tvInputLast.text = line
        log.addLast(line)
        while (log.size > 20) log.removeFirst()
        binding.tvInputLog.text = log.joinToString("\n")
    }

    private fun actionName(action: Int): String = when (action) {
        MotionEvent.ACTION_DOWN -> "DOWN"
        MotionEvent.ACTION_UP -> "UP"
        MotionEvent.ACTION_MOVE -> "MOVE"
        MotionEvent.ACTION_CANCEL -> "CANCEL"
        MotionEvent.ACTION_POINTER_DOWN -> "POINTER_DOWN"
        MotionEvent.ACTION_POINTER_UP -> "POINTER_UP"
        MotionEvent.ACTION_HOVER_MOVE -> "HOVER_MOVE"
        MotionEvent.ACTION_HOVER_ENTER -> "HOVER_ENTER"
        MotionEvent.ACTION_HOVER_EXIT -> "HOVER_EXIT"
        MotionEvent.ACTION_SCROLL -> "SCROLL"
        else -> "ACTION_$action"
    }

    private fun sourceName(source: Int): String = when (source and InputDevice.SOURCE_CLASS_MASK) {
        InputDevice.SOURCE_CLASS_POINTER -> when (source) {
            InputDevice.SOURCE_MOUSE -> "MOUSE"
            InputDevice.SOURCE_TOUCHSCREEN -> "TOUCHSCREEN"
            InputDevice.SOURCE_TOUCHPAD -> "TOUCHPAD"
            InputDevice.SOURCE_STYLUS -> "STYLUS"
            InputDevice.SOURCE_TRACKBALL -> "TRACKBALL"
            else -> "POINTER(0x${Integer.toHexString(source)})"
        }
        InputDevice.SOURCE_CLASS_JOYSTICK -> "JOYSTICK"
        InputDevice.SOURCE_CLASS_BUTTON -> "BUTTON"
        InputDevice.SOURCE_CLASS_NONE -> "NONE"
        else -> "SOURCE(0x${Integer.toHexString(source)})"
    }

    private fun toolName(tool: Int): String = when (tool) {
        MotionEvent.TOOL_TYPE_FINGER -> "FINGER"
        MotionEvent.TOOL_TYPE_MOUSE -> "MOUSE"
        MotionEvent.TOOL_TYPE_STYLUS -> "STYLUS"
        MotionEvent.TOOL_TYPE_ERASER -> "ERASER"
        else -> "UNKNOWN"
    }
}
