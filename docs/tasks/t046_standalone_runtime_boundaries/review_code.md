# Task review t046（reviewer_focus: 代码）

- task：`t046_standalone_runtime_boundaries`
- spec：`docs/tasks/t046_standalone_runtime_boundaries/task.md`
- diff_anchor：`7d8b1437573e94e616a9e0026eb356b31fa81c4b`
- target：`git diff 7d8b1437573e94e616a9e0026eb356b31fa81c4b`
- round：1
- reviewed_at：2026-12-03T14:30:00+08:00

reviewed_scope: f4113b994436be52

## Findings

### t046_code_f001 - 急停主线程链路同步等待 BLE 解除静音，阻塞 UI 并拖延 HID 释放

- 严重度：important
- 锚点：AC-001；行为缺陷——TTS 播报中触发通知栏或界面急停时，主线程在 `hid.releaseAll()` 之前同步阻塞等待 BLE GATT 解除静音确认最长 3 秒，违反 1 秒内释放 HID 的急停边界并有主线程卡顿/ANR 风险
- 位置：`src/app/src/main/java/com/aifei/agent/agent/hard_stop.kt:79-89`、`src/app/src/main/java/com/aifei/agent/service/sharing_notification.kt:95-109`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:65-67,157-160`、`src/app/src/main/java/com/aifei/agent/voice/tts_controller.kt:134-155`、`src/app/src/main/java/com/aifei/agent/voice/standalone_voice_runtime.kt:43-58,99`
- 问题：本 task 将 `StandaloneVoiceRuntime.voiceControl.setMuted()` 改为通过 `bleControlExecutor.submit { writeVoiceControl(cmd) }.get(3_000L, TimeUnit.MILLISECONDS)` 同步阻塞等待外设写入确认，同时让 `AgentStopHub.triggerStopOnly()` 同步执行 `onStopListener`（即 `voiceRuntime?.cancelAll()` → `speech.cancel()` → `mute.setMuted(false)`）。结果：(1) `HardStopReceiver.onReceive` 与 `StopSharingReceiver.onReceive` 在 Android 主线程先调用 `AgentStopHub.triggerStopOnly()`，在 TTS 处于静音播报态且外设 BLE 忙/断连时，主线程最多被阻塞 3 秒后才进入 `runStopOffMainThread { AgentStopHub.hardStop() }` 释放 HID，且随后 `hardStop()` 还会再次调用 `triggerStopOnly()`；(2) `MainActivity`（`MainActivity.kt:105,130`）与 `AgentSettingsActivity`（`AgentSettingsActivity.kt:264,319`）在主线程点击按钮调用 `StandaloneAgentHost.hardStop()` 时，同样在 `hid.releaseAll()` 之前同步阻塞主线程等待 `mute.setMuted(false)`，而 `StandaloneAgentHost.releasePeripheral()` 原本专门为避免阻塞主线程做了 `emergencyExecutor` 切线程。
- 建议：拆分急停的「即时非阻塞取消」（触发 `HardStopController`、取消在途 ASR、停止 TTS 引擎与状态复位）与「外设 BLE 释放」（`hid.releaseAll()` 与解除静音）；确保 `triggerStopOnly()` 及主线程急停入口绝不阻塞等待 BLE GATT 写确认，且优先/并发执行 `hid.releaseAll()`，同时避免通知栏广播接收器重复触发 `onStopListener`。

### t046_code_f002 - SpeechCoordinator 释放锁后执行静音/解静音存在竞态，可导致播报中误解静音或静音状态泄漏

- 严重度：important
- 锚点：AC-003；行为缺陷——并发 `speak()` 与 `cancel()`/`completeImmediately()` 或连续打断 `speak()` 时，可出现旧播报的 `'u'` 晚于新播报的 `'m'` 到达外设导致播报中误解静音，或在后发 `speak()` 静音确认失败后残留 `active=false, muted=true` 导致外设持续静音
- 位置：`src/app/src/main/java/com/aifei/agent/voice/tts_controller.kt:74-110,134-155,171-188`
- 问题：
    1. `cancel()`（137-153 行）与 `completeImmediately()`（174-185 行）在 `synchronized(lock)` 内将 `active = false`、`muted = false` 并释放锁后，才在锁外调用 `mute.setMuted(false)`；`orphanMuteToRelease` 分支（98-100 行）同样在锁外调用 `mute.setMuted(false)`。若线程 A 释放 `lock` 后尚未提交 `mute.setMuted(false)`，线程 B 调用 `speak()` 会看到 `muted == false` 并先提交 `mute.setMuted(true)`、置 `muted = true` 后启动 `engine.speak()`，随后线程 A 才执行 `mute.setMuted(false)`，在 `bleControlExecutor` FIFO 队列中形成 `['m', 'u']`，使外设在播报期间被解除静音而本地仍记录 `muted == true`。
    2. 在 `speak()` 的静音确认回写块（80-96 行）：若线程 A（gen=1）与打断它的线程 B（gen=2）同时因 `muted == false` 发起 `mute.setMuted(true)`，线程 A 先返回 `true` 时看到 `!stillCurrent && active` 会执行第 85 行把 `muted = true`；若随后线程 B 的 `mute.setMuted(true)` 返回 `false`，第 90-93 行仅置 `active = false` 而未检测并释放已被置为 `true` 的 `muted`，造成 `active = false` 且 `muted = true` 泄漏（此后 `cancel()` 因第 138 行 `if (!active) return` 也无法释放）。
- 建议：使用专用串行锁（例如独立于 `lock` 的 `muteLock`，或由单一串行状态协调逻辑统一驱动 `'m'`/`'u'`）串行化外设静音状态读写，确保不会在已有更新的活跃播报持静音时下发过期的 `mute.setMuted(false)`；并在 `speak()` 静音确认失败分支检查当前 `muted` 状态，若此前已被并发成功调用置为 `true` 且当前无活跃播报则立即释放。

### t046_code_f003 - 手动入口 `startGoal` 在校验失败、忙冲突或异常时重复触发并覆盖 `onStatus`

- 严重度：minor
- 锚点：行为缺陷——配置无效、并发忙冲突或任务抛异常时，`startGoal` 回调两次 `onStatus`，第二次以 `"任务中止（blocked_execution）：..."` 覆盖 `runManagedGoal` 已发出的清晰提示
- 位置：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:140-154,251-270`
- 问题：`runManagedGoal` 在配置校验失败（252 行）、`taskRunning` 占用冲突（257 行）以及 `catch (e: Exception)`（269 行）均已调用 `onStatus(...)` 并返回 `STATUS_BLOCKED_EXECUTION` 且填充 `blockedReason`；`startGoal` 随后又无条件执行 148-153 行的 `when`，再次调用 `onStatus("任务中止（${result.status}）：${result.blockedReason}")`，导致界面收到重复回调且覆盖原始文案（如 `"任务异常：..."` 被覆盖）。
- 建议：将状态文案汇总收口到单一位置（例如 `runManagedGoal` 统一负责前置错误与异常状态通知，或返回明确区分已通知与未通知的结果，避免 `startGoal` 二次覆写）。

