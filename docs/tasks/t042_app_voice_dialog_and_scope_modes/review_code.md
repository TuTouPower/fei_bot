# Task review t042（reviewer_focus: 代码）

- task：`t042_app_voice_dialog_and_scope_modes`
- spec：`docs/tasks/t042_app_voice_dialog_and_scope_modes/task.md`
- diff_anchor：`424167b76827cd00098e9cd7cf6377866c1c60eb`
- target：`git diff 424167b76827cd00098e9cd7cf6377866c1c60eb`
- round：1
- reviewed_at：2026-12-03T09:59:38+08:00

reviewed_scope: ea793f4b2acd63b4

说明：已基于 `git diff 424167b76827cd00098e9cd7cf6377866c1c60eb`、工作区全部未跟踪新增交付文件（`ble_voice_gatt.kt`、`standalone_voice_runtime.kt`、`voice_dialog_coordinator.kt`、`d006_meizu_offline_tts_tail_guard.md`）及相关调用上下文完成代码轴 7 视角独立审查。独立复验结果：`git diff --check 424167b76827cd00098e9cd7cf6377866c1c60eb` 无输出；`pytest tests/unit/test_ble_gatt_uuid_contract.py tests/unit/test_firmware_wake.py -q`（3 passed）；`:app:testDebugUnitTest` 通过。

## Findings

### t042_code_f001 - `VoiceDialogCoordinator` 将阻塞任务执行与语音识别/取消口令检测串行在同一个单线程执行器上，语音任务执行期间无法语音急停

