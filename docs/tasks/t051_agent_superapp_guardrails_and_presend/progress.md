---
tid: "t051"
slug: "agent_superapp_guardrails_and_presend"
title: "超级应用防坑规则、来电防误触与发送前二次校验"
status: "done"
branch: "t051_agent_superapp_guardrails_and_presend"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "6b57bf9e313c6bd07d61481123e563247c744bf1"
spec_source_sha: "6b57bf9e313c6bd07d61481123e563247c744bf1"
depends_on: ""
conflicts_with: ""
note: "借鉴竞品经验：开屏领券点外侧关闭、卡片点中部、来电停手不代挂、权限默认拒授与发送前核对文本"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- TDD 先红后绿完成端侧超级应用防坑护栏、来电保护与发送前二次防呆门禁：
    - 来电与悬浮横幅检测（`CallScreenDetector`、`AccessibilityUiObserver`、`RiskGuard`、`ActionGuardrailState`）：不新增敏感通话权限，仅基于无障碍窗口与节点特征识别系统电话与音视频通话接听页（排除普通隐私协议弹窗误判），触发 `RiskGuard` 立即暂停并提示本人处理来电；提取顶栏来电悬浮横幅归一化矩形区域并阻断指向或划入该区域的动作，横幅外正常操作不受影响。
    - 本助手自身界面防自噬（`AgentPackages.SELF_APP`、`ActionGuardrailState`）：前台为 `com.aifei.agent` 时，执行前拦截自身点击、长按、滑动、输入与自启动指令，仅放行 `home`、`launch` 切往目标应用与 `finish`，并向模型反馈原因供切出。
    - 发送/提交前二次防呆与防重发（`ActionGuardrailState`、`AccessibilityUiObserver`、`PeripheralActuator`）：区分 `isShowingHintText` 占位提示与真实输入文本，核验文本路由器回执及活动窗口可编辑节点文本（全自绘无节点画布仅凭文本路由器确定性成功回执放行）；输入未上屏或输入框仍为空时阻断发送/提交/发布并反馈原因供重填；结合控件标签、`viewId` 与紧跟输入后的同坐标短窗判定拦截连续重复点击（含无文字纸飞机图标），新 `Type` 重置发送目标记录。
    - 上下文反馈与日常模式实战提示词（`VlmRequestBuilder`、`LocalAgentRuntime`）：请求上下文始终回传上一步动作摘要与「画面是否变化」标记（不变时显式提示严禁假装成功），日常模式系统提示注入开屏弹窗点外侧 `×`/跳过、卡片点中部避开顶部店名头像、系统权限弹窗默认拒授、普通列表短滑与短视频流长滑区分规则；开发测试模式白名单保持不变。
