---
tid: "t052"
slug: "agent_fast_capture_and_action_chaining"
title: "端侧截图紧凑缩放、自适应快等与确定性多步连发"
status: "done"
branch: "t052_agent_fast_capture_and_action_chaining"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "bc8ecad90f75b1e95ccd54f70d80f8b2565ba0a2"
spec_source_sha: "d28bef4ba8d993f13227d66e071ced818e7bdf7d"
depends_on: "t051"
conflicts_with: ""
note: "借鉴竞品经验：上传前适度缩图提速省流、画面变化提前唤醒等待、可预判短连招单轮连发"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

1. 新增 `ScreenshotScalePolicy`（`src/app/src/main/java/com/aifei/agent/service/capture_scale.kt`），按短边上限等比压缩端侧按需截图并保留原始屏幕 `screenWidth`/`screenHeight`（不放大低于上限的小图），同时保留 `encodeBitmapForMacShare`（长边 `1600px`）使 Mac 共享清晰度不受影响；在 `AgentConfig` / `AgentState` / `LocalAgentStore` / `AgentSettingsActivity` 增加 `capture_short_side`（默认 `720px`，范围 `480..1080px`）持久化与界面配置，`StandaloneAgentHost` 将配置注入 `captureOnDemandShot`。
2. 扩展 `Decision` 与 `ActionParser`（`vlm_protocol.kt`）兼容单动作 `action` 与有界多动作数组 `actions`（上限 `MAX_CHAIN_ACTIONS = 4`，超出拒绝 `too_many_actions`，`finish` 非末项拒绝 `finish_not_last`）；新增 `ActionChaining` 与 `agent_contracts.kt`，在 `LocalAgentRuntime` 逐步复检急停、锁屏/风险护栏、`t051` 防呆门禁，并在第 2 步起检查前台包名跳变与 `Type` 前输入框聚焦/前序点击，任意异常中止剩余步骤并重取新帧；将契约接口独立至 `agent_contracts.kt` 使核心运行时文件保持 `<400` 行。
3. 新增 `UiObserver.contentSignature()`（`AccessibilityUiObserver` 单次读窗口+精简摘要），`PeripheralActuator` 通过 `waitAdaptively` 以 `100ms` 短片轮询界面签名、虚拟/系统时钟与急停状态，`StandaloneAgentHost` 绑定真实签名探针，界面更新或急停立即提前唤醒且静止不超时。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T20:03:53+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t052_code_f001|minor|已修|无节点画布（`editableFields` 为空）改按最后一个非 `Wait` 前置动作判断是否为 `Tap`/`LongPress`/`Type`，拦截 `[Tap, Swipe, Type]` 并放行 `[Tap, Wait, Type]`|`src/app/src/main/java/com/aifei/agent/agent/action_chaining.kt:29-38`|
|t052_code_f002|minor|已修|设置页 `captureShortSide` 对非空整型溢出或非数字输入转 `-1` 交由范围校验报错阻止保存；空值恢复默认 `720` 并同步回显输入框|`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:243-251`|
|t052_test_f001|important|已修|`AdaptiveWaitTest` 改为 Robolectric 驱动真实 `AiFeiAccessibilityService` 多窗口节点树与 `AccessibilityUiObserver.contentSignature()`，覆盖应用节点更新提前唤醒、密码脱敏、`TYPE_SYSTEM` 变化不误唤醒、空服务 `null` 回退、静止跑满预算与急停|`src/app/src/test/java/com/aifei/agent/agent/AdaptiveWaitTest.kt:28-190`|
|t052_test_f002|important|已修|`CompactScreenshotTest` 经 `StandaloneAgentHost.runManagedGoal` → `OnDemandFrameSource` → `AiFeiAccessibilityService.captureOnDemandShot(maxShortSidePx)` → `VlmClient` HTTP 请求体 → `PointerExecutor` 端到端实测 `540px`/`720px` 压缩尺寸、原屏 `1080x1920` 透传与 `BLE_ABS`/`BLE_REL` 无偏移映射|`src/app/src/test/java/com/aifei/agent/service/CompactScreenshotTest.kt:99-307`; `src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:118-190`; `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:55,340`|
|t052_test_f003|minor|已修|`CompactScreenshotTest` 将 540px 与 720px 体积比较收紧为严格 `<`，并补充横屏 `1920x1080` 真实位图压缩与 `1600px` Mac 共享校验|`src/app/src/test/java/com/aifei/agent/service/CompactScreenshotTest.kt:212-238`|
|t052_test_f004|minor|已修|补充连发中段 `t051` 未上屏可恢复拦截（`AbortAndReadback`）、运行时 `>4` 步截断、连发末项 `Finish`、显式 `locked=true`/中段敏感词 `Type`、无节点画布邻接焦点门禁，以及 `ActionParser` 4 步/空数组/`finish_not_last` 与 JSON 直连 `LocalAgentRuntime` 用例|`src/app/src/test/java/com/aifei/agent/agent/ActionChainingTest.kt:296-477`; `src/app/src/test/java/com/aifei/agent/agent/VlmProtocolTest.kt:220-346`|