- 严重度：important
- 锚点：违反 spec 契约区「范围」（生产链路支持语音说出取消/停止口令直接触发硬急停）与 AC-003（执行/续听链路中用户说出取消口令时安全退出并恢复待命）；行为缺陷：语音发起的多步任务（或追问续跑任务）执行期间，用户说出「取消/停止」口令无法触发 `onHardStop()`，必须等到整条任务自然执行结束才会被处理。
- 位置：`src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:70,100-103,176-228,270-272`、`src/app/src/main/java/com/aifei/agent/voice/standalone_voice_runtime.kt:59-69`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:230,236-254,291`
- 问题：`StandaloneVoiceRuntime` 构造 `VoiceDialogCoordinator` 时沿用默认 `executor = defaultWorkerExecutor`（`Executors.newSingleThreadExecutor`，线程名 `aifei-voice-dialog`）。当 BLE 语音流收到 `FLAG_END` 时，`onBleAudioPacket()` 将 `handleCapturedSpeech(capture)` 提交到该单线程执行；`handleCapturedSpeech()` 在第 221 行同步调用 `runGoal(effectiveGoal)`，进而进入 `StandaloneAgentHost.runSpokenGoal()` -> `LocalAgentController.runGoalBlocking(goal)`，在整个多步 VLM 决策与外设执行期间一直阻塞这唯一的工作线程。此时用户再通过唤醒或按键说出「取消」「停止」「急停」等口令，新语音段的 `FLAG_END` 再次 `executor.execute { handleCapturedSpeech(capture) }` 只能排在阻塞中的 `runGoalBlocking()` 后面，ASR 转写与第 207-211 行的 `VoiceCancelKeywords.isCancel(text)` -> `onHardStop()` 在任务结束前根本不会执行，语音急停完全失效。
- 建议：将语音转写/口令判定线程与阻塞任务执行线程分离（例如在 `VoiceDialogCoordinator` 中拆出独立的 `taskExecutor` 运行 `runGoal` 与 `onGoalFinished`，原 `executor` 仅处理短时 ASR 转写与即时取消口令分发），使任务运行中收到的新语音段可立即完成转写并触发 `cancelAll()` + `onHardStop()`。

### t042_code_f002 - `SpeechCoordinator.speak()` 在递增 `generation` 前持锁调用 `engine.stop()` 且 `onError` 未过滤旧代际，连续播报或取消时错误解静音并误报「播报失败」

- 严重度：important
- 锚点：AC-002（开启步骤语音提示或连续播报场景下，播报前后严格维护外设静音与恢复）；行为缺陷：当「执行步骤语音提示」开启且上一步播报尚未结束即抢占播报下一步或终态提示时，外设被错误穿插发出 `'u'` 解除静音；同时每次抢占播报或 `cancel()` 急停都会向状态回调误报「播报失败：播报已取消，请重试」。
- 位置：`src/app/src/main/java/com/aifei/agent/voice/tts_controller.kt:50-76,80-96`、`src/app/src/main/java/com/aifei/agent/voice/voice_bridge.kt:65-70`
- 问题：`OfflineTtsEngine.stop()`（`voice_bridge.kt:65-70`）在调用 `tts.stop()` 后会同步遍历 `callbacks` 并执行 `onError("播报已取消")`。但在 `SpeechCoordinator.speak()`（`tts_controller.kt:50-62`）的 `synchronized(lock)` 块内，第 55 行调用 `engine.stop()` 位于第 58 行 `generation += 1` 之前；`engine.stop()` 同步回调旧句的 `onError` lambda（第 68-71 行）时，重入 `completeImmediately(oldGen, ok = false)` 命中 `active == true && generation == oldGen`，直接将 `active = false`、`muted = false` 并向外设发出 `'u'` 解除静音，随后第 61 行再发 `'m'` 重新静音，破坏连续播报期间的半双工静音连续性。此外，第 70 行无条件调用 `feedback.notify("播报失败：$message，请重试")`，未判断 `completeImmediately` 是否命中当前有效代际，导致任何正常抢占或 `cancel()` 都会对外误报播报失败。
- 建议：在 `speak()` 持锁块内先递增 `generation += 1`（再调用 `engine.stop()`，最好移到锁外避免持锁回调外部引擎），并令 `completeImmediately(expectedGen, ok)` 返回 `Boolean` 表示是否命中有效代际；`onError` 仅在返回 `true` 时才通知 `feedback.notify("播报失败：$message，请重试")`。

### t042_code_f003 - `LocalAgentRuntime` 全部 `blocked_stale` / `blocked_decision` / `blocked_execution` 受阻路径均未通知语音播报，任务受阻时完全静音

- 严重度：important
- 锚点：AC-002（任务完成、受阻、高风险暂停与提问确认在两种设置下均正常离线播报）；spec 契约区「范围」（任务完成、异常受阻、高风险挂起与主动提问不受静音开关影响，始终正常语音反馈）。
- 位置：`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:79,95-102,123-125,132-135,142-143,156-159,166-173,195-210`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:155-161,236-254`
- 问题：`LocalAgentRuntime.run()` 仅在 `STATUS_STOPPED_STUCK`（第 117、177 行）和 `STATUS_MAX_STEPS`（第 183 行）调用了 `feedback.notify(..., FeedbackCategory.ERROR)`；而所有 `STATUS_BLOCKED_GOAL`（第 79 行）、`STATUS_BLOCKED_STALE`（第 101、124、134、172 行：「无可用屏幕帧」「决策帧已过期」「前台或锁屏状态已变化」「执行后无新帧回读」）、`STATUS_BLOCKED_DECISION`（第 143 行：「模型未给出动作」）以及 `STATUS_BLOCKED_EXECUTION`（第 158 行：如外设未连接、文字输入失败或开发测试模式拦截 `AgentAction.Launch` 返回「无法打开目标应用」）均直接 `return RunResult(...)`，未调用 `feedback.notify(..., FeedbackCategory.ERROR)`。上层 `StandaloneAgentHost.startGoal()`（第 159-160 行）仅把 `blockedReason` 写入纯文字 `onStatus(...)`，语音入口 `runSpokenGoal()` 与 `VoiceDialogCoordinator.onGoalFinished()` 对非 `STATUS_ASK_USER` 结果直接静默回到 `IDLE`。脱离屏幕的语音场景下任务受阻完全无离线语音播报，不满足 AC-002。另，`runFastPath()`（第 197、208 行）仍使用单参 `feedback.notify(msg)`，语义上未显式区分 `RISK_PAUSE` / `ERROR` / `FINAL_RESULT`。
- 建议：在 `LocalAgentRuntime.run()` 所有 `STATUS_BLOCKED_*` 返回路径补齐 `feedback.notify("任务受阻：$reason", FeedbackCategory.ERROR)`（并将 `runFastPath()` 显式标注对应 `FeedbackCategory`），确保任务受阻时无论步骤提示开关是否开启都能稳定触发离线语音反馈。

