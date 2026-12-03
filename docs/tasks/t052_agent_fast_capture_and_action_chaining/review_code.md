# Task review t052（reviewer_focus: 代码）

- task：`t052_agent_fast_capture_and_action_chaining`
- spec：`docs/tasks/t052_agent_fast_capture_and_action_chaining/task.md`
- diff_anchor：`bc8ecad90f75b1e95ccd54f70d80f8b2565ba0a2`
- target：`git diff bc8ecad90f75b1e95ccd54f70d80f8b2565ba0a2`
- round：1
- reviewed_at：2026-12-03T20:02:45+08:00

reviewed_scope: 44422e12e59a454f

## Findings

### t052_code_f001 - 无节点画布下隔步点击后的 `Type` 聚焦前置判定偏宽松

- 严重度：minor
- 锚点：边界条件（`ActionChaining.isTypeTargetReady`）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/action_chaining.kt:29-36`
- 问题：当目标应用为自绘/无障碍不可读画布（`snapshot.editableFields` 为空）时，`isTypeTargetReady` 使用 `priorActions.any { it is AgentAction.Tap || it is AgentAction.LongPress || it is AgentAction.Type }` 放行后续 `Type`。若模型在同一连发中发出 `[Tap, Swipe, Type]` 或 `[Tap, Back, Type]`，即便中间的 `Swipe`/`Back` 已使前序点击失焦或滚动错位，仍会判定已就绪而直接执行 `Type`。
- 建议：在 `editableFields.isEmpty()` 分支改为检查最后一个非 `Wait` 的前置动作是否为 `Tap` / `LongPress` / `Type`（即 `priorActions.lastOrNull { it !is AgentAction.Wait }`），既兼容 `Tap -> Wait -> Type`，又避免 `Swipe` / `Back` / `Launch` 后的过期点击误放行。

### t052_code_f002 - 设置页截图短边输入溢出或清空时静默回退默认值

- 严重度：minor
- 锚点：边界条件（配置表单校验一致性）
- 位置：`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:243-244`
- 问题：保存配置时通过 `captureShortSide.text.toString().trim().toIntOrNull() ?: AgentConfig.DEFAULT_CAPTURE_SHORT_SIDE` 解析输入。若用户清空输入框或粘贴超出 `Int` 上限的数字（`toIntOrNull()` 返回 `null`），不会触发 `AgentConfig.validationError()`（`480..1080` 范围提示），而是静默写入 `720` 并提示保存成功（与同处第 242 行 `maxSteps` 的历史写法一致）。
- 建议：对非空但无法解析为 `Int` 的输入直接拦截并提示范围错误，或至少在空值回填 `720` 后同步刷新输入框显示文本。

## 结论

- 本轮新发现：2 条（`critical` 0、`important` 0、`minor` 2）
- 未进表的提示：
    - 文件过大（`≥400` 行）：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt` 当前 `457` 行（基线 `452` 行，本 task 净增 `5` 行），建议后续拆出外设连接/测试夹具逻辑。
    - 函数圈复杂度与轻量 DRY：`ActionParser.parse`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:145-209`）已抽离 `parseSingleAction` 使总分支较基线（~27）下降至约 18–19，但仍含多层消息解包与 `actions` 数组循环校验，建议继续拆出消息体解析与 `actions` 解析 helper；`AccessibilityUiObserver.elements()` 与 `contentSignature()`（`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:167-188`）有 6 行窗口摘要构造重复，可提取私有 helper。
    - 7 视角审视补充：已完整扫描安全（无障碍 `password` 节点在 `contentSignature()` 脱敏为 `***`，`capture_short_side` 走加密 `AgentState` 持久化且向后兼容旧状态缺省字段，`launchAllowedTarget` 维持白名单围栏）、正确性、契约/Breaking、性能/资源（Bitmap `createScaledBitmap` 临时副本在 `finally` 正确 `recycle()`，无障碍节点树遍历走 `safeRecycle()`）、健壮性/可观测与文档规格一致性（`architecture.md`、`testing.md`、`standalone_voice_assistant.md` 均与实现对齐），未发现阻断性缺陷。
- 总体判断：端侧按需短边压缩、有界 4 步连发及逐 step 实时安全/包名/聚焦复核、以及基于窗口内容签名的自适应快等均已完整正确落地，无未解决 `critical` / `important` 问题，予以通过。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核对 `src/app/src/main/java/com/aifei/agent/service/capture_scale.kt:14-62`、`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:121-185,267,345-357`、`src/app/src/main/java/com/aifei/agent/agent/agent_config.kt:21,32-33,49-51`、`src/app/src/main/java/com/aifei/agent/agent/agent_state.kt:26,64-70`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:300-308` 与 `src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:95`，确认按需截图按配置短边上限（默认 `720`，区间 `480..1080`）等比压缩且小图不放大，Mac 共享保持 `1600px` 长边不变，`JpegFrame`/`AgentFrame`/`VlmRequestBuilder` 保留原始 `screenWidth`/`screenHeight` 供 `0..1000` 归一化坐标无偏移映射。
- AC-002：TICK-VALID，re_verified。核对 `src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:48-52,143,175-209`、`src/app/src/main/java/com/aifei/agent/agent/action_chaining.kt:11-36` 与 `src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:78-88,177-285`，确认解析器兼容单步 `action` 与数组 `actions`（`>4` 步拒绝且运行时兜底截断），每步执行前实时复核急停、重读 `observer.snapshot()` 检查锁屏/来电/密码框/白名单/动作高风险词、第 2 步起检查包名跳变与 `Type` 聚焦前置（命中即中止剩余步骤并重取新帧），并复用 `t051` 防呆门禁及执行失败即时终止。
- AC-003：TICK-VALID，re_verified。核对 `src/app/src/main/java/com/aifei/agent/agent/peripheral_actuator.kt:131-134,176-195`、`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:177-188` 与 `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:320`，确认 `AgentAction.Wait` 经 `waitAdaptively` 以 `100ms` 时间片轮询 `stop.isStopped()` 与活动窗口 `contentSignature()`，内容变化或急停立即提前退出（急停返回失败结果），静止时按 `maxOf(slept, clockMs() - startMs)` 约束不超过预算上限正常结束。

