# Task review t051（reviewer_focus: 测试）

- task：`t051_agent_superapp_guardrails_and_presend`
- spec：`docs/tasks/t051_agent_superapp_guardrails_and_presend/task.md`
- diff_anchor：`6b57bf9e313c6bd07d61481123e563247c744bf1`
- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：1
- reviewed_at：2026-12-03T19:06:31+08:00

reviewed_scope: f0e6f2462c9f224f

## Findings

### t051_test_f001 - `VlmProtocolTest` 对日常模式实战防坑提示词规则的关键词断言过宽

- 严重度：minor
- 锚点：AC-003（「系统提示词完整包含开屏弹窗关 `×`、列表卡片点中部、权限弹窗默认拒授及长短滑动区分规则」）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/VlmProtocolTest.kt:82-85`
- 问题：新增测试 `daily system prompt injects superapp guardrails and context formats feedback flags` 验证 `VlmRequestBuilder.systemPrompt(AgentScopeMode.DAILY)` 时，第 82 行使用析取断言 `dailyPrompt.contains("×") || dailyPrompt.contains("跳过")`，且第 83–85 行仅检查 `"中部"`、`"不允许" && "暂不"`、`"短距离" && "长距离"` 等孤立片段。若生产提示词意外删去 `"×"` 或「严禁点击弹窗卡片主体」约束但保留 `"跳过"`，或删去「避开顶部店铺/头像」「权限」「短视频/半屏」等语义核心词，该测试仍会保持通过（实际核查 `src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:64-68` 当前完整包含 4 条规范，故本项为断言回归灵敏度问题，不阻断 AC）。
- 建议：将 `VlmProtocolTest.kt:82-85` 收紧为对关键规则语义的合取校验，例如同时断言 `"×"`、`"跳过"`、`"弹窗卡片主体"`、`"店铺"`（或 `"头像"`）、`"权限"` 与 `"短视频"`（或 `"半屏"`）。

### t051_test_f002 - 来电悬浮横幅 `Swipe` 运行时编排路径与 `AccessibilityUiObserver` 跨窗口来电实树路径未直达

- 严重度：minor
- 锚点：AC-001（「任务运行期间若前台出现全屏来电界面……」「当检测到顶栏出现来电悬浮横幅时，禁止点击横幅区域」）与测试结构一致性
- 位置：`src/app/src/test/java/com/aifei/agent/agent/SuperappGuardrailsTest.kt:90-161,557-567`、`src/app/src/test/java/com/aifei/agent/service/SuperappObserverTest.kt:49-145`
- 问题：1）`SuperappGuardrailsTest.kt:90` 测试方法命名为 `` `floating call banner blocks taps and swipes inside banner while allowing taps below` ``，但方法体内（`90-161` 行）仅构造 `Tap` 经过 `LocalAgentRuntime`，`Swipe` 穿过来电横幅与横幅外安全滑动仅在末尾另一用例 `557-567` 行直接调用 `ActionGuardrailState.evaluateBeforeExecute` 覆盖，未能验证横幅 `Swipe` 在 `LocalAgentRuntime` 中的 `STATUS_BLOCKED_RISK` 与零动作下发闭环；2）`SuperappObserverTest.kt:49-145` 对全屏来电与顶栏来电悬浮横幅的检验均直接构造内部快照 `ObservedWindow`，虽 `buildUiSnapshot` 确为生产实现且 `AccessibilityUiObserver.readWindowFromRoot` 已在 `149-391` 行被 Robolectric 窗口树覆盖，但 `TYPE_SYSTEM` 来电横幅窗口经 `AccessibilityWindowInfo.getBoundsInScreen` 到 `CallScreenDetector` 的整链尚未通过 Robolectric `AccessibilityUiObserver.snapshot()` 直接贯通。
- 建议：在 `SuperappGuardrailsTest.kt:90-161` 补齐 `Swipe` 穿过横幅的 `LocalAgentRuntime` 阻断断言，并在 `SuperappObserverTest.kt` 增加使用 Robolectric `AccessibilityWindowInfo(TYPE_SYSTEM)` + `AccessibilityNodeInfo` 驱动 `AccessibilityUiObserver.snapshot()` 识别全屏来电与来电悬浮横幅的用例。

## 结论

- 改测方向复核：无。`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1` 中既有测试（含 `VlmProtocolTest.kt` 原有 7 个用例及 `LocalAgentRuntimeTest.kt`、`SystemIntentTest.kt`、`VoiceDialogCoordinatorTest.kt` 等全部既有套件）均未被删减、跳过或就地改写预期，未发现任何「迁就实现」的改测；`SuperappObserverTest.kt:147,202` 的 `@Suppress("DEPRECATION")` 经核查仅用于屏蔽 Robolectric SDK 32 测试中 `AccessibilityNodeInfo.obtain()` / `AccessibilityWindowInfo.obtain()` 的 API 弃用编译告警，未掩盖断言失败或类型错误。
- 本轮新发现：2 条（均为 minor，无 critical / important）
- 未进表的提示：可选覆盖扩展（不阻断）：`ActionGuardrailState` 中针对无文字但带 `send`/`submit`/`publish` 后缀 `viewId` 的发送目标匹配（`action_guardrails.kt:310-312`）、父容器可点击封装 `isSelfOrParentClickable`（`accessibility_ui_observer.kt:362`）、`ExecutionResult(ok = true, textCommitted = false)` 分支（`action_guardrails.kt:322-325`），以及输入文本后立即点击「取消」/「返回」等非发送控件不被误判为重复发送的正交路径，可按需补充专项单测。
- 总体判断：3 条 AC 均有真实、离线可复现的 JVM 与 Robolectric 端到端单测直接支撑，独立强制重跑 `:app:testDebugUnitTest --rerun-tasks` 全部 42 个测试套件共 226 条用例全部通过（0 失败、0 错误、0 跳过），无阻断级 defect，本轮 verdict 为 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已独立执行 `:app:testDebugUnitTest --rerun-tasks` 全量通过（226/226），并核查 `SuperappGuardrailsTest.kt:48-248` 与 `SuperappObserverTest.kt:49-145`：验证 `CallScreenDetector` 识别系统来电与 VoIP 接听页（排除隐私协议弹窗）、`LocalAgentRuntime` 遇全屏来电零动作立即暂停并反馈「请本人处理来电」、顶栏来电悬浮横幅区域内拦截而区域外放行，以及前台为 `com.aifei.agent` 时拦截自点/自填/自启动并仅放行 `home`/`launch` 切出/`finish`。
- AC-002：TICK-VALID，re_verified。已独立执行 `:app:testDebugUnitTest --rerun-tasks` 全量通过，并核查 `SuperappGuardrailsTest.kt:251-489,539-555` 与 `SuperappObserverTest.kt:149-391`：端到端串联真实 `LocalAgentController`、`AccessibilityUiObserver`（含 `isShowingHintText` 判空）、`TextInputRouter`、`PeripheralActuator`、`BleHidClient` 与 OkHttp VLM 拦截器，实证文本未上屏或空框时阻断「发送/提交/发布」并返回含「未上屏」诊断原因供重填，无可读节点画布按成功回执放行（契约区「有意不测」），且紧邻重复点击同一带字或无文字图标发送按钮被拦截而重填新内容后允许再次发送。
- AC-003：TICK-VALID，re_verified。已独立执行 `:app:testDebugUnitTest --rerun-tasks` 全量通过，并核查 `SuperappGuardrailsTest.kt:492-537`、`VlmProtocolTest.kt:47-145` 与 `VoiceDialogCoordinatorTest.kt:121-229`：验证 `LocalAgentRuntime` 与 `VlmRequestBuilder` 将上一步动作摘要与「画面是否变化（是/否/无）」及不变时禁止假装成功提示写入请求 JSON，日常模式系统提示完整注入开屏弹窗关 `×`/跳过、卡片点中部、权限默认拒授与长短滑动规则，且 `DEV_TEST` 模式提示词、包白名单拦截与既有 `RiskGuard` 优先级保持不退化。

coverage = 3 / 3

verdict: PASS

## Round 2 (2026-12-03T19:24:30+08:00)

reviewed_scope: 07b34dcb1d91c13c

### Findings

#### t051_test_f003 - `ActionGuardrailStateTest` 对软键盘收起位移发送按钮的重复点击用例未校验拦截原因

- 严重度：minor
- 锚点：AC-002 边界回归灵敏度（「紧邻上一轮已成功点击同一发送目标后再次重复点击同一发送按钮时被拦截防重发」）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/ActionGuardrailStateTest.kt:54-71`
- 问题：`shiftedGuard` 用例在 `snapAfter`（64 行）将输入框文本清空为 `EditableFieldState("", focused = true)`，而第 70 行仅断言 `shiftedGuard.evaluateBeforeExecute(AgentAction.Tap(890, 915), snapAfter) is GuardOutcome.BlockRecoverable`，未校验 `.reason` 包含 `"重复"`（同方法 34 行与 87 行均显式校验 `.reason.contains("未上屏")`）。若 `ActionGuardrailState.isSameExplicitSendLabel` 失效并漏判纵坐标位移后的重复发送，后续 `verifyTextBeforeSend` 仍会因空输入框返回 `"发送前检查失败：文本未上屏，当前输入框仍为空"` 的 `GuardOutcome.BlockRecoverable`，导致该用例假绿而无法捕捉同标签防重发回归（`SuperappGuardrailsTest.kt:447` 与 `SuperappObserverTest.kt:506` 已在 AC-002 主链路显式断言 `"重复"` 及空 `editableFields` 图标防重发，故本项为位移专项断言灵敏度问题，不阻断 AC）。
- 建议：绑定 `evaluateBeforeExecute` 返回值并断言 `(outcome as GuardOutcome.BlockRecoverable).reason.contains("重复")`，并补充输入框非空或 `editableFields` 为空时位移 `"发送"` 按钮仍被拦截的断言。