### t042_code_f004 - 续听阶段收到固件 `FLAG_START` 即永久撤掉超时定时器，且 BLE 意外断连或 ASR 异常未重置协调器，导致永久卡死在 `AWAITING_FOLLOW_UP`

- 严重度：important
- 锚点：AC-003（续听超时无语音或异常退出时安全恢复待命）；行为缺陷：提问播报完触发 `'l'` 后，若 BLE 链路意外断开、丢失 `FLAG_END` 或 `AsrClient` 抛出未捕获异常，`VoiceDialogCoordinator` 永久停留在 `AWAITING_FOLLOW_UP` 且保留过期 `pendingFollowUp` 与残帧，重连后用户的新语音命令被误当作旧问题的补充回答拼接执行。
- 位置：`src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:90-96,191-202`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:296-309`、`src/firmware/hid_bridge/voice_session.h:18-33`、`src/app/src/main/java/com/aifei/agent/voice/asr_client.kt:62-66`
- 问题：
    1. 固件在 `VoiceService::applyControls()` 收到 `'l'` 后立即调用 `VoiceSession::triggerFollowUp()`（`voice_session.h:18-33`），**在用户开口前即立刻发出 `AudioFlags::kStart`**。App 侧 `VoiceDialogCoordinator.onBleAudioPacket()`（`voice_dialog_coordinator.kt:93-96`）收到 `FLAG_START` 后立即执行 `cancelFollowUpTimerLocked()` 撤掉 8s 超时保护，且不再设置采音看门狗。
    2. 与此同时，`StandaloneAgentHost.handleLinkTransition()`（`standalone_agent_host.kt:296-309`）处理 `"disconnected"` / `"reconnect_failed"` 时仅更新 `peripheralFlow`，未调用 `voiceRuntime?.cancelAll()`（只有手动 `disconnectPeripheral()` 调用了 `cancelAll()`）。因此一旦外设在 `FLAG_START` 之后意外断连或丢掉 `FLAG_END`，`VoiceDialogCoordinator` 无任何定时器或断连回调兜底，永久卡在 `AWAITING_FOLLOW_UP` 并保留旧 `pendingFollowUp` 与半截音频帧；自动重连后用户重新唤醒下达的新指令会在第 213-214 行被拼接到旧问题上执行。
    3. 此外，`voice_dialog_coordinator.kt:191` 调用 `transcribeWav(...)` 未做异常捕获，而 `AsrClient.transcribe()`（`asr_client.kt:62-66`）中 `Request.Builder().url(...).header(...)` 在 `try` 块之外，若 URL 非法或 `asrApiKey` 含换行等非法 Header 字符抛出 `IllegalArgumentException`，异常将逃逸工作线程并跳过 `resetToIdle()`，同样导致状态永久停留在 `AWAITING_FOLLOW_UP`。
- 建议：
    1. 在 `StandaloneAgentHost.handleLinkTransition()` 遇到 `"disconnected"` / `"reconnect_failed"` 时清理语音会话（注意在 `synchronized(lock)` 外调用 `voiceRuntime?.cancelAll()` 避免锁嵌套）。
    2. `VoiceDialogCoordinator.onBleAudioPacket(FLAG_START)` 处于 `AWAITING_FOLLOW_UP` 时，将原 8s 定时器替换为覆盖固件最长采音时长的看门狗定时器（如 `kFollowUpWaitMs + maxUtteranceMs + 余量`），防止丢 `FLAG_END` 后永久滞留。
    3. 用 `runCatching` 保护 `handleCapturedSpeech()` 的 `transcribeWav(...)` 调用，异常时转为 `AsrResult.Failure` 安全退回 `IDLE`。

### t042_code_f005 - 多轮连续 `ask_user` 追问（第 2–3 轮）丢失前序轮次的用户补充回答上下文

- 严重度：minor
- 锚点：行为缺陷（多轮追问上下文丢失）——`VoiceDialogCoordinator` 显式支持最多 `maxFollowUpTurns = 3` 轮连续追问，但当模型在第 2 轮再次 `ask_user` 时，第 1 轮的用户回答被丢弃。
- 位置：`src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:72-76,118-132,213-227`
- 问题：第 1 轮用户回答后，第 213-217 行将原始目标与问答拼为 `effectiveGoal` 并调用 `runGoal(effectiveGoal)`；但第 226 行将 `baseGoal = followUpContext?.originalGoal ?: text`（即未包含第 1 轮回答的原始目标）传给 `onGoalFinished(baseGoal, result)`。若第 1 轮续跑后模型返回第 2 个 `ask_user` 问题，`PendingFollowUp.originalGoal` 仅保留最初目标而丢失了第 1 轮问答记录；用户回答第 2 个问题时，拼出的 `effectiveGoal` 不含第 1 轮的补充信息。
- 建议：在 `PendingFollowUp` 中区分 `rootGoal`（用于判断同一任务并累加 `turnCount`）与 `accumulatedGoal`（逐轮追加已确认问答），使 2–3 轮任务澄清不丢失前序已答内容。

### t042_code_f006 - `StandaloneVoiceRuntime.shutdown()` 未关闭实例级 `bleControlExecutor`，销毁时泄漏后台线程

- 严重度：minor
- 锚点：行为缺陷（资源泄漏）——每次销毁并重建 `StandaloneVoiceRuntime`（如 `resetForTest()` 或生命周期重建）均会遗留一条存活的 `aifei-voice-ble` 线程。
- 位置：`src/app/src/main/java/com/aifei/agent/voice/standalone_voice_runtime.kt:24-26,77-80`
- 问题：`StandaloneVoiceRuntime` 为每个实例创建独立的 `Executors.newSingleThreadExecutor`（`bleControlExecutor`），但 `shutdown()` 仅执行 `cancelAll()` 和 `ownedTts?.shutdown()`，未调用 `bleControlExecutor.shutdown()` 回收线程池。
- 建议：在 `StandaloneVoiceRuntime.shutdown()` 中于 `cancelAll()` 之后调用 `bleControlExecutor.shutdown()`（有序关闭以便先冲刷已入队的解静音 `'u'` 指令后退出线程）。

## 结论

- 本轮新发现：6 条（critical 0 / important 4 / minor 2）
- 未进表的提示：
    - 文件过大检查：本 task 触及及新建的全部 16 个实现源码文件均未达到 400 行阈值（最大为 `ble_gatt_transport.kt` 393 行、`BleHidDebugReceiver.kt` 382 行、`standalone_agent_host.kt` 377 行、`voice_service.h` 332 行、`voice_dialog_coordinator.kt` 279 行），无文件过大命中。
    - 圈复杂度提示：无新增/改动函数达到 ≥ 15 阈值；`VoiceDialogCoordinator.handleCapturedSpeech()`（近似 CC ≈ 13）与 `VoiceDialogCoordinator.onGoalFinished()`（近似 CC ≈ 11）达到 ≥ 10 提示线，建议在修复 `f001`/`f004` 拆离任务派发与超时看门狗时顺带精简分支。
    - 交付规范提示：`git status --short` 中 6 个新增交付/测试/发现文件（`ble_voice_gatt.kt`、`standalone_voice_runtime.kt`、`voice_dialog_coordinator.kt`、`VoiceDialogCoordinatorTest.kt`、`VoiceScopeSettingsUiTest.kt`、`d006_meizu_offline_tts_tail_guard.md`）仍为未跟踪状态（`??`），派审前未按规范执行 `git add -N` 纳入 `git diff`（本轮已全部直接读取审阅，下一轮派审前请先 `git add -N`）。
    - 其余轻度观察：`StandaloneVoiceRuntime` 每次转写均新建 `AsrClient`（各自创建独立 `OkHttpClient` 连接池与调度器），后续可复用客户端；`BleGattTransport.onDescriptorWrite()` 对 `BleVoiceGatt.AUDIO_UUID` CCCD 写入非 `GATT_SUCCESS` 未记录告警日志；`StandaloneAgentHost.voiceStatusListener` 强引用 `MainActivity` 回调存在潜在 Activity 驻留；固件 `VoiceSession::feed()` 在未开口的 6s 续听等待期内沿用 `t034` 预卷机制持续上送静音 ADPCM 帧（无声超时仍会产生一次完整 WAV 上传 ASR，后续可按需评估是否增加本地静音门槛）。
    - 7 视角覆盖确认：已逐项核查安全（`isLaunchTargetAllowed` 限制非 `aifei://` URI、`Keystore` 加密密钥无明文日志、固件加密写特征校验 `ownerLink`、无障碍禁手势红线）、正确性（`f001`–`f005`）、契约·Breaking（BLE 语音 UUID/标志与 `AudioFramer`/`AgentConfig` 向后兼容）、性能·资源（`f006`、`AsrClient` 复用观察）、架构·可维护性（行数/CC/未跟踪文件）、健壮性·可观测（`f002`/`f003`/`f004`/CCCD 失败日志）与文档·规格一致性（未知契约已由 `d006` 核实无残留 `UNVERIFIED-*`，待修复 `f001`/`f003` 后实现即与 `docs/blueprint/*` 描述完全一致）。
