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
    val lastActionSummary: String? = null,
    val screenChangedSinceLastAction: Boolean? = null,
    val callBannerPresent: Boolean = false,
    val callBannerHint: String? = null,
    val selfAppForeground: Boolean = false,
    val notebook: NotebookSnapshot = NotebookSnapshot(),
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
    val actions: List<AgentAction> = emptyList(),
    val thought: String = "",
    val risk: Boolean = false,
    val reply: String? = null,
    val askUser: String? = null,
    val frameSeq: Long? = null,
    val error: String? = null,
    val notes: List<String> = emptyList(),
    val progress: String? = null,
) {
    fun resolvedActions(): List<AgentAction> = when {
        actions.isNotEmpty() -> actions
        action != null -> listOf(action)
        else -> emptyList()
    }
}

internal object VlmRequestBuilder {
    private val BASE_SYSTEM_PROMPT = """
你是手机上的操作执行器。只能输出一个 JSON 对象，不要输出解释或 Markdown。
坐标使用 0..1000 归一化值。字段：
{"thought":"简短理由","risk":false,"frame_seq":<本次输入的帧序号>,"action":{"type":"tap|long_press|swipe|type|key|launch|wait|back|home|finish","x":0,"y":0,"x2":0,"y2":0,"duration_ms":350,"text":"","combo":"","package":"","ms":200}}
当页面稳定且连续步骤不触发跨页面跳变时（如点输入框→type填字→点提交，或连续短滑动），可用 "actions":[...] 一次返回最多 ${ActionParser.MAX_CHAIN_ACTIONS} 个顺序动作（finish 仅可作为最后一项或单独返回）；端侧每步前都会复检风险、包名与焦点，未知或高风险步骤请只返回单步 action。
外设默认纯鼠标且无实体键盘：输入文字请直接输出 type（由端侧按直填→鼠标点粘贴菜单→屏幕按键完成），切勿依赖 Ctrl+V 或实体回车；遇到页面自带数字盘时可用 tap 逐键点击，提交/确认优先点击页面上的搜索/发送/提交按钮或屏幕软键盘右下角动作键。
仅在用户需要本人操作时输出 {"ask_user":"需要你确认的问题","frame_seq":<帧序号>}；任务完成时用 finish 并在 reply 填写结果。
检测到支付、转账、密码、删除、受保护界面或全屏来电接听页时置 risk=true，绝不代接或代挂来电；顶栏出现来电悬浮横幅时严禁点击横幅区域。
若当前前台为本助手自身应用（com.aifei.agent），禁止对本应用界面元素下发点击或输入动作，只能输出 home 回桌面、launch 切往目标应用或 finish。
若上下文提示「上一步动作后画面是否变化：否」，严禁假装操作成功或直接汇报已完成，应核对原因并调整位置或动作。
跨屏比价、核单或统计汇总时，可在同一 JSON 中附带可选字段 "note":"当前画面可见的一条结构化事实（如店名/日期/金额）"（或 "notes":[...]）及可选 "progress":"已完成/总计" 写入任务小账本，并在同轮照常返回 swipe/tap/finish 等动作；上下文已记录的条目请勿重复摘录。
""".trimIndent()

