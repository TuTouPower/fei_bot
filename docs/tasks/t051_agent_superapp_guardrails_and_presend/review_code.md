# Task review t051（reviewer_focus: 代码）

- task：`t051_agent_superapp_guardrails_and_presend`
- spec：`docs/tasks/t051_agent_superapp_guardrails_and_presend/task.md`
- diff_anchor：`6b57bf9e313c6bd07d61481123e563247c744bf1`
- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：1
- reviewed_at：2026-12-03T19:09:20+08:00

reviewed_scope: f0e6f2462c9f224f

## Findings

### t051_code_f001 - VLM 推理期间来电切台被 `blocked_stale` 抢先截断，缺失来电提示与风险暂停

- 严重度：important
- 锚点：违反 AC-001（「任务运行期间若前台出现全屏来电界面，编排器立即暂停、不向执行器下发任何点击或滑动指令，并发出请本人处理来电的反馈提示」）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:167-171`（对照 `189-193`）
- 问题：任务在第三方应用内运行至 `decider.decide`（145 行，等待多模态模型 HTTP 响应通常耗时 1–5 秒）期间，若系统收到来电并切入 `com.android.incallui` / `com.meizu.incallui` 等全屏接听界面（或在锁屏上弹出全屏来电），`after = observer.snapshot()`（167 行）已能观测到 `after.incomingCall == true` 且 `after.foregroundPackage != before.foregroundPackage`（或 `after.locked == true`）。但 168 行的 `if (after.foregroundPackage != before.foregroundPackage || after.locked)` 位于 190 行 `RiskGuard.reason(afterRiskCheck)`（以及 173 行 `askUser`、183 行 `Finish`）之前，导致编排器直接通知 `"任务受阻：前台或锁屏状态已变化"`（`FeedbackCategory.ERROR`）并返回 `STATUS_BLOCKED_STALE`，未进入 `STATUS_BLOCKED_RISK`，也未发出「请本人操作处理来电」的反馈提示（而 111–115 行、234–238 行的取帧失败分支均已优先校验 `RiskGuard.reason`）。
- 建议：在 167 行读取 `after` 后、判断 `foregroundPackage != before.foregroundPackage || locked` 与 `askUser`/`Finish` 之前，优先检测 `after.incomingCall`（或对 `after` 先执行 `RiskGuard.reason` 并通过 `riskPrompt` 通知），确保模型推理窗内到来电时同样立即以 `STATUS_BLOCKED_RISK` 暂停并播报/提示本人处理来电。

### t051_code_f002 - `postTypeIconTap` 囊括紧邻 `Type` 后的全部带文字非发送控件，可能误拦截正常重试点击

- 严重度：minor
- 锚点：行为缺陷——文本输入后先点击不在排除表内的普通带文字按钮（如「选择城市」「添加标签」「表情」），若首次点击仅收起软键盘而需再次点击同一按钮，第二次点击会被误判为重复发送并阻断
- 位置：`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:170-172`（及 `272` 行 `NON_SEND_CONTROLS`）
- 问题：`postTypeIconTap` 的设计目标是捕获无文字纸飞机图标发送按钮在 `Type` 后的同坐标连续点击，但实现写为 `(lastExecutedAction is AgentAction.Type) && !hitsEditable && (matchedTarget == null || !isNonSendControlLabel(matchedTarget.label))`，把所有标签不在 `NON_SEND_CONTROLS`（仅含 11 个固定词）中的带文字按钮也一并记入 `lastSubmittedTarget`，导致下一轮合法重试点击被 `isDuplicateSendAttempt` 当作重复发送拦截。
- 建议：将 `postTypeIconTap` 收窄为无文字标签或图标类控件（例如 `matchedTarget == null || matchedTarget.label.isBlank()`），并将确实需要防重发的明确按钮（如「搜索」）显式归入 `EXPLICIT_SEND_EXACT`。

### t051_code_f003 - `isDuplicateSendAttempt` 存在不可达/冗余分支，发送按钮纵向位移后标签防重发失效

- 严重度：minor
- 锚点：行为缺陷——首次点击带文本发送按钮后若软键盘收起导致同一发送按钮纵坐标下移超过 `TARGET_MATCH_MARGIN`（20），紧邻二次点击同一按钮不会触发防重发拦截
- 位置：`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:228-235`
- 问题：228–232 行在命中相同非空 `label` 后仍校验 `if (prev.bounds == null || prev.bounds.contains(x, y, margin = TARGET_MATCH_MARGIN))`。然而 `recordExecuted`（177–178 行）中非空 `prev.label` 必来自非空 `matchedTarget`（其 `bounds` 必非空），故 `prev.bounds == null` 分支不可达，而 `prev.bounds.contains(...)` 分支与紧随其后的 233–235 行完全重复；这同时使按钮因键盘收起发生纵向位移后无法仅凭显式发送标签拦截重复点击。
- 建议：移除不可达与重复判断；对于 `prev.explicitSendLabel` 为真且新目标 `label` 与 `prev.label` 一致的情形直接拦截，或精简为「显式发送同标签 || 前次边界命中 || 同坐标半径命中」。

### t051_code_f004 - 新增与修改的核心控制函数圈复杂度超过 15，增加分支漏处理风险

- 严重度：minor
- 锚点：圈复杂度标准（CC ≥ 15 且本 task 新建或新增分支/嵌套）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:84-258`（`LocalAgentRuntime.run`）、`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:92-145`（`CallScreenDetector.detectCallBannerRegions`）、`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:154-208`（`ActionGuardrailState.recordExecuted`）
- 问题：`LocalAgentRuntime.run`（本 task 新增护栏结果分支与 `pendingGuardBlock` 状态后 CC 约 40）、新建 `CallScreenDetector.detectCallBannerRegions`（CC 约 29）及新建 `ActionGuardrailState.recordExecuted`（CC 约 17）均超过 CC ≥ 15 阈值；`LocalAgentRuntime.run` 过长的顺序早期返回链亦直接诱发了 `t051_code_f001` 的来电分支被抢先短路。
- 建议：将 `LocalAgentRuntime.run` 的决策后复核与护栏处置抽为独立私有步骤方法，并将 `detectCallBannerRegions` 的悬浮窗筛选/信号判定、`recordExecuted` 的点击归类拆分为单职责辅助方法。

