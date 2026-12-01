package com.aifei.agent.net

import com.aifei.agent.config.AgentConfig
import com.aifei.agent.model.ActionType
import com.aifei.agent.model.AgentDecision
import com.aifei.agent.model.ScreenSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class LlmVisionClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun testConnection(config: AgentConfig): String = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("model", config.llmModel)
            put("max_tokens", 50)
            put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", "只回复OK两个字")
                )
            )
        }
        val req = Request.Builder()
            .url("${config.llmBaseUrl.trimEnd('/')}/chat/completions")
            .header("Authorization", "Bearer ${config.llmApiKey}")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}: ${raw.take(240)}")
            }
            val root = JSONObject(raw)
            val content = root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content", "")
                .trim()
            "连接成功（模型 ${root.optString("model", config.llmModel)} 回复: $content）"
        }
    }

    suspend fun decideNextStep(
        goal: String,
        stepIndex: Int,
        maxSteps: Int,
        historyLog: List<String>,
        snapshot: ScreenSnapshot,
        config: AgentConfig
    ): AgentDecision = withContext(Dispatchers.IO) {
        val uiSummary = snapshot.uiNodes.take(45).joinToString("\n") { n ->
            val flags = buildString {
                if (n.clickable) append("可点")
                if (n.editable) append(if (isNotEmpty()) ",可输" else "可输")
            }
            "- [${n.label}] ($flags) @(${n.nx},${n.ny})"
        }.ifBlank { "(无可用控件树，请直接参考截图坐标)" }

        val recentHistory = if (historyLog.isEmpty()) {
            "无"
        } else {
            historyLog.takeLast(8).joinToString("\n")
        }

        val userPrompt = """
目标任务：$goal
当前进度：第 ${stepIndex + 1}/$maxSteps 步
当前前台包名：${snapshot.packageName}
手机屏幕物理分辨率：${snapshot.screenWidth}x${snapshot.screenHeight}（所有坐标统一使用 0..1000 归一化坐标！）

最近执行记录：
$recentHistory

当前界面关键控件列表（括号内为归一化坐标 @(nx,ny)）：
$uiSummary

请结合屏幕截图和上方控件坐标，只输出一个 JSON 对象决定下一步动作，不要输出额外解释或 Markdown 之外的废话。
        """.trimIndent()

        val userContent = JSONArray()
            .put(JSONObject().put("type", "text").put("text", userPrompt))
            .put(
                JSONObject()
                    .put("type", "image_url")
                    .put(
                        "image_url",
                        JSONObject().put("url", "data:image/jpeg;base64,${snapshot.jpegBase64}")
                    )
            )

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
            .put(JSONObject().put("role", "user").put("content", userContent))

        val payload = JSONObject().apply {
            put("model", config.llmModel)
            put("max_tokens", 1200)
            put("temperature", 0.2)
            put("messages", messages)
        }

        val req = Request.Builder()
            .url("${config.llmBaseUrl.trimEnd('/')}/chat/completions")
            .header("Authorization", "Bearer ${config.llmApiKey}")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("视觉模型调用失败 HTTP ${resp.code}: ${raw.take(260)}")
            }
            val root = JSONObject(raw)
            val content = root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content", "")
                .trim()
            parseDecision(content)
        }
    }

    private fun parseDecision(rawContent: String): AgentDecision {
        val jsonText = extractJsonObject(rawContent)
        val obj = JSONObject(jsonText)
        val action = ActionType.fromWire(obj.optString("action", "wait"))
        return AgentDecision(
            thought = obj.optString("thought", ""),
            action = action,
            nx = obj.optInt("nx", 500).coerceIn(0, 1000),
            ny = obj.optInt("ny", 500).coerceIn(0, 1000),
            nx2 = obj.optInt("nx2", 500).coerceIn(0, 1000),
            ny2 = obj.optInt("ny2", 250).coerceIn(0, 1000),
            durationMs = obj.optLong("durationMs", 350L).coerceIn(100L, 2000L),
            text = obj.optString("text", ""),
            appName = obj.optString("app", ""),
            waitMs = obj.optLong("ms", 1200L).coerceIn(300L, 5000L),
            reply = obj.optString("reply", ""),
            riskWarning = obj.optString("risk_warning", "")
        )
    }

    private fun extractJsonObject(text: String): String {
        val cleaned = text.trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return cleaned.substring(start, end + 1)
        }
        throw IllegalStateException("模型未返回有效 JSON 动作：$text")
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        private val SYSTEM_PROMPT = """
你是面向中老年用户的手机操作 AI 助手，通过屏幕截图和控件树一步步完成用户交代的任务。

坐标规范：
- 所有坐标均为 0..1000 的相对坐标：(0,0) 是屏幕左上角，(1000,1000) 是右下角。
- 优先直接参考「关键控件列表」中给出的 @(nx,ny) 坐标。

严格只返回一个合法 JSON 对象，字段如下：
{
  "thought": "简短说明这一步看到了什么、为什么要这样操作",
  "action": "tap | long_press | swipe | input_text | back | home | recents | open_app | wait | ask_user | finish",
  "nx": 500,
  "ny": 500,
  "nx2": 500,
  "ny2": 250,
  "durationMs": 350,
  "text": "当 action=input_text 时要输入的文字",
  "app": "当 action=open_app 时填应用中文名如 微信 / 支付宝 / 抖音",
  "ms": 1200,
  "reply": "当 action=finish 或 ask_user 时对用户说的一句通俗中文",
  "risk_warning": "若即将点击支付/转账/密码/删除按钮，填中文提示语，否则留空"
}

动作选择原则：
1. 如果目标 App 还没打开，优先用 open_app 直接打开（例如 app="微信"），少在桌面翻页找图标。
2. 需要输入文字时用 input_text 并指定输入框坐标 nx, ny。
3. 弹窗广告或系统权限弹窗挡路时先关掉。
4. 涉及付款、转账、输密码、删除账号/记录时，务必在 risk_warning 中提醒。
5. 任务已完成或已经在屏幕读到了用户要的答案，立即使用 action="finish"，把答案写进 reply 告诉用户。
6. 找不到必要信息或需要用户本人拿主意（如密码/验证码/收件人选谁），使用 action="ask_user" 并在 reply 问用户。
        """.trimIndent()
    }
}