coverage = 3 / 3

verdict: PASS

## Round 2 (2026-12-03T20:16:43+08:00)

- round：2
- diff_anchor：`bc8ecad90f75b1e95ccd54f70d80f8b2565ba0a2`
- target：`git diff bc8ecad90f75b1e95ccd54f70d80f8b2565ba0a2`
- reviewed_at：`2026-12-03T20:16:43+08:00`

reviewed_scope: 58bb227ddca49f9b

### Findings

无新增 finding。

### 结论

- 前轮 finding 复核：
    - `t052_code_f001`（minor）：**已消除**。`src/app/src/main/java/com/aifei/agent/agent/action_chaining.kt:29-37` 中 `isTypeTargetReady` 在 `snapshot.editableFields.isEmpty()` 分支已改为 `priorActions.lastOrNull { it !is AgentAction.Wait }`，仅当最近有意义前置动作为 `Tap` / `LongPress` / `Type` 时放行，准确放行 `[Tap, Wait, Type]` 并拦截 `[Tap, Swipe, Type]` / `[Tap, Back, Type]`。
    - `t052_code_f002`（minor）：**已消除**。`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:243-250` 对清空输入恢复默认值 `720` 并同步调用 `captureShortSide.setText("720")` 刷新回显；对非空但无法解析为 `Int`（如整型溢出）转为 `-1`，交由 `AgentConfig.validationError()` 报错阻止保存。
    - Round 1 非阻断建议复核：`AccessibilityUiObserver.summarizeServiceWindow`（`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:167-188`）已消除 `elements()` 与 `contentSignature()` 的 6 行重复；`ActionParser` 已拆分 `extractDecisionJson` 与 `parseChainActions`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:145-224`），`ActionParser.parse` 圈复杂度降至 ~7–10（低于 10/15 阈值）。
- 本轮新发现：0 条（`critical` 0、`important` 0、`minor` 0）
- 未进表的提示：
    - 文件过大（`≥400` 行）：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt` 当前 `459` 行（基线 `452` 行，本 task 净增 `7` 行），仍建议后续拆出外设连接或测试夹具逻辑。
    - 历史对称代码提示：`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:242` 的 `maxSteps`（前序任务既有代码）仍沿用 `toIntOrNull() ?: AgentConfig.DEFAULT_MAX_STEPS`，本次未改动且属范围外。
    - 新增测试夹具与编码路径审视（7 视角扫描）：`AiFeiAccessibilityService.onDemandBitmapHook` 与 `completeOnDemandBitmapShot`（`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:119,131,145-152,159-165,183-205`）复用真实 `encodeBitmapForOnDemand` 并在 `finally` 安全 `recycle()` 位图、校验 `!active` 与递增计数（注：`active` 以值传递 `!timedOut.get()`，若 `takeScreenshot` 回调编码耗时跨越超时点仍可能更新内部计数，但不影响超时返回值且无资源泄漏）；`StandaloneAgentHost.testVlmHttpClient`（`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:55,211,338`）为 `@Volatile internal var`，`resetForTest()` 已清理，生产默认 `null` 回退共享 `vlmHttpClient`，无安全或生产污染风险。
