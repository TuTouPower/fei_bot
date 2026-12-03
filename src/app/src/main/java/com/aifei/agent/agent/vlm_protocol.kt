package com.aifei.agent.agent

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

internal data class AgentFrameView(val jpegBase64: String, val width: Int, val height: Int)

internal data class ObservationView(
    val foregroundPackage: String,
    val foregroundLabel: String = "",
    val elements: List<String> = emptyList(),
    val locked: Boolean = false,
    val secureFrame: Boolean = false,
    val passwordField: Boolean = false,
)

internal sealed class AgentAction {
    data class Tap(val x: Int, val y: Int) : AgentAction()
    data class LongPress(val x: Int, val y: Int) : AgentAction()
    data class Swipe(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val durationMs: Int) : AgentAction()
    data class Type(val text: String) : AgentAction()
    data class Key(val combo: String) : AgentAction()
    data class Launch(val packageName: String) : AgentAction()
    data class Wait(val ms: Int) : AgentAction()
    object Back : AgentAction()
    object Home : AgentAction()
    object Finish : AgentAction()
}

internal data class Decision(
    val action: AgentAction? = null,
    val thought: String = "",
    val risk: Boolean = false,
    val reply: String? = null,
    val askUser: String? = null,
    val frameSeq: Long? = null,
    val error: String? = null,
)

internal object VlmRequestBuilder {
    private val BASE_SYSTEM_PROMPT = """
你是手机上的操作执行器。只能输出一个 JSON 对象，不要输出解释或 Markdown。
坐标使用 0..1000 归一化值。字段：
{"thought":"简短理由","risk":false,"frame_seq":<本次输入的帧序号>,"action":{"type":"tap|long_press|swipe|type|key|launch|wait|back|home|finish","x":0,"y":0,"x2":0,"y2":0,"duration_ms":350,"text":"","combo":"","package":"","ms":200}}
外设默认纯鼠标且无实体键盘：输入文字请直接输出 type（由端侧按直填→鼠标点粘贴菜单→屏幕按键完成），切勿依赖 Ctrl+V 或实体回车；遇到页面自带数字盘时可用 tap 逐键点击，提交/确认优先点击页面上的搜索/发送/提交按钮或屏幕软键盘右下角动作键。
仅在用户需要本人操作时输出 {"ask_user":"需要你确认的问题","frame_seq":<帧序号>}；任务完成时用 finish 并在 reply 填写结果。
检测到支付、转账、密码、删除或受保护界面时置 risk=true，不得给出输入动作。
""".trimIndent()

    fun systemPrompt(scopeMode: AgentScopeMode): String {
        val scopeRule = when (scopeMode) {
            AgentScopeMode.DAILY -> "当前为日常使用模式：允许操作常规第三方应用与系统界面；仅在锁屏、受保护界面、密码框或涉及支付、转账、密码、删除等高风险动作时置 risk=true。"
            AgentScopeMode.DEV_TEST -> "当前为开发测试模式：只允许操作测试 App com.aifei.testapp 与系统界面；其他包一律 risk=true。"
        }
        return "$BASE_SYSTEM_PROMPT\n$scopeRule"
    }

    fun build(
        config: AgentConfig,
        goal: String,
        frame: AgentFrameView,
        observation: ObservationView,
        memory: List<String>,
        step: Int,
        frameSeq: Long,
    ): String {
        val contextText = buildString {
            append("任务：").append(goal).append('\n')
            append("第 ").append(step).append(" 步，共 ").append(config.maxSteps).append(" 步。\n")
            append("帧序号：").append(frameSeq).append("，尺寸：").append(frame.width).append('x').append(frame.height).append('\n')
            append("前台包：").append(observation.foregroundPackage)
            if (observation.foregroundLabel.isNotBlank()) append("（").append(observation.foregroundLabel).append("）")
            append('\n')
            append("锁屏：").append(observation.locked).append("；受保护帧：").append(observation.secureFrame)
            append("；密码框：").append(observation.passwordField).append('\n')
            if (observation.elements.isNotEmpty()) {
                append("界面元素：").append(observation.elements.joinToString(" | ")).append('\n')
            }
            if (memory.isNotEmpty()) {
                append("记忆：").append(memory.joinToString(" | ")).append('\n')
            }
        }
        val content = JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", contextText))
            put(
                JSONObject().put("type", "image_url").put(
                    "image_url",
                    JSONObject().put("url", "data:image/jpeg;base64,${frame.jpegBase64}")
                )
            )
        }
        return JSONObject()
            .put("model", config.vlmModel)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt(config.scopeMode)))
                    .put(JSONObject().put("role", "user").put("content", content))
            )
            .put("temperature", 0)
            .put("max_tokens", 512)
            .toString()
    }
}