### t046_code_f004 - `runManagedGoal` 在外设建连完成后未复核急停状态即进入任务执行

- 严重度：minor
- 锚点：行为缺陷——手动或语音任务在 `connectIfNeeded` 建连期间触发急停后，仍会调用 `runner` 输出 `"执行中：$goal"` 并写入一条 `stopped` 历史记录
- 位置：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:260-265`
- 问题：`runManagedGoal` 在第 260 行重置 `stop` 后，若外设未连接会阻塞执行 `connectIfNeeded(appContext, config.hidToken)`（BLE 扫描/建连可能持续数秒）。建连期间用户若触发 `hardStop()`，建连返回后代码未检查 `stop.isStopped()` 即直接调用 `runner(...)`，触发 `executeConfiguredGoal` 的 `onStatus("执行中：$goal")` 并创建 `LocalAgentController` 落盘 `TaskRecord`。
- 建议：在 `connectIfNeeded` 之后、`runner(...)` 之前增加 `if (stop.isStopped()) return RunResult(LocalAgentRuntime.STATUS_STOPPED, 0)`。

## 结论

- 本轮新发现：4 条（important 2 条，minor 2 条）
- 未进表的提示：
    - 文件过大（物理行数）：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt` 当前 413 行（达实现源码 400 行建议拆分阈值，且本 task 净增 24 行），建议后续拆分外设连接管理与任务调度职责；`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt` 为 501 行，但本 task 净减 11 行未继续堆大。
    - 圈复杂度：`SpeechCoordinator.speak`（`src/app/src/main/java/com/aifei/agent/voice/tts_controller.kt:40-132`）新增静音确认状态合并分支后近似 CC ≈ 18（已关联 `t046_code_f002` 状态竞态缺陷，建议同步简化）；`LocalAgentRuntime.run`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:80-201`）与 `VoiceDialogCoordinator.handleCapturedSpeech`（`src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:189-265`）CC ≥ 10，建议后续按阶段拆解。
    - 7 视角审视均已扫过：安全（无凭据泄露/注入/风险护栏绕过）、契约与清理（25 项基线条目中的无用入口/重复端点/HTTP 客户端复用/文档同步均已到位，零残留死引用）、正确性与健壮性问题已记录于 Findings。
- 总体判断：存在 2 条未解决的 important 级阻塞缺陷（急停主线程阻塞 BLE 解除静音并拖延 HID 释放、以及 `SpeechCoordinator` 静音状态并发竞态），判定 FAIL。
- 系统性 follow-up：无（其余全仓开发铁律条目已在 `t047`、`t048`、`t049` 跟踪）

### AC 复验方式

- AC-001：TICK-VOID，re_verified。`StandaloneAgentHost.runManagedGoal`、`HardStopController` 原子注册/触发及 VLM/ASR 取消均已实现，但 `AgentStopHub.triggerStopOnly()` 在通知栏与界面主线程急停路径同步调用阻塞式 `mute.setMuted(false)`（最长 3s），阻塞主线程并拖延 `hid.releaseAll()`（见 `t046_code_f001`）。
- AC-002：TICK-VALID，re_verified。`AiFeiAccessibilityService` 与 `OnDemandFrameSource` 透传真实 `screenWidth`/`screenHeight`，`VlmClient` 拒绝非法几何，`VlmRequestBuilder.systemPrompt` 按 `DAILY`/`DEV_TEST` 切换，且 `LocalAgentRuntime` 在执行前阻断无序号或错序号的非风险决策。
- AC-003：TICK-VOID，re_verified。`OfflineTtsEngine` 与 `TtsLanguagePolicy` 已明确筛选已安装的离线中文 `Voice`，`SpeechCoordinator` 也在播报前等待静音确认，但锁外解除静音与并发静音确认回写存在竞态，可导致播报中误解静音或静音状态泄漏（见 `t046_code_f002`）。
- AC-004：TICK-VALID，re_verified。已清理 `VoiceBridge`、`VoiceSession`、`visualFallback`、`softKeyboardFallback`、`LocalAgentController` 冗余方法、`LocalAgentRuntime.stopAndRelease` 与 `AgentConfig.asrEndpoint`，`AsrConfig` 复用 `AgentConfig.endpoint`，VLM 与 ASR 各自复用共享 `OkHttpClient`，`docs/blueprint/architecture.md` 与 `docs/blueprint/domain.md` 与生产入口一致。

coverage = 4 / 4

verdict: FAIL

## Round 2 (2026-12-03T14:38:00+08:00)

- diff_anchor：`7d8b1437573e94e616a9e0026eb356b31fa81c4b`
- target：`git diff 7d8b1437573e94e616a9e0026eb356b31fa81c4b`
- round：2
- reviewed_at：2026-12-03T14:38:00+08:00

reviewed_scope: 73cd1072d70935fa

### Findings

无本轮新发现。

### 结论

- 前轮 finding 复核：
    - `t046_code_f001`：**已消除**。`MuteControl.releaseMuteAsync()`（`src/app/src/main/java/com/aifei/agent/voice/tts_controller.kt:15-17`）与 `StandaloneVoiceRuntime` 的异步入队实现（`src/app/src/main/java/com/aifei/agent/voice/standalone_voice_runtime.kt:48-56`）配合 `SpeechCoordinator.cancel()` 使用非阻塞 `drainPendingUnmute(async = true)`（`tts_controller.kt:168,227-236`），使 `AgentStopHub.triggerStopOnly()` 不再在主线程阻塞等待 BLE 解除静音；`AgentStopHub.releaseHidOnly()`（`src/app/src/main/java/com/aifei/agent/agent/hard_stop.kt:85-87`）使 `StopSharingReceiver` 与 `HardStopReceiver`（`src/app/src/main/java/com/aifei/agent/service/sharing_notification.kt:95-109`）在后台仅执行 HID 释放，不再重复调用 `onStopListener` 或拖延 `hid.releaseAll()`。
    - `t046_code_f002`：**已消除**。`SpeechCoordinator` 引入独立 `muteLock: ReentrantLock`（严格遵守 `muteLock -> lock` 加锁序，无死锁），在持 `muteLock` 期间完成 `muted` 状态读取、外设 `'m'`/`'u'` 写入与状态更新（`src/app/src/main/java/com/aifei/agent/voice/tts_controller.kt:84-122,197-236`），并通过 `unmutePending` + `while` 排空循环确保并发 `cancel()` / `completeImmediately()` 不会把过期 `'u'` 发在新播报 `'m'` 之后，且静音失败或被取代后空闲必释放，不会泄漏 `muted = true`。
    - `t046_code_f003`：**已消除**。`StandaloneAgentHost.startGoal`（`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:133-150`）改为透传 `reportTerminalOnStatus = true` 由 `runManagedGoal`（245-282 行）单一收口汇报前置校验失败、忙冲突、异常与终态文案，不再重复触发或覆盖 `onStatus`。
    - `t046_code_f004`：**已消除**。`StandaloneAgentHost.runManagedGoal` 在 `connectIfNeeded` 之后、`runner` 之前增加 `if (stop.isStopped())` 复核（`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:261-264`），建连期间急停不再进入 `runner` 或写任务历史。
- 本轮新发现：0 条
- 未进表的提示：
    - 文件过大（物理行数）：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt` 当前 422 行（超 400 行建议拆分阈值且净增），建议后续拆分外设会话管理与任务调度；`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt` 为 501 行但净减 11 行。
    - 圈复杂度：`SpeechCoordinator.speak`（`src/app/src/main/java/com/aifei/agent/voice/tts_controller.kt:48-152`）近似 CC ≈ 17，`LocalAgentRuntime.run` 与 `VoiceDialogCoordinator.handleCapturedSpeech` CC ≥ 10，均未发现状态或行为缺陷，后续可按阶段抽取辅助方法降低分支嵌套。
    - 7 视角复扫（安全、正确性、契约/Breaking、性能/资源、架构/可维护性、健壮性/可观测、文档/规格一致性）未发现新增问题。