- 总体判断：日常/测试双模式围栏、BLE 同连接语音通道与固件 `'l'` 免唤醒触发的基础架构方向正确，但存在 4 条 `important` 阻断缺陷（语音急停被单线程任务执行阻塞、连续播报抢占误解静音与误报失败、任务受阻路径缺失离线语音播报、`FLAG_START` 撤定时器叠加断连/ASR 异常致续听状态永久卡死），且 AC-002 与 AC-003 实现层打勾不成立，本轮判 FAIL。
- 系统性 follow-up：已有 `p034`（INMP441 接麦声学唤醒与按键录音实测）、`p035`（App 语音往返与外放/通话并发真机补验）与 `p037`（脱离电脑端侧 Agent 全链路真机补验），无需新建重复 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `agent_config.kt:3-24`、`local_agent_store.kt:29,48`、`system_intent.kt:26-29`、`peripheral_actuator.kt:22-57`、`standalone_agent_host.kt:271-282`、`AgentSettingsActivity.kt:116-121,203-218` 及 `BleHidDebugReceiver.kt:248,254`，确认默认处于 `DAILY` 开放常规第三方应用且保留 `RiskGuard` 锁屏/黑屏/密码框/高风险词拦截，切换 `DEV_TEST` 后前台观察与目标拉起均仅放行系统界面与测试靶场，自动化测试入口锁定 `DEV_TEST`。
- AC-002：TICK-VOID，re_verified。步骤默认静音与开关持久化已实现，但 `t042_code_f003` 证实 `LocalAgentRuntime` 全部 `STATUS_BLOCKED_STALE`/`STATUS_BLOCKED_DECISION`/`STATUS_BLOCKED_EXECUTION` 受阻路径均未触发离线语音播报，且 `t042_code_f002` 证实连续播报抢占时 `SpeechCoordinator.speak()` 会在递进代际前触发 `OfflineTtsEngine.stop()` 错误解除外设静音并误报播报失败。
- AC-003：TICK-VOID，re_verified。提问播报 220ms 尾音保护与 `'u'`->`'l'` 下发基础链路已接入，但 `t042_code_f001` 证实语音任务运行中说出取消口令被单线程 `defaultWorkerExecutor` 阻塞无法触发硬急停，且 `t042_code_f004` 证实固件收到 `'l'` 立即发送 `FLAG_START` 撤掉 App 侧超时定时后，遇到 BLE 断连、丢 `FLAG_END` 或 ASR 异常会永久滞留 `AWAITING_FOLLOW_UP` 无法安全恢复待命。
- AC-004：TICK-VALID，trust_prior。[deploy] 项依赖实体 ESP32-S3 单板与魅族 20 真机，代码审阅侧无法离线重跑硬件实测；依赖实施侧真机烧录与 `exec:voice_scope_probe`/`exec:standalone_demo`/`test_testapp.py` 实测记录，以及沿用 `t039` 约定挂账 `p034`/`p035`/`p037` 的 INMP441 接麦声学与真实第三方应用现场补验（注：修复 `t042_code_f001`–`f004` 后须在真机复测修正后的生产语音闭环）。