### 结论

- 前轮 finding 复核：
    - `t051_test_f001`：**已消除**。`src/app/src/test/java/com/aifei/agent/agent/VlmProtocolTest.kt:82-87` 已将日常模式提示词断言由析取/孤立片段收紧为合取校验，完整覆盖开屏弹窗（`"×" && "跳过" && "弹窗卡片主体"`）、卡片点中部（`"中部" && "店铺" && "头像"`）、权限弹窗（`"权限" && "不允许" && "暂不"`）与长短滑动（`"短距离" && "半屏" && "长距离" && "短视频"`），并保留来电与 `com.aifei.agent` 护栏检查。
    - `t051_test_f002`：**已消除**。1）`src/app/src/test/java/com/aifei/agent/agent/SuperappGuardrailsTest.kt:146-176` 已在 `floating call banner blocks taps and swipes inside banner while allowing taps below` 中通过 `LocalAgentRuntime` 直接驱动划入顶栏横幅的 `Swipe(500, 700, 500, 50, 300)`（断言 `STATUS_BLOCKED_RISK` 与零动作下发）以及横幅外 `Tap`/`Swipe` 放行；2）`src/app/src/test/java/com/aifei/agent/service/SuperappObserverTest.kt:225-319` 新增 `real AccessibilityUiObserver recognizes TYPE_SYSTEM floating call banner and fullscreen call window tree`，使用 Robolectric `AiFeiAccessibilityService`、`AccessibilityWindowInfo(TYPE_SYSTEM)` 与 `AccessibilityNodeInfo` 贯通 `AccessibilityUiObserver.snapshot()` 识别顶栏来电悬浮横幅与切入 `com.android.incallui` 全屏来电。