- 总体判断：Round 1 全部 finding 及 DRY/圈复杂度建议均已真实修复，本轮新增夹具与统一编码路径未引入功能、安全或资源管理缺陷，全量 AC 实现真实完整，予以通过。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核对 `src/app/src/main/java/com/aifei/agent/service/capture_scale.kt:14-62`、`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:122-205,287,365-377`、`src/app/src/main/java/com/aifei/agent/agent/agent_config.kt:21,32-33,49-51`、`src/app/src/main/java/com/aifei/agent/agent/agent_state.kt:26,64-70`、`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:114,135,243-250,267`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:302-307` 与 `src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:95`，确认端侧按需截图按 `captureMaxShortSide`（默认 `720`，范围 `480..1080`，小图不放大）经 `completeOnDemandBitmapShot` / `ScreenshotScalePolicy.encodeByShortSide` 等比缩放编码，保留原始 `screenWidth`/`screenHeight` 透传至 `VlmRequestBuilder` 上下文，Mac 共享保持 `1600px` 长边不变，`PointerExecutor` 归一化坐标映射无偏移。
- AC-002：TICK-VALID，re_verified。核对 `src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:38-53,142-258`、`src/app/src/main/java/com/aifei/agent/agent/action_chaining.kt:11-82` 与 `src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:72-89,177-285`，确认解析器兼容单动作 `action` 与多动作数组 `actions`（`>4` 步拒绝 `too_many_actions`、`finish` 非末项拒绝 `finish_not_last`，运行时亦截断至上限 4 步），端侧运行循环逐 step 实时复检急停、`observer.snapshot()` 锁屏/高风险、包名跳变、`Type` 聚焦（含无节点画布末步邻接校验）与 `t051` 防呆门禁，异常或失败立即停止剩余步骤且不盲发后续点击或输入。
- AC-003：TICK-VALID，re_verified。核对 `src/app/src/main/java/com/aifei/agent/agent/peripheral_actuator.kt:131-134,176-200`、`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:172-188` 与 `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:322`，确认 `AgentAction.Wait` 经 `waitAdaptively` 以 `100ms` 时间片轮询 `stop.isStopped()` 与 `AccessibilityUiObserver.contentSignature()`（只观察活动应用窗口并脱敏密码框为 `***`），内容变化或急停立即提前结束（急停返回失败结果），静止时按 `maxOf(slept, clockMs() - startMs)` 约束不超过上限正常结束。

coverage = 3 / 3

verdict: PASS
