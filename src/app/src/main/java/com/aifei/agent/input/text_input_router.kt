package com.aifei.agent.input

class TextInputException(message: String) : Exception(message)

interface NodeTextWriter {
    fun available(): Boolean
    fun write(text: String): Boolean
}

interface ClipboardPaster {
    fun paste(text: String): Boolean
}

enum class InputRoute { EMPTY, ASCII_HID, NODE_SET_TEXT, CLIPBOARD_PASTE }

private data class Segment(val text: String, val isAscii: Boolean)

/** 三层文本路由：ASCII 走 HID；中文优先无障碍节点直填；兜底走剪贴板 + 物理 Ctrl+V。 */
class TextInputRouter(
    private val hidSender: (String) -> Unit,
    private val nodeWriter: NodeTextWriter? = null,
    private val clipboardPaster: ClipboardPaster? = null,
) {
    fun dispatch(text: String): InputRoute {
        if (text.contains('\n') || text.contains('\r')) {
            throw TextInputException("输入文本不支持换行符")
        }
        if (text.isEmpty()) return InputRoute.EMPTY

        var route: InputRoute? = null
        for (segment in split(text)) {
            if (segment.isAscii) {
                hidSender(segment.text)
                route = InputRoute.ASCII_HID
                continue
            }
            if (nodeWriter?.available() == true && nodeWriter.write(segment.text)) {
                route = InputRoute.NODE_SET_TEXT
                continue
            }
            if (clipboardPaster?.paste(segment.text) == true) {
                route = InputRoute.CLIPBOARD_PASTE
                continue
            }
            throw TextInputException("无可用中文输入路径")
        }
        return route!!
    }

    private fun split(text: String): List<Segment> {
        val segments = mutableListOf<Segment>()
        val buffer = StringBuilder()
        var isAscii = text[0].code <= 127
        for (char in text) {
            val current = char.code <= 127
            if (current != isAscii) {
                segments.add(Segment(buffer.toString(), isAscii))
                buffer.clear()
                isAscii = current
            }
            buffer.append(char)
        }
        segments.add(Segment(buffer.toString(), isAscii))
        return segments
    }
}