    fun systemPrompt(scopeMode: AgentScopeMode): String {
        val scopeRule = when (scopeMode) {
            AgentScopeMode.DAILY -> """
当前为日常使用模式：允许操作常规第三方应用与系统界面；仅在锁屏、受保护界面、密码框、来电界面或涉及支付、转账、密码、删除等高风险动作时置 risk=true。
日常应用实战防坑规范：
1. 开屏广告、领券或促销弹窗：只点击外侧关闭按钮「×」或「跳过」，严禁点击弹窗卡片主体或立即领取按钮以免误跳转；
2. 订单或商品列表卡片：点击卡片中部正文或金额区进入详情，避开顶部店铺名称、头像或进店链接；
3. 系统权限请求弹窗（定位、相册、通知、通讯录等）：默认点击「不允许 / 暂不 / 仅本次拒绝」，除非用户任务明确要求开启该权限；
4. 滑动幅度区分：普通信息流或商品/订单列表采用小于半屏的短距离滑动（如纵向位移 250~400）防漏项，仅短视频全屏流才使用长距离翻页滑动（纵向位移 600 以上）。
""".trimIndent()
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
            append("上一步动作：").append(observation.lastActionSummary ?: "无（首步）").append('\n')
            when (observation.screenChangedSinceLastAction) {
                true -> append("上一步动作后画面是否变化：是\n")
                false -> append("上一步动作后画面是否变化：否（画面未变化，严禁假装操作成功或虚构已完成，请核对位置或改用其他操作）\n")
                null -> append("上一步动作后画面是否变化：无（首步）\n")
            }
            if (observation.selfAppForeground || AgentPackages.isSelfPackage(observation.foregroundPackage)) {
                append("安全提示：当前前台为本助手自身界面，禁止点击或输入自身界面元素，请改用 home 或 launch 切往目标应用。\n")
            }
            if (observation.callBannerPresent || !observation.callBannerHint.isNullOrBlank()) {
                append("安全提示：").append(observation.callBannerHint ?: "顶栏存在来电悬浮横幅，严禁点击横幅区域").append('\n')
            }
            if (observation.elements.isNotEmpty()) {
                append("界面元素：").append(observation.elements.joinToString(" | ")).append('\n')
            }
            if (memory.isNotEmpty()) {
                append("记忆：").append(memory.joinToString(" | ")).append('\n')
            }
            appendNotebookContext(observation.notebook)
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

    private fun StringBuilder.appendNotebookContext(nb: NotebookSnapshot) {
        if (nb.progress.isNullOrBlank() && nb.notes.isEmpty() && !nb.truncated) return
        append("当前任务小账本")
        if (!nb.progress.isNullOrBlank()) {
            append("（进度：").append(nb.progress).append("）")
        }
        if (nb.truncated) {
            append("（已达容量上限，超出部分已截断）")
        }
        append("：\n")
        nb.notes.forEachIndexed { idx, entry ->
            append(idx + 1).append(". ").append(entry).append('\n')
        }
    }
}

internal object ActionParser {
    const val MAX_CHAIN_ACTIONS = 4

    fun parse(response: String): Decision {
        val (json, extractError) = extractDecisionJson(response)
        if (json == null) return Decision(error = extractError ?: "invalid_action_json")

        val frameSeq = json.optLong("frame_seq", -1L).takeIf { it >= 0 }
        val risk = json.optBoolean("risk", false)
        val thought = json.optNonBlankString("thought").orEmpty()
        val reply = json.optNonBlankString("reply")
        val notes = parseNotes(json)
        val progress = json.optNonBlankString("progress")
        json.optNonBlankString("ask_user")?.let {
            return Decision(
                askUser = it,
                risk = risk,
                thought = thought,
                frameSeq = frameSeq,
                notes = notes,
                progress = progress,
            )
        }
        if (risk) {
            return Decision(
                risk = true,
                thought = thought,
                frameSeq = frameSeq,
                notes = notes,
                progress = progress,
            )
        }

        val rawActions = json.optJSONArray("actions")
        if (rawActions != null && rawActions.length() > 0) {
            return parseChainActions(rawActions, thought, reply, frameSeq, notes, progress)
        }

        val (singleAction, singleError) = parseSingleAction(json.opt("action"), fallbackRoot = json)
        if (singleError != null || singleAction == null) {
            return Decision(error = singleError ?: "missing_action", thought = thought, frameSeq = frameSeq)
        }
        return Decision(
            action = singleAction,
            thought = thought,
            reply = reply,
            frameSeq = frameSeq,
            notes = notes,
            progress = progress,
        )
    }

    private fun parseNotes(json: JSONObject): List<String> {
        val result = mutableListOf<String>()
        json.optNonBlankString("note")?.let { result.add(it) }
        val rawArray = json.optJSONArray("notes")
        if (rawArray != null) {
            for (i in 0 until rawArray.length()) {
                val entry = rawArray.opt(i) as? String ?: continue
                val trimmed = entry.trim()
                if (trimmed.isNotEmpty()) result.add(trimmed)
            }
        }
        return result
    }

    private fun JSONObject.optNonBlankString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractDecisionJson(response: String): Pair<JSONObject?, String?> {
        val content = try {
            val root = JSONObject(response)
            val choices = root.optJSONArray("choices")
            if (choices == null || choices.length() == 0) return null to "empty_choices"
            val message = choices.getJSONObject(0).optJSONObject("message")
                ?: return null to "empty_message"
            val raw = message.opt("content") ?: return null to "empty_content"
            when (raw) {
                is JSONObject -> raw.toString()
                is String -> stripFence(raw)
                else -> raw.toString()
            }
        } catch (_: JSONException) {
            return null to "invalid_response"
        }
        return try {
            JSONObject(content) to null
        } catch (_: JSONException) {
            null to "invalid_action_json"
        }
    }

    private fun parseChainActions(
        rawActions: JSONArray,
        thought: String,
        reply: String?,
        frameSeq: Long?,
        notes: List<String>,
        progress: String?,
    ): Decision {
        if (rawActions.length() > MAX_CHAIN_ACTIONS) {
            return Decision(
                error = "too_many_actions:${rawActions.length()}",
                thought = thought,
                frameSeq = frameSeq,
            )
        }
        val parsedActions = mutableListOf<AgentAction>()
        for (i in 0 until rawActions.length()) {
            val (parsed, error) = parseSingleAction(rawActions.opt(i), fallbackRoot = null)
            if (error != null || parsed == null) {
                return Decision(error = error ?: "missing_action", thought = thought, frameSeq = frameSeq)
            }
            if (parsed == AgentAction.Finish && i != rawActions.length() - 1) {
                return Decision(error = "finish_not_last", thought = thought, frameSeq = frameSeq)
            }
            parsedActions.add(parsed)
        }
        return Decision(
            action = parsedActions.firstOrNull(),
            actions = parsedActions,
            thought = thought,
            reply = reply,
            frameSeq = frameSeq,
            notes = notes,
            progress = progress,
        )
    }

    private fun parseSingleAction(rawAction: Any?, fallbackRoot: JSONObject?): Pair<AgentAction?, String?> {
        val actionObject = when (rawAction) {
            is JSONObject -> rawAction
            is String -> runCatching { JSONObject(rawAction) }.getOrNull()
            else -> null
        } ?: return null to "missing_action"

        val type = actionObject.optString("type", fallbackRoot?.optString("action").orEmpty()).lowercase()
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
            else -> return null to "unknown_action:$type"
        }
        if (action is AgentAction.Type && action.text.isEmpty()) {
            return null to "empty_text"
        }
        if (action is AgentAction.Launch && action.packageName.isEmpty()) {
            return null to "empty_package"
        }
        return action to null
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
