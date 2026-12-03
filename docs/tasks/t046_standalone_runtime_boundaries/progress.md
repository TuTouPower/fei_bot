---
tid: "t046"
slug: "standalone_runtime_boundaries"
title: "统一 Android 决策、语音和急停生命周期"
status: "done"
branch: "t046_standalone_runtime_boundaries"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "7d8b1437573e94e616a9e0026eb356b31fa81c4b"
spec_source_sha: "fe71c6b6ece1204242c4262b8f62eda3c879f7a6"
depends_on: "t045"
conflicts_with: ""
note: "来源全仓开发铁律审阅，问题 1,4,6,8–10,13,16,19–21,41–44,47–50,52,53,57,58,72,80"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 对应审阅编号 1,4,6,8–10,13,16,19–21,41–44,47–50,52,53,57,58,72,80。
- `VlmRequestBuilder.systemPrompt(scopeMode)` 按 `DAILY`/`DEV_TEST` 切换系统提示；`CaptureShotResult.Success` 与 `AgentFrame` 携带真实截图宽高，`VlmClient` 传递真实几何并拒绝 0 尺寸；`LocalAgentRuntime` 在保留模型风险直停的同时拒绝缺少或错配 `frame_seq` 的决策。
- `StandaloneAgentHost.runManagedGoal` 统一手动与语音任务的初始化、配置校验、任务互斥、急停复位与外设自动建连边界；`HardStopController` 以单一锁保护注册/触发原子边界；`AsrClient`、`VoiceDialogCoordinator` 与 `AgentStopHub` 统一取消在途 VLM 与 ASR HTTP 请求。
- `OfflineTtsEngine` 通过 `TtsLanguagePolicy.selectOfflineChineseVoice` 显式筛选已安装且不依赖网络的离线中文 `Voice`；`MuteControl.setMuted` 改为同步返回确认结果，`SpeechCoordinator` 等待外设静音确认后才启动 TTS，完成或取消先解除静音再执行后续续听回调。
- 移除无入口 `VoiceBridge`、`VoiceSession`、`LocalAgentRuntime.stopAndRelease`、`LocalAgentController` 冗余方法、`AgentConfig.asrEndpoint` 以及定位器未接线回调 `visualFallback`/`softKeyboardFallback`；`AsrConfig.endpoint` 复用 `AgentConfig.endpoint`；`StandaloneAgentHost` 与 `StandaloneVoiceRuntime` 分别复用单一 `OkHttpClient`。
- 旧测试 `LocalAgentRuntimeTest.hard stop releases hid keys within one second` 因 `stopAndRelease` 入口已整体移除而整体删除，并新增覆盖真实 `AgentStopHub.hardStop()` 编排的测试；其余旧测试断言保持不变，仅补全协议要求的新增 `frameSeq` 与签名参数。同步更新 `docs/blueprint/architecture.md` 与 `docs/blueprint/domain.md`。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T14:32:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t046_code_f001|important|已修|分离非阻塞急停取消（`releaseMuteAsync` + `triggerStopOnly`）与外设释放（`releaseHidOnly`），通知栏与 UI 急停不再阻塞主线程且只触发一次监听器|`hard_stop.kt`, `sharing_notification.kt`, `tts_controller.kt`, `standalone_voice_runtime.kt`|
|t046_code_f002|important|已修|`SpeechCoordinator` 增加独立 `muteLock` 串行化全部静音状态与外设写入，配合 `unmutePending` 双重检查消除过时解静音与孤儿静音泄漏|`tts_controller.kt`|
|t046_code_f003|minor|已修|`runManagedGoal` 经 `reportTerminalOnStatus` 单次汇报校验/占用/异常与终态，`startGoal` 不再重复覆盖状态消息|`standalone_agent_host.kt`|
|t046_code_f004|minor|已修|`runManagedGoal` 在外设建连返回后复核 `stop.isStopped()`，已急停则直接返回 `STATUS_STOPPED` 不进入执行器|`standalone_agent_host.kt`|
|t046_test_f001|important|已修|新增 `VlmClientTest` 真实在途 HTTP 请求并发 `HardStopController.trigger()` 取消测试，断言 `call.isCanceled()` 与错误返回|`VlmClientTest.kt`|
|t046_test_f002|important|已修|恢复旧测试 `cancelAll during blocking ASR discards stale transcript and never starts runGoal` 原始过期 `Success` 丢弃语义，另增独立测试断言 `asrStop` 立即触发|`VoiceDialogCoordinatorTest.kt`|
|t046_test_f003|minor|已修|补齐 `OnDemandCaptureTest` 非默认宽高透传、`SpeechCoordinatorTest` 阻塞静音期取消释放孤儿静音及 `StandaloneRuntimeWiringTest` 急停非阻塞与建连期急停测试|`OnDemandCaptureTest.kt`, `SpeechCoordinatorTest.kt`, `StandaloneRuntimeWiringTest.kt`|

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 456 通过；Android `:app:testDebugUnitTest`（211 通过）、`:testapp:testDebugUnitTest`（19 通过）、`:testapp:processReleaseMainManifest`、`assembleDebug`、`lintDebug` 全部通过；模板契约 393 通过、1 跳过。
- 黑盒：通过 Robolectric 驱动真实 `StandaloneAgentHost`、`StandaloneVoiceRuntime`、`HardStopReceiver`、`VoiceScopeSettingsUiTest` 与 `OkHttpClient` 拦截器验证全链路；真机设备处于锁屏状态，按 `testing.md` 设备不可用分支执行软件门禁与离线回归单测（`test_e2e_regression.py` 已含于 456 项 Python 单测通过）。
- review：Round 2 独立代码与测试复审均 PASS，4 项 AC 全部 `TICK-VALID`，Round 1 全部 7 条 finding 已消除，scope `73cd1072d70935fa`。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 统一 Android 端侧决策提示/帧几何/帧序号边界、手动与语音任务会话门禁、VLM/ASR 急停取消与客户端复用、离线中文语音与同步静音确认，清理无入口实现并同步更新架构与领域文档。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本项实现既有长期规格，用户要求原文件逐字保留。