- 改测方向复核：无。原 `SuperappGuardrailsTest.kt` 末尾直接调用 `ActionGuardrailState` 的单元用例迁入独立文件 `src/app/src/test/java/com/aifei/agent/agent/ActionGuardrailStateTest.kt`，`SuperappGuardrailsTest.kt:47-78` 提取 `runTestRuntime` 夹具后原有场景与断言全部保留（并补强了推理期来电切台并发用例 `102-123` 行与横幅 `Swipe` 运行时用例 `146-155` 行）；既有 `VlmProtocolTest.kt`、`LocalAgentRuntimeTest.kt`、`SystemIntentTest.kt` 与 `VoiceDialogCoordinatorTest.kt` 等套件无任何删减或「迁就实现」的改测；`SuperappObserverTest.kt:147,225,321` 的 `@Suppress("DEPRECATION")` 仅用于 Robolectric SDK 32 `AccessibilityNodeInfo.obtain()`/`AccessibilityWindowInfo.obtain()` API 弃用告警。
- 本轮新发现：1 条（`t051_test_f003`，minor；无 critical / important）
- 未进表的提示：可选覆盖扩展（不阻断）：`ActionGuardrailStateTest.kt:36-37` 对 `Key("enter")` 可补充 `.reason.contains("未上屏")` 断言；`ActionGuardrailState` 中 `SEND_VIEW_ID_REGEX` 对非发送语义 `viewId`（如 `sender_name`）的负向用例、连续 `Key("enter")` 重复提交拦截，以及到达 `maxSteps` 时 `LocalAgentRuntime.finishLoopExhausted` 沿用 `pendingGuardBlock` 状态的分支可按需补测。
- 总体判断：Round 1 两条测试 finding 已全部消除，针对 `t051_code_f001`–`f004` 修复后的新增与重构测试（含推理期来电打断、普通带文字按钮放行、Robolectric `TYPE_SYSTEM` 横幅树与 `ActionGuardrailStateTest` 拆分）整体真实可信，独立强制重跑 `src/gradlew -p src :app:testDebugUnitTest --rerun-tasks --console=plain` 全部 43 个测试套件共 229 条用例全部通过（0 失败、0 错误、0 跳过），仅新增 1 条非阻断 `minor`（`t051_test_f003`），本轮 verdict 为 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已独立执行 `:app:testDebugUnitTest --rerun-tasks` 全量通过（43 套件 229/229），并核查 `src/app/src/test/java/com/aifei/agent/agent/SuperappGuardrailsTest.kt:80-253`、`src/app/src/test/java/com/aifei/agent/agent/ActionGuardrailStateTest.kt:7-17` 与 `src/app/src/test/java/com/aifei/agent/service/SuperappObserverTest.kt:48-145,225-319`：验证 `CallScreenDetector` 与真实 Robolectric `AccessibilityUiObserver.snapshot()` 识别系统/VoIP 全屏来电与 `TYPE_SYSTEM` 顶栏悬浮横幅（排除隐私协议弹窗）、`LocalAgentRuntime` 在执行前及推理期来电切台伴随锁屏时均优先暂停返回 `STATUS_BLOCKED_RISK` 且零动作下发并发出含「来电」「请本人」提示、横幅区域内 `Tap`/`Swipe` 阻断而区域外放行，以及前台为 `com.aifei.agent` 时拦截自点/自长按/自滑/自填/自启动并放行 `home`/`launch` 切出/`finish`。
- AC-002：TICK-VALID，re_verified。已独立执行 `:app:testDebugUnitTest --rerun-tasks` 全量通过（229/229），并核查 `src/app/src/test/java/com/aifei/agent/agent/SuperappGuardrailsTest.kt:255-494`、`src/app/src/test/java/com/aifei/agent/agent/ActionGuardrailStateTest.kt:19-88` 与 `src/app/src/test/java/com/aifei/agent/service/SuperappObserverTest.kt:147-223,321-510`：端到端串联真实 `LocalAgentController`、`AccessibilityUiObserver`（含 `isShowingHintText` 判空与父容器可点击封装）、`TextInputRouter`、`PeripheralActuator`、`BleHidClient` 与 OkHttp VLM 拦截器，实证文本未上屏或空框时阻断「发送/提交/发布」及 `viewId` 发送图标并返回含「未上屏」诊断原因供重填（全自绘无节点画布凭确定性成功回执放行，符合「有意不测」），且紧邻重复点击带文字（含断言「重复」原因与外设单次落点校验）或无文字图标发送按钮被拦截而重填新内容与普通带文字按钮连点正常放行。
- AC-003：TICK-VALID，re_verified。已独立执行 `:app:testDebugUnitTest --rerun-tasks` 全量通过（229/229），并核查 `src/app/src/test/java/com/aifei/agent/agent/SuperappGuardrailsTest.kt:496-542`、`src/app/src/test/java/com/aifei/agent/agent/VlmProtocolTest.kt:46-145` 与 `src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:120-229`：验证 `LocalAgentRuntime` 与 `VlmRequestBuilder` 将上一步动作摘要及「上一步动作后画面是否变化（是/否/无）」与不变时严禁假装成功提示写入请求 JSON，日常模式系统提示以合取断言完整校验开屏弹窗关 `×`/跳过/禁点卡片主体、列表卡片点中部避开店铺/头像、权限弹窗默认不允许/暂不及普通列表短滑/短视频长滑区分，且 `DEV_TEST` 模式提示词、包白名单拦截与既有 `RiskGuard` 优先级保持不退化。

coverage = 3 / 3

verdict: PASS