注：同步提取 `AccessibilityUiObserver.summarizeServiceWindow` 消除 `elements()` 与 `contentSignature()` 的 6 行重复（`accessibility_ui_observer.kt:177-187`），拆分 `ActionParser.extractDecisionJson` 与 `parseChainActions` 降低 `ActionParser.parse` 圈复杂度（`vlm_protocol.kt:145-232`），并在 `LocalAgentConfigTest` / `VoiceScopeSettingsUiTest` 补齐 `480/1080/479/1081` 边界与溢出/清空保存行为。

### Round 2 (2026-12-03T20:17:42+08:00)

Round 2 零 finding（Round 1 全部 6 条 finding 已由独立代码与测试评审确认消除）。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`test_cmd` 全部通过（Python 语法检查通过；`pytest tests/unit -q` 467 通过；`:app:testDebugUnitTest` 238 通过、0 失败；`:testapp:testDebugUnitTest` 19 通过、0 失败；`:testapp:processReleaseMainManifest`、`assembleDebug`、`lintDebug` 全部通过；模板契约 393 通过、1 跳过）。
- 黑盒：通过 Robolectric + OkHttp 拦截器 + 真实 `StandaloneAgentHost` / `AiFeiAccessibilityService` / `OnDemandFrameSource` / `AccessibilityUiObserver.contentSignature()` / `PointerExecutor` / `AgentSettingsActivity` 验证端侧短边压缩（540/720/不放大）透传 VLM 上下文原屏尺寸 `1080x1920` 与 `BLE_ABS`/`BLE_REL` 无偏移映射、设置页边界/溢出校验与回显、单/多动作 JSON 连发及逐 step 风险/锁屏/急停/包名/聚焦/发送前拦截重入、多窗口活动内容变化自适应快等；真机连接状态 `adb get-state` 返回 `device`（`mWakefulness=Awake`、`showing=false`），离线回归 `pytest tests/unit/test_e2e_regression.py -q`（29 passed）通过，但真机靶场脚本 `python3 tests/e2e/test_testapp.py`（测 `:testapp`，未改动也不含 `t052` 逻辑）在魅族 20 上因设备 `shell uiautomator dump /sdcard/aifei_test_ui.xml` 失败及无障碍服务未绑定退出（选中 11 项、通过 0 项、失败 11 项），故真机端侧链路仍以软件单测与离线回归为验收依据。
- review：Round 2 独立代码与测试复审均 PASS（`reviewed_scope: 58bb227ddca49f9b`，Round 1 全部 6 项 finding 已确认消除，Round 2 代码/测试双轴均为 0 finding，AC-001..AC-003 全部 `TICK-VALID`）。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 实现端侧按需截图短边配置压缩（保留真实屏幕元数据且不影响 Mac 共享 1600px 长边）、有界多步动作连发（最多 4 步，逐 step 实时复检风险/锁屏/急停/包名/聚焦/发送前校验）以及基于窗口内容签名与急停的自适应快等。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: 已将 `t052` 登记至 [`docs/specs/standalone_voice_assistant.md`](../../specs/standalone_voice_assistant.md) `tasks` 清单。
