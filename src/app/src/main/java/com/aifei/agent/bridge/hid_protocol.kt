package com.aifei.agent.bridge

import org.json.JSONException
import org.json.JSONObject
import kotlin.math.roundToInt

class HidProtocolException(message: String) : Exception(message)

enum class HidMode { USB_ABS, BLE_ABS, BLE_REL, UNKNOWN }

data class WakeWordCatalog(
    val active: String?,
    val words: List<String>,
)

object HidProtocol {
    const val MAX_REQUEST_BYTES = 512

    fun axis(normalized: Int): Int =
        (normalized.coerceIn(0, 1000) * 32767.0 / 1000.0).roundToInt()

    fun buildRequest(id: Int, command: String): String {
        require(id > 0) { "请求序号必须为正数" }
        if (command.contains('\n') || command.contains('\r')) {
            throw HidProtocolException("命令不支持换行")
        }
        val line = "$id $command"
        if (line.toByteArray(Charsets.UTF_8).size > MAX_REQUEST_BYTES) {
            throw HidProtocolException("请求行超过 $MAX_REQUEST_BYTES 字节")
        }
        return line
    }

    fun parseStatus(statusJson: String): HidStatus {
        val json = parseJsonObject(statusJson, "状态 JSON 非法")
        val mode = parseModeValue(json.opt("mode") as? String)
        if (mode == HidMode.UNKNOWN) {
            throw HidProtocolException("未知或过期的 HID 模式: ${json.opt("mode")}")
        }
        val bleAbs = requireBoolean(json, "ble_abs")
        val pathGuard = requireBoolean(json, "path_guard")
        val keyboard = requireBoolean(json, "keyboard")
        val blePaired = optionalBoolean(json, "ble_paired")
        val pairingWindowOpen = optionalBoolean(json, "pairing_window_open")
        val pairingWindowRemainingSec = optionalNonNegativeInt(json, "pairing_window_remaining_sec")
        return HidStatus(
            mode = mode,
            bleAbsCapable = bleAbs,
            pathGuard = pathGuard,
            keyboardEnabled = keyboard,
            blePaired = blePaired,
            pairingWindowOpen = pairingWindowOpen,
            pairingWindowRemainingSec = pairingWindowRemainingSec,
        )
    }

    fun parseWakeList(rawJson: String): WakeWordCatalog {
        val json = parseJsonObject(rawJson, "唤醒词列表 JSON 非法")
        val active = when {
            !json.has("active") || json.isNull("active") -> null
            else -> {
                val rawActive = json.opt("active") as? String
                    ?: throw HidProtocolException("唤醒词 active 字段必须为字符串或 null")
                rawActive.takeIf { it.isNotBlank() }
            }
        }
        if (!json.has("words") || json.isNull("words")) {
            throw HidProtocolException("唤醒词列表缺少 words 数组")
        }
        val wordsArray = json.optJSONArray("words")
            ?: throw HidProtocolException("唤醒词 words 字段必须为数组")
        val words = ArrayList<String>(wordsArray.length())
        for (index in 0 until wordsArray.length()) {
            val item = wordsArray.opt(index) as? String
                ?: throw HidProtocolException("唤醒词条目必须为字符串")
            if (item.isNotBlank()) words.add(item)
        }
        return WakeWordCatalog(active = active, words = words)
    }

    private fun parseModeValue(raw: String?): HidMode = when (raw) {
        "usb_abs" -> HidMode.USB_ABS
        "ble_abs" -> HidMode.BLE_ABS
        "ble_rel" -> HidMode.BLE_REL
        else -> HidMode.UNKNOWN
    }

    private fun parseJsonObject(raw: String, errorMessage: String): JSONObject = try {
        JSONObject(raw)
    } catch (error: JSONException) {
        throw HidProtocolException("$errorMessage: ${error.message}")
    }

    private fun requireBoolean(json: JSONObject, key: String): Boolean {
        if (!json.has(key) || json.isNull(key)) {
            throw HidProtocolException("状态缺少必需布尔字段: $key")
        }
        return json.opt(key) as? Boolean
            ?: throw HidProtocolException("状态字段 $key 必须为布尔值")
    }

    private fun optionalBoolean(json: JSONObject, key: String): Boolean? {
        if (!json.has(key) || json.isNull(key)) return null
        return json.opt(key) as? Boolean
            ?: throw HidProtocolException("状态字段 $key 必须为布尔值")
    }

    private fun optionalNonNegativeInt(json: JSONObject, key: String): Int? {
        if (!json.has(key) || json.isNull(key)) return null
        val raw = json.opt(key)
        val parsed = when (raw) {
            is Int -> raw
            is Long -> if (raw in Int.MIN_VALUE..Int.MAX_VALUE) raw.toInt() else -1
            else -> throw HidProtocolException("状态字段 $key 必须为非负整数")
        }
        if (parsed < 0) {
            throw HidProtocolException("状态字段 $key 不能为负数: $parsed")
        }
        return parsed
    }

    fun isReplyFor(line: String, id: Int): Boolean = line.startsWith("$id ")

    fun replyPayload(line: String, id: Int): String? {
        if (!isReplyFor(line, id)) return null
        val payload = line.substring(id.toString().length + 1)
        if (payload == "ok") return "ok"
        if (payload.startsWith("ok ")) return payload.substring(3)
        if (payload.startsWith("err")) throw HidProtocolException("固件拒绝指令: $payload")
        throw HidProtocolException("意外回复: $line")
    }
}