- 总体判断：Round 1 全部 4 条 finding（含 2 条 important 与 2 条 minor）已在代码中完整修复，未引入新缺陷，全部 4 条 AC 实现层复验有效，判定 PASS。
- 系统性 follow-up：无（其余基线审阅条目已由 `t047`、`t048`、`t049` 跟踪）

### AC 复验方式

- AC-001：TICK-VALID，re_verified。手动 `startGoal` 与语音 `runSpokenGoal` 共用 `StandaloneAgentHost.runManagedGoal` 会话门禁与建连后急停复核，`HardStopController` 原子化注册/触发，急停经 `AgentStopHub` 取消在途 VLM 与 ASR 请求且主线程不阻塞于 BLE 解静音、不拖延 HID 释放。
- AC-002：TICK-VALID，re_verified。`AiFeiAccessibilityService` 与 `OnDemandFrameSource` 透传真实 `screenWidth`/`screenHeight`，`VlmClient` 拒绝非法几何，`VlmRequestBuilder.systemPrompt` 按 `DAILY`/`DEV_TEST` 切换，且 `LocalAgentRuntime` 在执行前阻断无序号及错序号的非风险决策。
- AC-003：TICK-VALID，re_verified。`OfflineTtsEngine` 与 `TtsLanguagePolicy` 显式筛选并设置已安装的离线中文 `Voice`，`SpeechCoordinator` 在 `muteLock` 串行边界下确认外设静音后才开播，完成或取消后无竞态地释放静音并保持 `'m'` → 播报/尾音窗 → `'u'` → `'l'` 续听顺序。
- AC-004：TICK-VALID，re_verified。仅保留实际使用的输入与任务入口，VLM 与 ASR 分别在 `StandaloneAgentHost`/`LocalAgentController` 与 `StandaloneVoiceRuntime` 间复用共享 `OkHttpClient`，`docs/blueprint/architecture.md` 与 `docs/blueprint/domain.md` 与生产入口一致。

coverage = 4 / 4

verdict: PASS
