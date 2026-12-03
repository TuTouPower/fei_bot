package com.aifei.agent.bridge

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

    fun parseMode(statusJson: String): HidMode {
        val match = Regex("\"mode\"\\s*:\\s*\"([^\"]+)\"").find(statusJson) ?: return HidMode.UNKNOWN
        return when (match.groupValues[1]) {
            "usb_abs", "abs" -> HidMode.USB_ABS
            "ble_abs" -> HidMode.BLE_ABS
            "ble_rel", "rel" -> HidMode.BLE_REL
            else -> HidMode.UNKNOWN
        }
    }

    fun parseBleAbsCapable(statusJson: String): Boolean =
        parseFlag(statusJson, "ble_abs") ?: (parseMode(statusJson) == HidMode.BLE_ABS)

    fun parsePathGuard(statusJson: String): Boolean =
        parseFlag(statusJson, "path_guard") == true

    fun parseWakeList(rawJson: String): WakeWordCatalog {
        val active = Regex(""""active"\s*:\s*(?:"([^"]*)"|null)""")
            .find(rawJson)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
        val wordsBlock = Regex(""""words"\s*:\s*\[([^\]]*)]""")
            .find(rawJson)?.groupValues?.get(1).orEmpty()
        val words = Regex(""""([^"]+)"""")
            .findAll(wordsBlock)
            .map { it.groupValues[1] }
            .toList()
        return WakeWordCatalog(active = active, words = words)
    }

    private fun parseFlag(statusJson: String, key: String): Boolean? =
        Regex(""""$key"\s*:\s*(true|false)""")
            .find(statusJson)?.groupValues?.get(1)?.let { it == "true" }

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