## 结论

- 本轮新发现：4 条（important 1 条，minor 3 条）
- 未进表的提示：
    - 文件过大提示（≥ 400 行 minor 阈值且本 task 净增行数，按规范不进 finding 表）：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt` 当前 516 行（基线 507 行，净增 9 行），建议后续拆分为窗口树读取与输入执行两文件；`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt` 当前 393 行，已逼近 400 行上限；`src/app/src/test/java/com/aifei/agent/agent/SuperappGuardrailsTest.kt` 为 569 行（未达 600 行测试阈值）。
    - 圈复杂度 ≥ 10（< 15）提示（建议后续拆分，不进 finding 表）：`CallScreenDetector.inspectCallSignals`（`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:154-172`，CC ≈ 12）、`AccessibilityUiObserver.readWindowFromRoot`（`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:342-387`，CC ≈ 12）、`ActionGuardrailState.isDuplicateSendAttempt`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:217-237`，CC ≈ 14）、`ActionGuardrailState.verifyTextBeforeSend`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:321-349`，CC ≈ 11）、`NormalizedRect.intersectsSegment`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:18-46`，CC ≈ 11）、`VlmRequestBuilder.build`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:75-131`，CC ≈ 12）。
    - 范围与启发式边角观察：`CallScreenDetector.isIncomingCallScreen`（`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:85-88`）对 `dialer`/`telecom`/`phone` 包仅凭 `"来电"` 子串即判为来电（若用户查看「未接来电」列表会保守暂停）；`ActionGuardrailState.isExplicitSendTarget`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:267, 312`）包含 `"评论"`、`"回复"` 及 `idTail.contains("send")`，在带空搜索框的信息流页点「评论」入口或 `id/sender_*` 控件时可能误触发空框拦截；`textMatches`（355 行）区分大小写。
    - 7 视角扫描确认：已覆盖安全（未新增敏感通话权限、密码框字段掩码、`aifei://` 与包名围栏完好）、正确性（检出 `t051_code_f001`–`003`）、契约与 Breaking（既有接口与 `DEV_TEST` 白名单保持兼容）、性能与资源（零轮询原则保持、无障碍节点均有回收、无新增阻塞 IO）、架构与可维护性（复用 `android_text_sinks.kt` 工具并给出 `t051_code_f004` 与尺寸/复杂度提示）、健壮性与可观测（失败诊断原因及屏幕变化回传完整）、文档与规格一致性（`docs/blueprint/{architecture,domain,testing}.md` 与 `docs/specs/standalone_voice_assistant.md` 同步准确）。