coverage = 3/4

verdict: FAIL

## Round 2 (2026-12-03T10:15:00+08:00)

- round：2
- reviewed_at：2026-12-03T10:15:00+08:00

reviewed_scope: d869b769287e7fd3

说明：已基于最新 `git diff 424167b76827cd00098e9cd7cf6377866c1c60eb`（全部 30 个变更/新增交付文件均已纳入索引与 diff，无遗漏未跟踪源码）完成第 2 轮代码轴独立复审。独立复验结果：`git diff --check 424167b76827cd00098e9cd7cf6377866c1c60eb` 无输出；`pytest tests/unit/test_ble_gatt_uuid_contract.py tests/unit/test_firmware_wake.py -q`（3 passed）；`./src/gradlew -p src :app:testDebugUnitTest --rerun --console=plain`（BUILD SUCCESSFUL）。

### Findings

#### t042_code_f007 - `LocalAgentRuntime.run()` 在 `actuator.execute()` 失败路径未先判 `stop.isStopped()`，急停中断动作时会误播「任务受阻」并返回 `blocked_execution`

- 严重度：minor
- 锚点：行为缺陷（急停终态与语音文案不准确）——与同文件第 99、177 行取帧路径先判 `stop.isStopped()` 返回 `STATUS_STOPPED` 不一致；当用户在 `AgentAction.Wait` 或手势执行期间触发硬急停，`PeripheralActuator.execute()` 返回 `ExecutionResult(false, "已急停")` 后，运行时仍播报「任务受阻：已急停」并将记录状态写为 `blocked_execution`。
- 位置：`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:164-169`
- 问题：`local_agent_runtime.kt:165-168` 补齐受阻语音反馈时，对 `!result.ok` 直接调用 `feedback.notify("任务受阻：$reason", FeedbackCategory.ERROR)` 并返回 `STATUS_BLOCKED_EXECUTION`，未像第 99 行与第 177 行那样先判断 `if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)`。语音/通知栏硬急停刚调用 `voiceRuntime.cancelAll()` 停止播报，若恰好打断执行中的动作，会紧接着再播报一句「任务受阻：已急停」并记录错误终态（不影响任务实际停止、外设释放与待命恢复）。
- 建议：在 `if (!result.ok)` 分支开头增加 `if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)`，与取帧路径保持一致。