- 同步登记 `docs/specs/standalone_voice_assistant.md` `tasks` 清单并更新 `docs/blueprint/{architecture,domain,testing}.md`。
- 2026-12-03T19:20:00+08:00 完成 Round 1 双轴审阅全部 6 条 finding 修复：先撤回全部 AC 打勾，`RiskGuard.reason` 将 `incomingCall` 置于 `locked` 之前且 `LocalAgentRuntime.checkAfterSnapshot` 在前景/锁屏变化判定前优先拦截全屏来电并返回 `STATUS_BLOCKED_RISK` + 本人处理来电提示；`ActionGuardrailState` 收窄 `isPostTypeUnlabeledTap` 为无标签/图标控件、精简 `isDuplicateSendAttempt` 并支持软键盘收起位移后同发送标签拦截、收紧 `viewId` 正则；拆分 `LocalAgentRuntime`、`ActionGuardrailState` 与 `CallScreenDetector` 降低圈复杂度与单文件行数；补强 `VlmProtocolTest`、`SuperappGuardrailsTest`、`ActionGuardrailStateTest` 与 `SuperappObserverTest`（含 Robolectric `TYPE_SYSTEM` 横幅、父容器可点击封装与推理期来电打断）。全量门禁与 Robolectric 黑盒重验全部通过后重新勾选 AC-001..AC-003。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T19:09:20+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t051_code_f001|important|已修|`LocalAgentRuntime.checkAfterSnapshot` 先于前台/锁屏过期检查执行 `checkRiskPause(after)`，且 `RiskGuard.reason` 优先检测 `incomingCall`，推理期来电切台立即暂停并提示本人处理来电|`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:175-186`; `src/app/src/main/java/com/aifei/agent/agent/risk_guard.kt:23-25`|
|t051_code_f002|minor|已修|`isPostTypeUnlabeledTap` 收窄为 \`target == null||
|t051_code_f003|minor|已修|清理 `isDuplicateSendAttempt` 不可达分支，改为显式发送同标签（无视键盘收起纵坐标位移）或前次边界命中或同坐标半径命中|`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:197-218`|
|t051_code_f004|minor|已修|将 `LocalAgentRuntime.run`、`ActionGuardrailState.recordExecuted` 与 `CallScreenDetector` 拆分为单职责小方法并独立出 `call_screen_detector.kt`，各函数圈复杂度与文件行数均落回健康阈值|`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt`; `src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt`; `src/app/src/main/java/com/aifei/agent/service/call_screen_detector.kt`|
|t051_test_f001|minor|已修|`VlmProtocolTest` 收紧日常模式提示词断言为全部核心规范合取校验|`src/app/src/test/java/com/aifei/agent/agent/VlmProtocolTest.kt:82-86`|
|t051_test_f002|minor|已修|`SuperappGuardrailsTest` 补齐横幅 `Swipe` 运行时拦截断言，`SuperappObserverTest` 新增 Robolectric `TYPE_SYSTEM` 横幅与全屏来电实树贯通测试|`src/app/src/test/java/com/aifei/agent/agent/SuperappGuardrailsTest.kt:140-185`; `src/app/src/test/java/com/aifei/agent/service/SuperappObserverTest.kt:215-285`|

### Round 2 (2026-12-03T19:25:44+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t051_test_f003|minor|遗留|非阻断单测断言灵敏度细化：AC-002 主链路及空节点图标防重发已由 `SuperappGuardrailsTest` 与 `SuperappObserverTest` 显式断言 `"重复"`，位移场景补充 `.reason.contains("重复")` 断言登记为 `p040` 后续补齐|p040|

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 语法检查通过，`pytest tests/unit -q` 467 通过；Android `:app:testDebugUnitTest`（229 通过）、`:testapp:testDebugUnitTest`（19 通过）、`:testapp:processReleaseMainManifest`、`assembleDebug`、`lintDebug` 全部通过；模板契约 393 通过、1 跳过。
- 黑盒：通过 Robolectric + OkHttp 拦截器驱动真实 `LocalAgentController`、`AccessibilityUiObserver`、`TextInputRouter` 与 `PeripheralActuator` 验证来电暂停、自身界面防自噬、未上屏拦截重填与同目标防重发全链路；魅族 20 当前处于锁屏状态（`showing=true`），按 `testing.md` 设备不可用分支执行软件门禁与离线回归单测（`test_e2e_regression.py` 已含于 467 项 Python 单测通过）。
- review：Round 2 独立代码与测试复审均 PASS（`reviewed_scope: 07b34dcb1d91c13c`，代码轴 0 finding，测试轴 0 blocking / 1 minor `t051_test_f003` 登记 `p040`，AC-001..AC-003 全部 `TICK-VALID`）。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 端侧运行时新增无新增权限的来电暂停与横幅禁点、自身界面防自噬、发送前文本未上屏校验与同目标防重发门禁，并在 VLM 请求上下文与日常模式提示词注入画面变化回传及超级应用实战防坑规范；`t051_test_f003`（minor）挂账 `p040`。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: 已将 `t051` 登记至 [`docs/specs/standalone_voice_assistant.md`](../../specs/standalone_voice_assistant.md) `tasks` 清单。