- 总体判断：除 `LocalAgentRuntime.run` 在模型推理期间来电切台会被 `STATUS_BLOCKED_STALE` 抢先截断外，其余来电横幅、自身界面防自噬、发送前校验与提示词升级实现整体严谨；因存在未解决 `important` 缺陷且 AC-001 复验未完全闭合，本轮判 FAIL。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VOID，re_verified。逐行复核 `CallScreenDetector`、`RiskGuard`、`ActionGuardrailState` 与 `LocalAgentRuntime` 后确认自身界面防自噬与前置来电检测已实现，但 `src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:167-171` 在 `decider.decide` 返回后先因 `foregroundPackage` 变化返回 `STATUS_BLOCKED_STALE` 而不检查 `after.incomingCall`，导致推理窗内系统来电无法触发「请本人操作处理来电」提示与风险暂停。
- AC-002：TICK-VALID，re_verified。核查 `ActionGuardrailState.evaluateBeforeExecute` / `verifyTextBeforeSend` / `isDuplicateSendAttempt`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:132-149, 217-255, 321-356`）、`AccessibilityUiObserver`（`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:222-238, 354-380`）及 `PeripheralActuator.handleType`（`src/app/src/main/java/com/aifei/agent/agent/peripheral_actuator.kt:138-147`），确认区分 `isShowingHintText`、核验上屏回执与非空内容（无节点画布凭确定性成功回执放行）及同目标/短窗同坐标防重发已在生产路径真实闭环。
- AC-003：TICK-VALID，re_verified。核查 `VlmRequestBuilder`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:49-111`）与 `AgentPackages.isPackageAllowed`（`src/app/src/main/java/com/aifei/agent/agent/system_intent.kt:34-37`），确认请求上下文回传上一步动作摘要与「上一步动作后画面是否变化」标记及禁止假装成功提示，日常模式提示词完整覆盖开屏关 `×`/跳过、卡片点中部、权限默认拒授与长短滑动区分，且 `DEV_TEST` 白名单与系统提示词无退化。

coverage = 3 / 3

verdict: FAIL

## Round 2 (2026-12-03T19:25:44+08:00)

- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：2
- reviewed_at：2026-12-03T19:25:44+08:00

reviewed_scope: 07b34dcb1d91c13c

### 本轮新发现

无

### 结论