#### t042_code_f008 - `VoiceDialogCoordinator.handleCapturedSpeech()` 跨越阻塞 ASR 网络请求未校验取消代际，并发 `cancelAll()` 无法阻断已发出 ASR 回包后的任务启动

- 严重度：minor
- 锚点：行为缺陷（并发取消竞态）——当 BLE 收到 `FLAG_END` 并正在执行耗时 0.5–3s 的 `transcribeWav(...)` 网络请求期间，若用户点击通知栏/设置页硬急停或 BLE 链路意外断开触发 `cancelAll()`，ASR 返回有效文本后仍会将 `state` 从 `IDLE` 置为 `RUNNING_TASK` 并派发 `runGoal(effectiveGoal)`（而 `StandaloneAgentHost.runSpokenGoal()` 第 255 行会调用 `stop.reset()` 重新启动该被取消的任务）。
- 位置：`src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:185-245`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:255`
- 问题：`handleCapturedSpeech()` 在第 186-190 行捕获 `followUpContext` 时未记录 `followUpToken`（或独立的 `sessionEpoch`），在第 225-232 行校验是否可派发任务时仅检查 `state == VoiceDialogState.RUNNING_TASK`。由于 `cancelAll()` 将 `state` 置回 `IDLE` 并递增 `followUpToken`，在 ASR 阻塞期间发生的 `cancelAll()` 不会被识别，导致已取消的追问回答或语音指令仍被提交至 `taskExecutor` 并重置 `AgentStopHub`；同理 `taskExecutor` 回调 `onGoalFinished()`（第 244 行）未带任务代际，取消后若旧任务收尾慢于新任务入队也可能误把 `state` 清回 `IDLE`。
- 建议：在 `handleCapturedSpeech()` 进入 ASR 前快照当前 `followUpToken`，在 ASR 返回后提交 `taskExecutor` 前及 `onGoalFinished()` 入口核对代际未被 `cancelAll()` 递增，不一致则直接丢弃。

### 结论

- 前轮 finding 复核：
    - `t042_code_f001`（important）：**已消除**。`voice_dialog_coordinator.kt:71-72,111,237-245,289-294` 已将 `asrExecutor`（`aifei-voice-asr`）与 `taskExecutor`（`aifei-voice-task`）拆离，任务阻塞期间收到 `FLAG_END` 取消口令可立即转写并触发 `cancelAll()` + `onHardStop()`。
    - `t042_code_f002`（important）：**已消除**。`tts_controller.kt:48-103,119-131` 已在 `synchronized(lock)` 内先推进 `generation += 1` 再在锁外调用 `engine.stop()`，`completeImmediately()` 返回 `Boolean` 仅在命中当前有效代际时才通知播报失败，抢占与取消均不再误发 `'u'` 或误报失败。
    - `t042_code_f003`（important）：**已消除**。`local_agent_runtime.kt:79-82,104-105,128-129,139-140,149-150,165-168,182-183,207-223` 已在全部 `STATUS_BLOCKED_GOAL`/`STATUS_BLOCKED_STALE`/`STATUS_BLOCKED_DECISION`/`STATUS_BLOCKED_EXECUTION` 及 `runFastPath()` 返回路径补齐 `FeedbackCategory.ERROR`/`RISK_PAUSE`/`FINAL_RESULT` 语音播报通知。
    - `t042_code_f004`（important）：**已消除**。`voice_dialog_coordinator.kt:95-105` 在 `AWAITING_FOLLOW_UP` 收到 `FLAG_START` 时已改挂有界采音看门狗（`DEFAULT_CAPTURE_WATCHDOG_MS = 20_000L`，覆盖固件 `Vad` 最大 15s 录音声窗）；`standalone_agent_host.kt:303-323` 在 `"disconnected"`/`"reconnect_failed"` 时已在锁外调用 `voiceRuntime?.cancelAll()`；`voice_dialog_coordinator.kt:196-197,238-242` 已用 `runCatching` 兜底 ASR 与任务异常并安全退回 `IDLE`。
    - `t042_code_f005`（minor）：**已消除**。`voice_dialog_coordinator.kt:74-78,128-137,220-224,244` 已通过 `PendingFollowUp.accumulatedGoal` 与向 `onGoalFinished(effectiveGoal, result)` 透传累计目标，保留 2–3 轮追问的前序问答上下文。
    - `t042_code_f006`（minor）：**已消除**。`standalone_voice_runtime.kt:77-81` 已在 `shutdown()` 中关闭 `bleControlExecutor`（注：当前调用 `shutdownNow()` 可能丢弃 `cancelAll()` 刚入队的末条 `'u'`，后续如需在生产生命周期调用 `shutdown()` 建议改用有序 `shutdown()`）。
- 本轮新发现：2 条（critical 0 / important 0 / minor 2）
- 未进表的提示：
    - 文件过大检查：本 task 触及及新建的全部 16 个实现源码文件均未达到 400 行阈值（最大为 `ble_gatt_transport.kt` 393 行、`standalone_agent_host.kt` 391 行、`BleHidDebugReceiver.kt` 382 行、`voice_service.h` 332 行、`voice_dialog_coordinator.kt` 301 行），无文件过大命中。
    - 圈复杂度提示：无新增/改动函数达到 ≥ 15 阈值；`VoiceDialogCoordinator.handleCapturedSpeech()`（近似 CC ≈ 13）与 `VoiceDialogCoordinator.onGoalFinished()`（近似 CC ≈ 11）达到 ≥ 10 提示线，可在后续迭代中精简分支。
    - 其余轻度观察：`SpeechCoordinator.speak()`（`tts_controller.kt:65-70`）在锁外调用 `engine.stop()` 与 `prevCallback?.invoke(false)` 后进入 `engine.speak()` 前未复检 `generation`，存在极窄并发窗口；`StandaloneVoiceRuntime` 每次转写仍新建 `AsrClient`（可后续复用 `OkHttpClient`）；`StandaloneVoiceRuntime.shutdown()` 当前仅在测试入口使用，若进入生产生命周期建议由 `shutdownNow()` 改为 `shutdown()` 以冲刷末条 `'u'`。
    - 7 视角覆盖确认：已复扫安全（`isLaunchTargetAllowed`、`Keystore` 加密存储、固件加密写特征与 `ownerLink` 校验、无障碍禁手势）、正确性（Round 1 `f001`–`f006` 均已消除，新增 `f007`/`f008` 为 minor）、契约·Breaking（BLE 语音 UUID/标志与 `AudioFramer`/`AgentConfig` 向后兼容）、性能·资源（`bleControlExecutor` 泄漏已修，16 个文件行数均 < 400）、架构·可维护性（全部新增交付文件已纳入 `git diff`）、健壮性·可观测（`f002`/`f003`/`f004` 修复闭环）与文档·规格一致性（未知契约由 `d006` 核实，blueprint/spec 与实现一致）。
- 总体判断：Round 1 全部 4 条 `important` 与 2 条 `minor` 均已在 diff 中真实消除，本轮仅发现 2 条非阻断 `minor` 边界问题，全部 4 条 AC 实现层打勾成立，本轮判 PASS。
- 系统性 follow-up：已有 `p034`、`p035`、`p037` 承接真机接麦与第三方应用长链路抽查，无需新建重复 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `agent_config.kt:3-24`、`local_agent_store.kt:29,48`、`system_intent.kt:26-29`、`peripheral_actuator.kt:22-57`、`standalone_agent_host.kt:278-288`、`AgentSettingsActivity.kt:116-122,203-219` 及 `BleHidDebugReceiver.kt:248,254`，确认默认 `DAILY` 模式开放常规第三方应用并保留 `RiskGuard` 高风险拦截，切 `DEV_TEST` 后前台观察与目标拉起均锁定系统界面与测试靶场，自动化测试入口强制启用 `DEV_TEST`。
- AC-002：TICK-VALID，re_verified。核查 `local_agent_runtime.kt:79-223`、`voice_dialog_coordinator.kt:39-54`、`tts_controller.kt:48-131` 及 `standalone_agent_host.kt:290-295`，确认步骤进展默认静音且随设置页开关切换，完成、全部受阻路径（`STATUS_BLOCKED_*` / `STATUS_STOPPED_STUCK` / `STATUS_MAX_STEPS`）、高风险暂停与提问确认均走离线中文 TTS，连续抢占与取消时外设静音/恢复严格闭合且无误报错。
- AC-003：TICK-VALID，re_verified。核查 `voice_dialog_coordinator.kt:71-245`、`standalone_voice_runtime.kt:31-69`、`standalone_agent_host.kt:303-323`、`voice_service.h:35-38,225-235` 及 `voice_session.h:15-33,57-60`，确认 `ask_user` 经 220ms 尾音保护后按 FIFO 解除静音并发送 `'l'` 开启 6s 免唤醒续听、多轮回答累计上下文续跑，采音看门狗与断连/ASR 异常兜底可安全退回 `IDLE`，且双执行器解耦保障任务执行期语音取消口令可即时触发硬急停。
- AC-004：TICK-VALID，trust_prior。[deploy] 项依赖实体 ESP32-S3 单板 + INMP441 麦克风与魅族 20 真机，代码审阅侧无法离线执行硬件实测；依赖实施侧真机固件烧录、`exec:voice_scope_probe`/`exec:standalone_demo`/`test_testapp.py` 验收记录及按 `t039` 约定挂账 `p034`/`p035`/`p037` 的接麦声学唤醒与真实第三方应用现场补验。

coverage = 3/4

verdict: PASS
