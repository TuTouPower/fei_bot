# Task review t046（reviewer_focus: 测试）

- task：`t046_standalone_runtime_boundaries`
- spec：`docs/tasks/t046_standalone_runtime_boundaries/task.md`
- diff_anchor：`7d8b1437573e94e616a9e0026eb356b31fa81c4b`
- target：`git diff 7d8b1437573e94e616a9e0026eb356b31fa81c4b`
- round：1
- reviewed_at：2026-12-03T14:30:45+08:00

reviewed_scope: f4113b994436be52

## Findings

### t046_test_f001 - AC-001 缺少 VLM 在途请求急停取消的真实行为测试

- 严重度：important
- 锚点：AC-001（“手动与语音入口共用任务会话门禁及急停机制，VLM 与 ASR 在急停时取消在途请求”）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/VlmClientTest.kt:48-66`（对照 `src/app/src/main/java/com/aifei/agent/agent/vlm_client.kt:35-47` 与 `src/app/src/test/java/com/aifei/agent/voice/AsrClientTest.kt:85-117`）
- 问题：AC-001 明确要求 VLM 与 ASR 在急停时取消在途请求。ASR 侧已在 `AsrClientTest.kt:85-117` 及 `StandaloneRuntimeWiringTest.kt:457-579` 中阻塞真实 OkHttp 请求并在途中触发急停验证 `call.isCanceled()` 为 `true`；但 VLM 侧全仓测试从未在 `VlmClient.decide()` 在途期间触发 `HardStopController.trigger()` 或 `HardStopReceiver`。唯一涉及 `stop` 参数的既有测试 `VlmClientTest.kt:48-66`（`sends bearer token and parses the action while registering cancellation`）仅在正常 HTTP 200 拦截器内断言内部计数 `stop.registeredCount() == 1`、返回后为 `0`，既未触发急停也未验证 `chain.call().isCanceled()` 及取消后的退出结果。若 `vlm_client.kt:36` 注册空回调 `{}` 或未真正取消 OkHttp `Call`，现有测试仍全部通过。
- 建议：在 `VlmClientTest.kt` 新增并发在途取消用例（可参照 `AsrClientTest.kt:85-117`）：在拦截器中阻塞 `VlmClient.decide()`，由另一线程触发 `stop.trigger()`（以及可选经 `HardStopReceiver` 触发），断言 `chain.call().isCanceled()` 为 `true`、`decide()` 返回 `Decision(error = "transport")` 且返回后 `stop.registeredCount() == 0`。

### t046_test_f002 - 既有测试被就地改写为取消即返回 Failure，导致过期成功转写丢弃保护与 `asrStop` 取消均失测

- 严重度：important
- 锚点：危险模式扫描（降低既有行为覆盖 / 未断言等待结果）与改测方向复核；行为缺陷：若 `voice_dialog_coordinator.kt:187` 删去 `followUpToken != captureToken` 过期转写丢弃保护，或 `cancelAll()` 漏调 `asrToCancel?.trigger()`，该测试均无法可靠捕获回归
- 位置：`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:625-637`（测试名：`cancelAll during blocking ASR discards stale transcript and never starts runGoal`）
- 问题：该既有测试原有语义为：在阻塞的 `transcribeWav` 返回 `AsrResult.Success("打开测试应用")` 之前触发 `cancelAll()`，验证 `VoiceDialogCoordinator` 的代际检查 `followUpToken != captureToken` 会丢弃过期的成功转写且绝不派发 `runGoal`。本次 diff 就地修改了该测试的 `transcribeWav` 替身：其一，改为 `if (asrStop.isStopped()) AsrResult.Failure(...) else AsrResult.Success("打开测试应用")`，导致 `cancelAll()` 触发后替身直接返回 `Failure`，即便生产代码删除 `followUpToken != captureToken` 守卫也会因 `Failure` 提前返回，原有竞态丢弃 `Success` 的覆盖被静默移除；其二，新增的 `cancelled.await(2, TimeUnit.SECONDS)` 未断言布尔返回值，若 `cancelAll()` 未触发 `asrStop`，超时后仍继续返回 `Success` 并被 `followUpToken` 丢弃，同样不会显式失败。
- 建议：恢复 `cancelAll during blocking ASR discards stale transcript and never starts runGoal` 的原语义（`transcribeWav` 仍返回 `AsrResult.Success("打开测试应用")` 以继续覆盖代际守卫）；另行新增独立测试用例专门验证 `cancelAll()` 触发 `asrStop` 回调，并显式 `assertTrue(cancelled.await(2, TimeUnit.SECONDS))` 与 `assertTrue(asrStop.isStopped())`。

### t046_test_f003 - 截图几何透传、手动/语音真实入口接线与静音确认中断边缘路径覆盖可进一步补齐

- 严重度：minor
- 锚点：AC-001 / AC-002 / AC-003 可选覆盖扩展
- 位置：`src/app/src/test/java/com/aifei/agent/service/OnDemandCaptureTest.kt:40-81`、`src/app/src/test/java/com/aifei/agent/agent/StandaloneRuntimeWiringTest.kt:311-383`、`src/app/src/test/java/com/aifei/agent/voice/SpeechCoordinatorTest.kt:69-81`
- 问题：1）`OnDemandCaptureTest.kt` 中所有 `CaptureShotResult.Success` 均依赖默认值 `1080x2400`（与 `AgentFrame` 默认值一致），未以非默认尺寸（如 `1440x3120`）验证 `OnDemandFrameSource` 确实透传宽高；2）`StandaloneRuntimeWiringTest.kt:311-383` 直接两次调用内部方法 `StandaloneAgentHost.runManagedGoal(...)`，未经外层入口 `startGoal(...)` 与 `ensureVoiceRuntime(...)` 验证两者接线到同一门禁；3）`SpeechCoordinator` 在等待 `mute.setMuted(true)` 确认期间被 `cancel()` 打断后的孤儿静音释放分支（`tts_controller.kt:71-97`）尚无单测覆盖。
- 建议：在 `OnDemandCaptureTest.kt` 为 `CaptureShotResult.Success` 传入非默认宽高并断言 `AgentFrame.width/height`；在 `StandaloneRuntimeWiringTest.kt` 补充 `startGoal` 与 `ensureVoiceRuntime` 入口互斥验证；在 `SpeechCoordinatorTest.kt` 补充静音确认阻塞期 `cancel()` 释放孤儿静音的并发用例。

## 结论

- 改测方向复核：
    - 合法契约适配（非迁就实现）：`LocalAgentRuntimeTest.kt:117-202` 与 `VoiceDialogCoordinatorTest.kt:149,184,215,276,586` 为既有正常/边界用例的假决策器补充 `frameSeq` 输入以适配 AC-002「无序号动作停在执行前」的新契约，断言语义未弱化；`VoiceDialogCoordinatorTest.kt:69-72,361-690` 与 `SpeechCoordinatorTest.kt:134-137` 为签名适配（`setMuted(): Boolean`、`transcribeWav(ByteArray, HardStopController)`）；`LocalAgentRuntimeTest.kt:217-236` 将依赖已删除死入口 `LocalAgentRuntime.stopAndRelease()` 的旧用例整体替换为经 `AgentStopHub.hardStop()` 触发急停并校验 `STATUS_STOPPED` 与零动作下发，属于合法的规格删除替代且覆盖更强。
    - 存在问题的改测：`VoiceDialogCoordinatorTest.kt:625-637` 就地将 `transcribeWav` 改为按 `asrStop.isStopped()` 返回 `Failure` 且未断言 `cancelled.await(...)`，静默消除了原测试对过期 `Success` 转写丢弃守卫的验证，已记为 `t046_test_f002`（important）。
- 本轮新发现：3 条（2 条 important，1 条 minor）
- 未进表的提示：`VlmClientTest.kt:95-103` 验证 `0x0` 几何返回 `invalid_frame_geometry` 时可顺带断言未发出任何 HTTP 请求；`StandaloneStandbyUiTest.kt:134` 调用 `StopSharingReceiver` 时可顺带验证已绑定的语音运行时同样收到 `cancelAll()`；`OfflineTtsEngine` 对 Android `TextToSpeech.setVoice()` 的薄封装受限于框架服务边界，当前通过 `TtsLanguagePolicy.selectOfflineChineseVoice` 覆盖核心筛选逻辑属合理系统边界。
- 总体判断：独立重跑 `:app:testDebugUnitTest --rerun-tasks` 全部通过（30/30 任务执行成功），AC-002、AC-003、AC-004 具备真实可信的测试覆盖；但存在 2 条未解决的 important finding（AC-001 缺少 VLM 在途请求急停取消的真实行为测试，`VoiceDialogCoordinatorTest.kt:625-637` 就地改测削弱了既有过期成功转写丢弃保护覆盖），故本轮判定 FAIL。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VOID，re_verified。已独立重跑 `:app:testDebugUnitTest --rerun-tasks` 并核查全部测试代码：任务会话互斥门禁（`StandaloneRuntimeWiringTest.kt:311-383`）、并发急停不丢回调（`HardStopTest.kt:39-62`）与 ASR 在途取消（`AsrClientTest.kt:85-117`、`StandaloneRuntimeWiringTest.kt:457-579`）已有可信测试，但 VLM 侧仅 `VlmClientTest.kt:48-66` 断言内部 `stop.registeredCount() == 1` 而从未触发急停取消在途请求（`t046_test_f001`），且 `VoiceDialogCoordinatorTest.kt:625-637` 就地改测存在断言缺失与覆盖回退（`t046_test_f002`）。
- AC-002：TICK-VALID，re_verified。已独立重跑单测并核查：`VlmClientTest.kt:78-104` 实测真实宽高 `1440x3120` 写入请求并拒绝 `0x0` 几何；`VlmProtocolTest.kt:28-76` 验证请求携带当次 `frameSeq` 且系统提示随 `DAILY`/`DEV_TEST` 模式一致切换；`LocalAgentRuntimeTest.kt:128-141,163-170` 验证无序号与错序号决策均在动作执行前以 `STATUS_BLOCKED_STALE` 阻断且零动作下发。
- AC-003：TICK-VALID，re_verified。已独立重跑单测并核查：`SpeechCoordinatorTest.kt:69-107` 实测 `TtsLanguagePolicy.selectOfflineChineseVoice` 过滤联网与未安装语音并优先离线中文，以及静音确认失败时中止播报；`StandaloneRuntimeWiringTest.kt:536-545` 实测外设静音确认返回前绝不启动 TTS、完成后释放静音；`VoiceDialogCoordinatorTest.kt:288-386,545-556` 与 `VoiceScopeSettingsUiTest.kt:177-220` 实测完成/取消释放静音及 `'m' -> 'u' -> 'l'` 严格 FIFO 续听顺序。
- AC-004：TICK-VALID，re_verified。已独立重跑单测并核查 diff 与 `git grep`：已移除无生产调用的死入口与死回调（`VoiceBridge`、`VoiceSession`、`LocalAgentRuntime.stopAndRelease`、`LocalAgentController.startGoal/hardStop/reset/isStopped`、`AgentConfig.asrEndpoint`、`visualFallback`/`softKeyboardFallback`）；`StandaloneRuntimeWiringTest.kt:386-454,457-579` 实测 `LocalAgentController` 多步复用单一 `OkHttpClient`、`StandaloneVoiceRuntime` 多轮听写复用单一 `OkHttpClient`；`AsrClientTest.kt:77-82` 验证共享端点归一；`docs/blueprint/architecture.md` 与 `docs/blueprint/domain.md` 已与生产入口对齐。

coverage = 4 / 4

verdict: FAIL

## Round 2 (2026-12-03T14:40:13+08:00)

- round：2
- reviewed_at：2026-12-03T14:40:13+08:00
- target：`git diff 7d8b1437573e94e616a9e0026eb356b31fa81c4b`

reviewed_scope: 73cd1072d70935fa

### Findings

本轮无新发现。

### 结论

- 前轮 finding 复核：
    - `t046_test_f001`（important）：已消除。`src/app/src/test/java/com/aifei/agent/agent/VlmClientTest.kt:110-149` 新增并发测试 `hard stop cancels in-flight vlm request immediately and unregisters callback`，在 OkHttp 拦截器内阻塞真实 `VlmClient.decide()` 请求后于另一线程触发 `stop.trigger()`，断言 `call.isCanceled()` 为 `true`、`decision.error == "transport"` 且返回后 `stop.registeredCount() == 0`。
    - `t046_test_f002`（important）：已消除。`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:607-664` 已完整恢复原测试语义（`transcribeWav` 仍返回 `AsrResult.Success("打开测试应用")` 以继续覆盖 `followUpToken != captureToken` 过期成功转写丢弃守卫）；同时于 `VoiceDialogCoordinatorTest.kt:731-780` 新增独立测试 `cancelAll triggers active asr stop controller immediately during blocking ASR`，在测试主线程显式 `assertTrue(stopFired.await(2, TimeUnit.SECONDS))` 并校验状态回 `IDLE`。
    - `t046_test_f003`（minor）：核心项已消除。`src/app/src/test/java/com/aifei/agent/service/OnDemandCaptureTest.kt:139-160` 已以非默认宽高 `1440x3120` 验证 `CaptureShotResult.Success` 与 `OnDemandFrameSource.latest()` 透传；`src/app/src/test/java/com/aifei/agent/voice/SpeechCoordinatorTest.kt:109-148` 已补充静音确认阻塞期 `cancel()` 非阻塞返回并释放孤儿静音的并发用例；`src/app/src/test/java/com/aifei/agent/agent/StandaloneRuntimeWiringTest.kt:581-663` 已补充 `HardStopReceiver` 不被慢速解静音阻塞、连接阶段急停中止及 `startGoal` 配置缺失单次报错用例（仅 `ensureVoiceRuntime` 外层入口接线未单独建用例，保持非阻断提示）。
- 改测方向复核：无。本轮已撤销 `VoiceDialogCoordinatorTest.kt:625-637` 的不当就地改写，新增测试均独立覆盖新语义且无断言弱化或危险模式命中。
- 本轮新发现：0 条
- 未进表的提示：`StandaloneAgentHost.ensureVoiceRuntime` 与 `startGoal` 跨真实外层入口的互斥接线可作为后续可选增强（不阻断）。
- 总体判断：前轮全部 blocking finding（`t046_test_f001`、`t046_test_f002`）已彻底消除，独立重跑 `:app:testDebugUnitTest --rerun-tasks` 全部通过（30/30 任务执行成功），4 条 AC 均有真实可信测试支撑，本轮判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已独立重跑 `:app:testDebugUnitTest --rerun-tasks` 并核查代码与断言：`StandaloneRuntimeWiringTest.kt:311-383,581-663` 验证共享任务会话门禁、连接期急停及 `HardStopReceiver` 非阻塞急停；`HardStopTest.kt:39-62` 验证并发注册与触发不丢取消；`VlmClientTest.kt:110-149`、`AsrClientTest.kt:85-117`、`VoiceDialogCoordinatorTest.kt:607-664,731-780` 与 `StandaloneRuntimeWiringTest.kt:457-579` 分别实测 VLM 与 ASR 在途请求于急停时取消并清理回调。
- AC-002：TICK-VALID，re_verified。已独立重跑单测并核查：`OnDemandCaptureTest.kt:139-160` 与 `VlmClientTest.kt:82-108` 验证真实宽高 `1440x3120` 跨层透传至视觉请求并拒绝 `0x0` 几何；`VlmProtocolTest.kt:28-76` 验证携带当次 `frameSeq` 且系统提示随 `DAILY`/`DEV_TEST` 模式一致切换；`LocalAgentRuntimeTest.kt:128-141,163-170` 验证无序号与错序号动作均停在执行前。
- AC-003：TICK-VALID，re_verified。已独立重跑单测并核查：`SpeechCoordinatorTest.kt:69-148` 验证离线中文语音筛选排除联网/未安装语音、静音确认失败中止播报及确认阻塞期取消释放孤儿静音；`StandaloneRuntimeWiringTest.kt:536-545` 验证静音确认返回前绝不启动 TTS；`VoiceDialogCoordinatorTest.kt:288-386,545-556` 与 `VoiceScopeSettingsUiTest.kt:177-220` 验证完成/取消释放静音及 `'m' -> 'u' -> 'l'` 严格 FIFO 续听顺序。
- AC-004：TICK-VALID，re_verified。已独立重跑单测并核查 diff：已移除无生产调用的死入口与死回调（`VoiceBridge`、`VoiceSession`、`LocalAgentRuntime.stopAndRelease`、`LocalAgentController.startGoal/hardStop/reset/isStopped`、`AgentConfig.asrEndpoint`、`visualFallback`/`softKeyboardFallback`）；`StandaloneRuntimeWiringTest.kt:386-454,457-579` 验证 VLM 与 ASR 服务各自在多次请求间复用单一 `OkHttpClient`；`AsrClientTest.kt:77-82` 验证共享端点归一；`docs/blueprint/architecture.md` 与 `docs/blueprint/domain.md` 与生产入口一致。

coverage = 4 / 4

verdict: PASS