- 前轮 finding 复核：
    - `t051_code_f001`（important）：**已消除**。`LocalAgentRuntime.runSingleStep` 在获取 `after = observer.snapshot()` 后通过 `checkAfterSnapshot`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:136-137, 181-193`）优先执行 `checkRiskPause(after, executed)`，先于 `after.foregroundPackage != before.foregroundPackage || after.locked` 检查，且 `RiskGuard.reason`（`src/app/src/main/java/com/aifei/agent/agent/risk_guard.kt:22-30`）将 `incomingCall` 置于最高优先级并通过 `riskPrompt`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:362-366`）发出「检测到全屏来电界面，已暂停，请本人操作处理来电」，不再被 `STATUS_BLOCKED_STALE` 抢先截断。
    - `t051_code_f002`（minor）：**已消除**。`ActionGuardrailState.recordTapExecuted` 将 `postTypeIconTap` 收窄为 `isPostTypeUnlabeledTap(matchedTarget, hitsEditable)`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:184, 214-217`），仅对 `target == null || target.label.isBlank()` 的无文字/图标控件触发紧跟 `Type` 后的同坐标防重入保护，移除了不完备的 `NON_SEND_CONTROLS` 排除表并将 `"搜索"` 归入 `CONFIRM_EXACT`（271 行），不再误拦截普通带文字按钮的正常重试点击。
    - `t051_code_f003`（minor）：**已消除**。`ActionGuardrailState.isDuplicateSendAttempt`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:219-240`）将显式发送同标签判定拆为 `isSameExplicitSendLabel` 并独立于 `prev.bounds.contains` 与 `SAME_COORDINATE_RADIUS` 判断，消除了不可达的 `prev.bounds == null` 分支及重复边界检查，软键盘收起导致发送按钮纵坐标下移后仍可凭同一显式发送标签准确拦截重复点击。
    - `t051_code_f004`（minor）：**已消除**。`LocalAgentRuntime.run`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:100-318`）已拆分为 `runSingleStep`、`checkDecisionValidity`、`checkAfterSnapshot`、`resolveExecutableAction`、`resolveTerminalAction`、`evaluateGuardrails`、`executeAndReadback`、`finishLoopExhausted` 与 `buildObservation`（最大函数 CC ≈ 10）；`CallScreenDetector` 已从 `accessibility_ui_observer.kt` 独立拆出至 `src/app/src/main/java/com/aifei/agent/service/call_screen_detector.kt`（197 行），`detectCallBannerRegions` 拆分为 `extractBannerRegion`、`isCandidateOverlayWindow`、`filterTopBannerNodes`、`matchesCallBanner` 与 `resolveBannerRect`（最大函数 CC ≈ 11）；`ActionGuardrailState.recordExecuted` 与 `NormalizedRect.intersectsSegment`、`verifyTextBeforeSend` 亦完成单职责拆分（最大函数 CC ≈ 10）。当前变更范围内不存在 CC ≥ 15 的函数。
- 本轮新发现：0 条
- 未进表的提示：
    - 文件过大提示（≥ 400 行 minor 阈值且本 task 净增行数，按规范不进 finding 表）：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt` 当前 516 行（基线 507 行，净增 9 行），建议后续拆分为窗口树读取与输入执行两文件；`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt` 当前 399 行（逼近 400 行阈值）；`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt` 已由 393 行精简至 251 行（拆出 `call_screen_detector.kt` 197 行）。
    - 圈复杂度 ≥ 10（< 15）提示（建议后续保持拆分，不进 finding 表）：`buildUiSnapshot`（`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:57-104`，CC ≈ 13）、`summarizeWindowElements`（`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:106-127`，CC ≈ 11）、`CallScreenDetector.isIncomingCallScreen`（`src/app/src/main/java/com/aifei/agent/service/call_screen_detector.kt:45-58`，CC ≈ 11）、`CallScreenDetector.matchesCallBanner`（`src/app/src/main/java/com/aifei/agent/service/call_screen_detector.kt:112-122`，CC ≈ 10）、`CallScreenDetector.inspectCallSignals`（`src/app/src/main/java/com/aifei/agent/service/call_screen_detector.kt:153-167`，CC ≈ 10）、`LocalAgentRuntime.runSingleStep`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:120-148`，CC ≈ 10）、`ActionGuardrailState.isDuplicateSendAttempt`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:219-233`，CC ≈ 10）、`VlmRequestBuilder.build`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:75-131`，CC ≈ 10）。
    - 范围与启发式边角观察：`CallScreenDetector.isIncomingCallScreen` 已将拨号包信号收紧为 `DIALER_ACTIVE_CUES`（`src/app/src/main/java/com/aifei/agent/service/call_screen_detector.kt:43, 51-56`），消除了未接来电列表误判；`CallScreenDetector.matchesCallBanner`（115–121 行）对 `com.android.systemui` 顶部半屏内单含 `"拒绝"` 词的悬浮通知仍会保守标为禁点区域（不影响底层应用）；`ActionGuardrailState.isConfirmTarget` / `isExplicitSendTarget`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:270-271, 303-314`）包含 `"评论"`、`"回复"` 与 `send` viewId 正则；`textMatches`（346–351 行）已改为大小写不敏感匹配。
    - 7 视角扫描确认：已重新核对安全（未新增敏感通话权限、`AndroidManifest.xml` 无变更、密码框字段掩码与包名/深链围栏完好）、正确性（Round 1 `f001`–`f003` 已闭环且拆分重构未引入逻辑分叉）、契约与 Breaking（既有公开签名与 `DEV_TEST` 白名单不退化）、性能与资源（零轮询保持、无障碍节点均有回收、无新增阻塞 IO）、架构与可维护性（Round 1 `f004` 与文件拆解落地）、健壮性与可观测（失败诊断原因及屏幕变化回传完整）、文档与规格一致性（`docs/blueprint/{architecture,domain,testing}.md` 与 `docs/specs/standalone_voice_assistant.md` 同步一致）。