internal object ActionParser {
    fun parse(response: String): Decision {
        val content = try {
            val root = JSONObject(response)
            val choices = root.optJSONArray("choices")
            if (choices == null || choices.length() == 0) return Decision(error = "empty_choices")
            val message = choices.getJSONObject(0).optJSONObject("message")
                ?: return Decision(error = "empty_message")
            val raw = message.opt("content") ?: return Decision(error = "empty_content")
            when (raw) {
                is JSONObject -> raw.toString()
                is String -> stripFence(raw)
                else -> raw.toString()
            }
        } catch (_: JSONException) {
            return Decision(error = "invalid_response")
        }
        val json = try {
            JSONObject(content)
        } catch (_: JSONException) {
            return Decision(error = "invalid_action_json")
        }
        val frameSeq = json.optLong("frame_seq", -1L).takeIf { it >= 0 }
        val risk = json.optBoolean("risk", false)
        val thought = json.optString("thought")
        val reply = json.optString("reply").takeIf { it.isNotBlank() }
        json.optString("ask_user").takeIf { it.isNotBlank() }?.let {
            return Decision(askUser = it, risk = risk, thought = thought, frameSeq = frameSeq)
        }
        if (risk) return Decision(risk = true, thought = thought, frameSeq = frameSeq)

        val rawAction = json.opt("action")
        val actionObject = when (rawAction) {
            is JSONObject -> rawAction
            is String -> runCatching { JSONObject(rawAction) }.getOrNull()
            else -> null
        } ?: return Decision(error = "missing_action", thought = thought, frameSeq = frameSeq)

        val type = actionObject.optString("type", json.optString("action")).lowercase()
        val action = when (type) {
            "tap" -> AgentAction.Tap(coord(actionObject, "x"), coord(actionObject, "y"))
            "long_press" -> AgentAction.LongPress(coord(actionObject, "x"), coord(actionObject, "y"))
            "swipe" -> AgentAction.Swipe(
                coord(actionObject, "x1"), coord(actionObject, "y1"),
                coord(actionObject, "x2"), coord(actionObject, "y2"),
                bounded(actionObject.optInt("duration_ms", 350), 100, 2000),
            )
            "type" -> AgentAction.Type(actionObject.optString("text"))
            "key" -> AgentAction.Key(actionObject.optString("combo"))
            "launch" -> AgentAction.Launch(actionObject.optString("package").ifBlank { actionObject.optString("package_name") })
            "wait" -> AgentAction.Wait(bounded(actionObject.optInt("ms", 200), 0, 5000))
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "finish" -> AgentAction.Finish
            else -> return Decision(error = "unknown_action:$type", thought = thought, frameSeq = frameSeq)
        }
        if (action is AgentAction.Type && action.text.isEmpty()) {
            return Decision(error = "empty_text", thought = thought, frameSeq = frameSeq)
        }
        if (action is AgentAction.Launch && action.packageName.isEmpty()) {
            return Decision(error = "empty_package", thought = thought, frameSeq = frameSeq)
        }
        return Decision(action = action, thought = thought, reply = reply, frameSeq = frameSeq)
    }

    private fun stripFence(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        if (firstNewline < 0) return trimmed
        val lastFence = trimmed.lastIndexOf("```")
        if (lastFence <= firstNewline) return trimmed.substring(firstNewline + 1)
        return trimmed.substring(firstNewline + 1, lastFence).trim()
    }

    private fun coord(json: JSONObject, key: String): Int = bounded(json.optInt(key, 0), 0, 1000)

    private fun bounded(value: Int, min: Int, max: Int): Int = max(min, min(max, value))
}
