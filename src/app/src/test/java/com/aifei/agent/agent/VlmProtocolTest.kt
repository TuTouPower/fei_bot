package com.aifei.agent.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class VlmProtocolTest {
    private fun response(content: Any): String = JSONObject().put(
        "choices", JSONArray().put(
            JSONObject().put("message", JSONObject().put("role", "assistant").put("content", content))
        )
    ).toString()

    private fun config() = AgentConfig(
        vlmBaseUrl = "https://api.example.com",
        vlmApiKey = "key",
        vlmModel = "vlm-1",
    )

    @Test
    fun `request carries model, prompt, goal and jpeg data uri`() {
        val json = JSONObject(
            VlmRequestBuilder.build(
                config(), "打开表单", AgentFrameView("QUJD", 1080, 2400),
                ObservationView("com.aifei.testapp", elements = listOf("按钮")),
                listOf("偏好=中文"), 2, 42L,
            )
        )
        assertEquals("vlm-1", json.getString("model"))
        val messages = json.getJSONArray("messages")
        assertTrue(messages.getJSONObject(0).getString("content").contains("0..1000"))
        val user = messages.getJSONObject(1).getJSONArray("content")
        assertTrue(user.getJSONObject(0).getString("text").contains("帧序号：42"))
        assertTrue(user.getJSONObject(0).getString("text").contains("偏好=中文"))
        assertEquals("data:image/jpeg;base64,QUJD", user.getJSONObject(1).getJSONObject("image_url").getString("url"))
    }

    @Test
    fun `system prompt switches allowed scope between daily and dev-test modes`() {
        val dailyJson = JSONObject(
            VlmRequestBuilder.build(
                config().copy(scopeMode = AgentScopeMode.DAILY),
                "打开微信",
                AgentFrameView("QUJD", 1080, 2400),
                ObservationView("com.tencent.mm"),
                emptyList(),
                1,
                1L,
            )
        )
        val dailyPrompt = dailyJson.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(dailyPrompt, dailyPrompt.contains("日常使用模式"))
        assertTrue(dailyPrompt, !dailyPrompt.contains("只允许操作测试 App com.aifei.testapp"))

        val devJson = JSONObject(
            VlmRequestBuilder.build(
                config().copy(scopeMode = AgentScopeMode.DEV_TEST),
                "打开测试App",
                AgentFrameView("QUJD", 1080, 2400),
                ObservationView("com.aifei.testapp"),
                emptyList(),
                1,
                1L,
            )
        )
        val devPrompt = devJson.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(devPrompt, devPrompt.contains("开发测试模式"))
        assertTrue(devPrompt, devPrompt.contains("只允许操作测试 App com.aifei.testapp"))
    }

    @Test
    fun `daily system prompt injects superapp guardrails and context formats feedback flags`() {
        val dailyPrompt = VlmRequestBuilder.systemPrompt(AgentScopeMode.DAILY)
        assertTrue(dailyPrompt, dailyPrompt.contains("×") && dailyPrompt.contains("跳过") && dailyPrompt.contains("弹窗卡片主体"))
        assertTrue(dailyPrompt, dailyPrompt.contains("中部") && dailyPrompt.contains("店铺") && dailyPrompt.contains("头像"))
        assertTrue(dailyPrompt, dailyPrompt.contains("权限") && dailyPrompt.contains("不允许") && dailyPrompt.contains("暂不"))
        assertTrue(dailyPrompt, dailyPrompt.contains("短距离") && dailyPrompt.contains("半屏") && dailyPrompt.contains("长距离") && dailyPrompt.contains("短视频"))
        assertTrue(dailyPrompt, dailyPrompt.contains("来电"))
        assertTrue(dailyPrompt, dailyPrompt.contains("com.aifei.agent"))

        // DEV_TEST 白名单限制保持不退化
        assertFalse(AgentPackages.isPackageAllowed("com.tencent.mm", AgentScopeMode.DEV_TEST))
        assertTrue(AgentPackages.isPackageAllowed(AgentPackages.TEST_APP, AgentScopeMode.DEV_TEST))

        val req = JSONObject(
            VlmRequestBuilder.build(
                config().copy(scopeMode = AgentScopeMode.DAILY),
                "发送评价",
                AgentFrameView("QUJD", 1080, 2400),
                ObservationView(
                    foregroundPackage = AgentPackages.SELF_APP,
                    lastActionSummary = "tap(500, 300) 已执行",
                    screenChangedSinceLastAction = false,
                    callBannerPresent = true,
                    callBannerHint = "顶栏存在来电悬浮横幅（禁点区域：(0,0)-(1000,180)），严禁点击或滑动该区域",
                    selfAppForeground = true,
                ),
                emptyList(),
                3,
                9L,
            )
        )
        val userText = req.getJSONArray("messages")
            .getJSONObject(1)
            .getJSONArray("content")
            .getJSONObject(0)
            .getString("text")
        assertTrue(userText, userText.contains("上一步动作：tap(500, 300) 已执行"))
        assertTrue(userText, userText.contains("上一步动作后画面是否变化：否"))
        assertTrue(userText, userText.contains("禁止假装") || userText.contains("严禁假装"))
        assertTrue(userText, userText.contains("来电悬浮横幅"))
        assertTrue(userText, userText.contains("自身界面"))

        // 画面变化为是时也清晰回传到上下文
        val changedReq = JSONObject(
            VlmRequestBuilder.build(
                config().copy(scopeMode = AgentScopeMode.DAILY),
                "发送评价",
                AgentFrameView("QUJD", 1080, 2400),
                ObservationView(
                    foregroundPackage = "com.sankuai.meituan",
                    lastActionSummary = "tap(300, 400) 已执行",
                    screenChangedSinceLastAction = true,
                ),
                emptyList(),
                2,
                2L,
            )
        )
        val changedText = changedReq.getJSONArray("messages")
            .getJSONObject(1)
            .getJSONArray("content")
            .getJSONObject(0)
            .getString("text")
        assertTrue(changedText, changedText.contains("上一步动作：tap(300, 400) 已执行"))
        assertTrue(changedText, changedText.contains("上一步动作后画面是否变化：是"))
    }

    @Test
    fun `parse clamps coordinates and keeps frame sequence`() {
        val content = JSONObject().put("thought", "点击").put("frame_seq", 7).put(
            "action", JSONObject().put("type", "tap").put("x", 1200).put("y", -5)
        )
        val decision = ActionParser.parse(response(content))
        assertEquals(AgentAction.Tap(1000, 0), decision.action)
        assertEquals(7L, decision.frameSeq)
        assertEquals("点击", decision.thought)
    }

    @Test
    fun `parse finish and ask_user decisions`() {
        val finish = ActionParser.parse(
            response(JSONObject().put("action", JSONObject().put("type", "finish")).put("reply", "完成"))
        )
        assertEquals(AgentAction.Finish, finish.action)
        assertEquals("完成", finish.reply)

        val ask = ActionParser.parse(response(JSONObject().put("ask_user", "请确认付款")))
        assertEquals("请确认付款", ask.askUser)
        assertTrue(ask.action == null)
    }

    @Test
    fun `risk response is parsed without an action`() {
        val decision = ActionParser.parse(
            response(JSONObject().put("risk", true).put("thought", "支付界面"))
        )
        assertTrue(decision.risk)
        assertTrue(decision.action == null)
    }

    @Test
    fun `fenced json and nested action object are accepted`() {
        val content = "```json\n{\"action\":{\"type\":\"key\",\"combo\":\"enter\"}}\n```"
        assertEquals(AgentAction.Key("enter"), ActionParser.parse(response(content)).action)
    }

    @Test
    fun `malformed responses yield explicit errors`() {
        assertEquals("invalid_response", ActionParser.parse("not json").error)
        assertEquals("empty_choices", ActionParser.parse("{}").error)
        assertEquals(
            "unknown_action:dance",
            ActionParser.parse(response(JSONObject().put("action", JSONObject().put("type", "dance")))).error
        )
    }

    @Test
    fun `action parser parses bounded actions array and rejects sequences exceeding max chain limit`() {
        val chainJson = JSONObject()
            .put("thought", "点击输入框并填入文字提交")
            .put("frame_seq", 11)
            .put(
                "actions",
                JSONArray()
                    .put(JSONObject().put("type", "tap").put("x", 300).put("y", 200))
                    .put(JSONObject().put("type", "type").put("text", "你好"))
                    .put(JSONObject().put("type", "tap").put("x", 850).put("y", 200))
            )
        val parsed = ActionParser.parse(response(chainJson))
        assertEquals(null, parsed.error)
        assertEquals(11L, parsed.frameSeq)
        assertEquals(
            listOf<AgentAction>(
                AgentAction.Tap(300, 200),
                AgentAction.Type("你好"),
                AgentAction.Tap(850, 200),
            ),
            parsed.resolvedActions(),
        )

        val exactMaxJson = JSONObject()
            .put("frame_seq", 12)
            .put(
                "actions",
                JSONArray().apply {
                    repeat(ActionParser.MAX_CHAIN_ACTIONS) { idx ->
                        if (idx < ActionParser.MAX_CHAIN_ACTIONS - 1) {
                            put(JSONObject().put("type", "tap").put("x", 100 + idx * 10).put("y", 200))
                        } else {
                            put(JSONObject().put("type", "finish"))
                        }
                    }
                }
            )
            .put("reply", "完成四步")
        val exactMaxParsed = ActionParser.parse(response(exactMaxJson))
        assertEquals(null, exactMaxParsed.error)
        assertEquals(ActionParser.MAX_CHAIN_ACTIONS, exactMaxParsed.resolvedActions().size)
        assertEquals(AgentAction.Finish, exactMaxParsed.resolvedActions().last())

        val finishNotLastJson = JSONObject()
            .put("frame_seq", 13)
            .put(
                "actions",
                JSONArray()
                    .put(JSONObject().put("type", "finish"))
                    .put(JSONObject().put("type", "tap").put("x", 200).put("y", 200))
            )
        assertEquals("finish_not_last", ActionParser.parse(response(finishNotLastJson)).error)

        val emptyActionsMissingSingle = JSONObject()
            .put("frame_seq", 14)
            .put("actions", JSONArray())
        assertEquals("missing_action", ActionParser.parse(response(emptyActionsMissingSingle)).error)

        val tooManyJson = JSONObject()
            .put("frame_seq", 15)
            .put(
                "actions",
                JSONArray().apply {
                    repeat(ActionParser.MAX_CHAIN_ACTIONS + 1) { idx ->
                        put(JSONObject().put("type", "tap").put("x", 100 + idx * 10).put("y", 200))
                    }
                }
            )
        val rejected = ActionParser.parse(response(tooManyJson))
        assertTrue(rejected.error.orEmpty().startsWith("too_many_actions"))
    }

    @Test
    fun `parsed multi-action json drives LocalAgentRuntime chain end to end`() {
        val frames = object : FrameSource {
            var current = AgentFrame(1L, "QUJD", "d1", 1L)
            override fun latest(): AgentFrame = current
            override fun waitNewerThan(seq: Long, timeoutMs: Long): AgentFrame {
                current = AgentFrame(seq + 1, "QUJD", "d${seq + 1}", seq + 1)
                return current
            }
        }
        var focused = false
        var textInBox = ""
        val executed = mutableListOf<AgentAction>()
        val responses = ArrayDeque(
            listOf(
                response(
                    JSONObject()
                        .put("thought", "点框填字并提交")
                        .put("frame_seq", 1)
                        .put(
                            "actions",
                            JSONArray()
                                .put(JSONObject().put("type", "tap").put("x", 350).put("y", 280))
                                .put(JSONObject().put("type", "type").put("text", "测试连发"))
                                .put(JSONObject().put("type", "tap").put("x", 850).put("y", 280))
                        )
                ),
                response(
                    JSONObject()
                        .put("frame_seq", 2)
                        .put("action", JSONObject().put("type", "finish"))
                        .put("reply", "JSON连发完成")
                ),
            )
        )
        val result = LocalAgentRuntime(
            config = AgentRunConfig(maxSteps = 4, stuckThreshold = 2),
            frames = frames,
            observer = object : UiObserver {
                override fun snapshot(): UiSnapshot = UiSnapshot(
                    foregroundPackage = "com.sankuai.meituan",
                    allowedPackage = true,
                    editableFields = listOf(EditableFieldState(textInBox, focused = focused, bounds = NormalizedRect(100, 240, 700, 320))),
                    clickableTargets = listOf(ClickableTarget("提交", NormalizedRect(780, 240, 940, 320))),
                )
                override fun elements(): List<String> = emptyList()
            },
            decider = object : Decider {
                override fun decide(goal: String, frame: AgentFrame, observation: ObservationView, memory: List<String>, step: Int): Decision =
                    ActionParser.parse(responses.removeFirst())
            },
            actuator = object : Actuator {
                override fun execute(action: AgentAction): ExecutionResult {
                    executed += action
                    when (action) {
                        is AgentAction.Tap -> if (action.x == 350) focused = true
                        is AgentAction.Type -> textInBox = action.text
                        else -> Unit
                    }
                    return ExecutionResult(true)
                }
                override fun releaseAll() = Unit
            },
            feedback = object : AgentFeedback { override fun notify(message: String) = Unit },
            stop = HardStopController(),
        ).run("JSON直连连发")

        assertEquals(LocalAgentRuntime.STATUS_FINISHED, result.status)
        assertEquals("JSON连发完成", result.reply)
        assertEquals(
            listOf<AgentAction>(
                AgentAction.Tap(350, 280),
                AgentAction.Type("测试连发"),
                AgentAction.Tap(850, 280),
            ),
            executed,
        )
    }
}