- 总体判断：Round 1 全部 4 条 finding（含 1 条 important 与 3 条 minor）均已按 diff 真实修复，重构拆分未引入新回归，AC-001..AC-003 在实现层全部闭合，本轮判 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `CallScreenDetector`（`src/app/src/main/java/com/aifei/agent/service/call_screen_detector.kt:45-122`）、`RiskGuard.reason`（`src/app/src/main/java/com/aifei/agent/agent/risk_guard.kt:22-30`）、`LocalAgentRuntime.checkAfterSnapshot` / `checkRiskPause`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:122, 136-137, 181-193, 320-329, 362-366`）与 `ActionGuardrailState.evaluateBeforeExecute`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:109-122, 273-284`），确认全屏来电前置与模型推理期切台均优先暂停并提示本人处理来电、来电悬浮横幅禁点禁划，且前台为 `com.aifei.agent` 时点击/输入动作在执行前被拦截。
- AC-002：TICK-VALID，re_verified。核查 `AccessibilityUiObserver.extractObservedNode`（`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:216-238`）、`PeripheralActuator.handleType`（`src/app/src/main/java/com/aifei/agent/agent/peripheral_actuator.kt:138-147`）与 `ActionGuardrailState`（`src/app/src/main/java/com/aifei/agent/agent/action_guardrails.kt:129-254, 316-351`），确认排除 `isShowingHintText` 占位语、核验上屏回执与非空输入（无节点画布凭确定性成功回执放行）、返回未上屏诊断原因，以及同标签位移发送按钮与紧邻无文字图标短窗同坐标点击均被拦截防重发。
- AC-003：TICK-VALID，re_verified。核查 `LocalAgentRuntime.buildObservation`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:268-318`）、`VlmRequestBuilder.systemPrompt` / `build`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:49-131`）与 `AgentPackages.isPackageAllowed` / `isLaunchTargetAllowed`（`src/app/src/main/java/com/aifei/agent/agent/system_intent.kt:34-37`、`src/app/src/main/java/com/aifei/agent/agent/peripheral_actuator.kt:25-38`），确认上下文回传上一步动作摘要与「画面是否变化」标记及禁止假装成功提示，日常模式提示词完整注入开屏关 `×`/跳过、列表卡片点中部、权限默认拒授与长短滑动区分规则，且 `DEV_TEST` 白名单无退化。

coverage = 3 / 3

verdict: PASS
