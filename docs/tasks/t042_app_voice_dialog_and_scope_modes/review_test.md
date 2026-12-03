# Task review t042（reviewer_focus: 测试）

- task：`t042_app_voice_dialog_and_scope_modes`
- spec：`docs/tasks/t042_app_voice_dialog_and_scope_modes/task.md`
- diff_anchor：`424167b76827cd00098e9cd7cf6377866c1c60eb`
- target：`git diff 424167b76827cd00098e9cd7cf6377866c1c60eb`
- round：1
- reviewed_at：2026-12-03T09:58:47+08:00

reviewed_scope: ea793f4b2acd63b4

## Findings

### t042_test_f001 - `StandaloneAgentHost` 语音接线测试存在恒真断言，未验证急停清理非空闲语音态与语音取消急停

- 严重度：important
- 锚点：AC-003（「……用户说出取消口令时安全退出并恢复待命」）与危险模式扫描（恒真断言 / 测假行为）
- 位置：`src/app/src/test/java/com/aifei/agent/ui/VoiceScopeSettingsUiTest.kt:85-106`（对照 `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:171-175,220-234,283-293`、`src/app/src/main/java/com/aifei/agent/voice/standalone_voice_runtime.kt:31-75`）
- 问题：用例 `StandaloneAgentHost wires voice runtime, voice cancel hard stop and scope mode persistence` 仅验证恒真状态而未触达真实生产接线：(1) 第 100 行断言初始 `voice.coordinator.state == VoiceDialogState.IDLE`，在语音交互仍处于 `IDLE` 时调用 `StandaloneAgentHost.hardStop()`，第 105 行再次断言 `voice.coordinator.state == IDLE`；即便删除 `StandaloneAgentHost.hardStop()` 中的 `voiceRuntime?.cancelAll()`（`standalone_agent_host.kt:173`），测试依然绿灯，无法验证 `SPEAKING_QUESTION` / `AWAITING_FOLLOW_UP` 状态下急停能中止播报、解除静音并关闭续听窗；(2) 用例名声称覆盖 `voice cancel hard stop and scope mode persistence`，但全文从未注入音频流触发语音取消口令以验证 `ensureVoiceRuntime()` 中的 `onHardStop = { hardStop() }`（第 231 行），从未验证 `store` 写入的 `DEV_TEST` 落盘或消费，也未验证 `StandaloneVoiceRuntime.voiceControl` 队列对 `'m'`→`'u'`→`'l'` 的 FIFO 串行顺序及 `FilteredVoiceFeedback(speakAskUser = false)` 与 `voice.onGoalFinished()` 的衔接。
- 建议：为 `StandaloneAgentHost` / `StandaloneVoiceRuntime` 提供最小 `internal` 测试接缝（如注入测试 `TtsEngine` 与语音控制记录桩），先经 `voice.onGoalFinished(..., RunResult(STATUS_ASK_USER, ...))` 进入 `SPEAKING_QUESTION` / `AWAITING_FOLLOW_UP` 后调用 `StandaloneAgentHost.hardStop()`，断言状态复位 `IDLE` 且取消播报并解除静音；同时通过 `StandaloneVoiceRuntime` 验证语音说出取消口令经生产接线触发 `AgentStopHub.controller().isStopped() == true`、验证 `'m'`→`'u'`→`'l'` FIFO 顺序以及 `speakAskUser = false` + `onGoalFinished` 不重复播报也不漏播提问。

### t042_test_f002 - 语音取消测试替换同步执行器且仅在非执行态触发，漏检任务执行期单线程阻塞致急停失效

- 严重度：important
- 锚点：行为缺陷（任务执行期间说出「取消/停止」口令被单线程队列阻塞，无法触发硬急停）及测试可信（替换并发执行器掩盖真实时序缺陷）
- 位置：`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:330,345-363`（对照 `src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:70,100-103,207-227,270-272`、`src/app/src/main/java/com/aifei/agent/voice/standalone_voice_runtime.kt:59-69`）
- 问题：`VoiceDialogCoordinatorTest.kt:330` 注入同步 `executor = { it.run() }`，且第 345–363 行仅在 `IDLE` 和 `AWAITING_FOLLOW_UP` 状态下测试语音取消口令，未覆盖任务执行中（`RUNNING_TASK`）并发收到「取消/停止」音频流的核心场景。对照生产代码，`StandaloneVoiceRuntime` 使用默认单线程 `defaultWorkerExecutor = Executors.newSingleThreadExecutor`（`voice_dialog_coordinator.kt:270`），而 `handleCapturedSpeech()` 在该单线程上同步阻塞调用 `runGoal(effectiveGoal)`（第 221 行，生产路径进入阻塞的 `LocalAgentController.runGoalBlocking()`）；导致任务运行中途用户语音说出「取消/停止」时，`onBleAudioPacket(FLAG_END)` 投递的新语音任务会卡在单线程队列尾，直到原任务自行结束前永远无法执行转写与 `onHardStop()`。测试因替换为同步执行器且未测执行态并发，掩盖了该急停失效缺陷。
- 建议：新增基于生产默认执行器（或真实独立线程）的并发用例：让 `runGoal` 阻塞等待 `CountDownLatch` 模拟在途多步任务，确认进入 `RUNNING_TASK` 后通过 `onBleAudioPacket` 注入转写为「取消/停止」的音频帧，断言在短超时内（如 `< 1s`）触发 `onHardStop`、中断在途任务并退回 `IDLE`。

### t042_test_f003 - AC-002 缺失「任务受阻」播报与双开关静音恢复断言，且漏检运行时受阻分支未播报

- 严重度：important
- 锚点：AC-002（「任务完成、受阻、高风险暂停与提问确认在两种设置下均正常离线播报，且播报前后严格维护外设静音与恢复」）
- 位置：`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:144-235`（对照 `src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:95-185`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:155-161,283-288`、`src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:39-54`）
- 问题：`VoiceDialogCoordinatorTest.kt:225-234` 虽注释「关闭步骤提示时，高风险暂停、提问与异常阻断依然正常播报」，但存在明显覆盖缺口：(1) 全仓测试从未覆盖 `FeedbackCategory.ERROR`（受阻/异常阻断），也未通过 `LocalAgentRuntime` 驱动受阻终态（`STATUS_BLOCKED_EXECUTION`、`STATUS_BLOCKED_STALE`、`STATUS_BLOCKED_DECISION`、`STATUS_STOPPED_STUCK`、`STATUS_MAX_STEPS`）验证离线播报；对照生产代码，`LocalAgentRuntime.kt:101,124,134,143,158,172` 六条 `STATUS_BLOCKED_*` 路径未调用 `feedback.notify(..., FeedbackCategory.ERROR)`，且 `StandaloneAgentHost.kt:159-160` 仅更新 UI 文本而未语音播报，导致 AC-002「受阻正常离线播报」缺口被测试漏过；(2) `announceSteps = true` 分支（第 215–224 行）及 `RISK_PAUSE`/`ASK_USER` 分支（第 226–234 行）均未断言 `voiceControl.events` 严格成对维护 `mute` → 220ms 尾音保护 → `unmute`；(3) 第 220 行仅用弱断言 `tts.spoken.size >= 2` 检查开启步骤提示，未精确断言步骤文案与完成文案，且测试构造默认 `speakAskUser = true` 的 `FilteredVoiceFeedback`，与生产 `StandaloneAgentHost.kt:287` 传入 `speakAskUser = false` 不一致。
- 建议：在 `announceSteps = false` 与 `true` 两种设置下，经由真实 `LocalAgentRuntime` + `FilteredVoiceFeedback`（并与生产 `speakAskUser = false` + `VoiceDialogCoordinator.onGoalFinished` 对齐）分别覆盖完成、受阻（含 `STATUS_BLOCKED_*`/`STATUS_STOPPED_STUCK`/`STATUS_MAX_STEPS`）、高风险暂停与提问确认四类终态，精确断言 `tts.spoken` 文案及每轮播报前后的 `mute` → 220ms 尾音窗 → `unmute` 事件序列。

### t042_test_f004 - AC-001 仅测孤立纯函数，未在 `LocalAgentRuntime` / 观察器 / 拉起器闭环验证双模式放行与拦截

- 严重度：important
- 锚点：AC-001（「默认处于「日常使用模式」，前台为常规第三方应用时允许正常规划并执行动作，遇到锁屏、防截屏黑屏、密码框及付款/转账/删除等高风险场景仍准确暂停并提示本人接管；切换至「开发测试模式」后，任何非系统、非测试靶场的第三方应用在动作下发前即被拦截」）及测试可信（调用内部辅助函数替代接口闭环）
- 位置：`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:108-141`（对照 `src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:88-160`、`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:29-46,81-107`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:271-282`）
- 问题：`VoiceDialogCoordinatorTest.kt:108-141` 仅手工构造 `UiSnapshot(..., allowedPackage = AgentPackages.isPackageAllowed(...))` 并直接调用 `AgentPackages.isPackageAllowed`、`isLaunchTargetAllowed`、`RiskGuard.evaluate` 三个静态辅助函数，未驱动 `LocalAgentRuntime`、`buildUiSnapshot`/`AccessibilityUiObserver` 或 `PeripheralActuator` 验证真实执行闭环：(1) 未验证 `DAILY` 模式下前台为第三方应用（如 `com.tencent.mm`）时 `LocalAgentRuntime.run()` 实际进入 `decider.decide` 并执行 `actuator.execute`，也未验证遇到锁屏、防截屏黑屏、密码框或含「付款/转账/删除」的动作时在动作下发前准确返回 `STATUS_BLOCKED_RISK`、零执行动作并经 `AgentFeedback` 发出「请本人操作」提示；(2) 未验证 `DEV_TEST` 模式下前台为第三方应用或拉起第三方应用时在 `actuator.execute` / `launchAllowedTarget` 下发前即被拦截；若生产接线遗漏把 `config.scopeMode` 传给 `AccessibilityUiObserver`（退回默认 `AgentPackages::isAllowed`），现有测试全部绿灯无法发现。
- 建议：补充驱动真实 `LocalAgentRuntime` + `buildUiSnapshot`/`AccessibilityUiObserver`（分别按 `AgentScopeMode.DAILY` 与 `AgentScopeMode.DEV_TEST` 装配）的单测：验证 `DAILY` 下第三方应用正常规划执行且锁屏/黑屏/密码框与付款/转账/删除动作在执行前暂停并提示本人接管；验证 `DEV_TEST` 下非系统/非靶场第三方应用在动作下发前即返回 `STATUS_BLOCKED_RISK` 且 `actuator` 零执行，并验证 `StandaloneAgentHost` 使用配置中的 `scopeMode`。

### t042_test_f005 - 续听硬件静默帧超时、异常分支与控件点击交互覆盖可补强

- 严重度：minor
- 锚点：覆盖可扩展（AC-003 边界路径、固件等待窗复位及设置页控件点击）
- 位置：`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:238-379`、`src/app/src/test/java/com/aifei/agent/ui/VoiceScopeSettingsUiTest.kt:63-64`、`tests/unit/firmware_wake_probe.cpp:122-139`、`tests/unit/test_ble_gatt_uuid_contract.py:30-48`
- 问题：(1) `VoiceDialogCoordinatorTest.kt:335-343` 仅测试 App 侧 `followUpScheduler` 到期，未覆盖实机固件 6000ms 无声超时真实回传 `FLAG_START` + `FLAG_END`（零 `FLAG_DATA` → `capture == null`）后先取消 App 定时器再由 `handleCapturedSpeech(null)` 安静退回 `IDLE` 的链路，亦未覆盖 `openFollowUpListen()` 返回 `false`、`maxFollowUpTurns` 超限（第 4 轮）及续听期 ASR 失败静默退回分支；(2) `VoiceDialogCoordinatorTest.kt:366-379` 未测试非法版本号（`version != 1`）与多字节小端 `seq`（`> 255`）；(3) `VoiceScopeSettingsUiTest.kt:63-64` 直接赋值 `.isChecked = true` 而非 `.performClick()`，未顺带校验控件可点击态；(4) `firmware_wake_probe.cpp:122-139` 未验证 `triggerFollowUp()` 后再执行常规 `trigger()` 时等待窗恢复为 `1500ms`；`test_ble_gatt_uuid_contract.py:30-48` 未校验控制字节 `'m'`/`'u'`/`'l'` 与 `voice_service.h` 的跨语言契约。
- 建议：在 `VoiceDialogCoordinatorTest` 补齐 `FLAG_START`+`FLAG_END` 空音频静默超时、`openFollowUpListen() == false`、追问轮次上限与非法版本解包用例；将 `VoiceScopeSettingsUiTest.kt:63-64` 改为 `.performClick()`；在 `firmware_wake_probe.cpp` 追加常规 `trigger()` 1500ms 复位断言，并在 `test_ble_gatt_uuid_contract.py` 增加 `'m'`/`'u'`/`'l'` 字节一致性断言。

## 结论

- 改测方向复核：无。相对 `diff_anchor`，既有测试文件 `tests/unit/firmware_wake_probe.cpp` 与 `tests/unit/test_ble_gatt_uuid_contract.py` 均为纯追加，无修改/弱化/删除既有断言；其余 2 份为新增单测文件。
- 本轮新发现：5 条（important 4、minor 1，无 critical）。
- 未进表的提示：
    - 危险模式全量扫描命中 2 处：`VoiceScopeSettingsUiTest.kt:100-105` 恒真断言（`IDLE` 态调用 `hardStop()` 后再次断言 `IDLE`，已进 `t042_test_f001`）与 `VoiceDialogCoordinatorTest.kt:220` 弱断言 `size >= 2`（已进 `t042_test_f003`）；未发现 `.skip`/`.only`/`@Ignore`、注释断言、删 expect 或静默错误标注；`VoiceScopeSettingsUiTest.kt:63-64` 的 `.isChecked = true` 建议改用 `.performClick()`（已进 `t042_test_f005`）。
    - `git status --short` 显示 6 个新交付文件（`ble_voice_gatt.kt`、`standalone_voice_runtime.kt`、`voice_dialog_coordinator.kt`、`VoiceDialogCoordinatorTest.kt`、`VoiceScopeSettingsUiTest.kt`、`docs/findings/d006_meizu_offline_tts_tail_guard.md`）仍为未跟踪 `??`，未在派审前执行 `git add -N` 使其进入 `git diff`；本轮审阅已直接读取全部 6 个文件并独立重跑全套单测（`pytest tests/unit -q` 456 passed；`./src/gradlew -p src :app:testDebugUnitTest --rerun` BUILD SUCCESSFUL），下轮派审前建议先 `git add -N`。
- 总体判断：存在 4 条 important blocking finding（恒真接线断言、并发语音急停缺测并掩盖生产单线程阻塞缺陷、AC-002 受阻播报缺测并漏检 6 条受阻路径未播报、AC-001 仅测静态纯函数未进运行时闭环），AC-001/AC-002/AC-003 均判定 `TICK-VOID`，本轮 FAIL。
- 系统性 follow-up：无（物理 INMP441 接麦后的现场声学实测已由 `docs/pending/p034_t034_device_audio_verify.md`、`docs/pending/p035_app_voice_device_verification.md` 与 `docs/pending/p037_t038_offline_mac_free_agent_verify.md` 跟踪）。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。重跑 `:app:testDebugUnitTest --rerun` 通过，`VoiceScopeSettingsUiTest` 覆盖了设置页默认 `DAILY` 与切 `DEV_TEST` 持久化，但 `VoiceDialogCoordinatorTest.kt:108-141` 仅调用静态辅助函数 `isPackageAllowed`/`isLaunchTargetAllowed`/`RiskGuard.evaluate`，未通过 `LocalAgentRuntime`、`AccessibilityUiObserver` 或 `StandaloneAgentHost` 验证日常模式规划执行、高风险暂停提示及开发测试模式动作下发前拦截（见 `t042_test_f004`）。
- AC-002：TICK-VOID，re_verified。重跑 `:app:testDebugUnitTest --rerun` 通过，但 `VoiceDialogCoordinatorTest.kt:144-235` 从未覆盖「任务受阻（`FeedbackCategory.ERROR` / `STATUS_BLOCKED_*`）」播报（导致 `LocalAgentRuntime` 6 条 `STATUS_BLOCKED_*` 未播报缺口漏检），未在 `announceSteps = true` 及高风险/提问分支核对静音与恢复事件，且使用 `speakAskUser = true` 偏离生产配置（见 `t042_test_f003`）。
- AC-003：TICK-VOID，re_verified。重跑 `pytest tests/unit -q`（456 passed，含 `test_firmware_wake.py` 6000ms 续听与 `test_ble_gatt_uuid_contract.py`）与 `:app:testDebugUnitTest --rerun` 虽绿，但 `VoiceScopeSettingsUiTest.kt:85-106` 使用 `IDLE -> hardStop() -> IDLE` 恒真断言未验证生产语音接线与非空闲态急停，且 `VoiceDialogCoordinatorTest.kt:330,345-363` 替换同步执行器未测任务执行中（`RUNNING_TASK`）语音取消，漏检单线程队列阻塞急停缺陷（见 `t042_test_f001`、`t042_test_f002`）。
- AC-004：TICK-VALID，trust_prior。属 `[deploy]` 实机验收项（可测试性声明列为无法纯离线复现），依赖 `progress.md` 与 `docs/findings/d006_meizu_offline_tts_tail_guard.md` 记录的魅族 20 + 已烧录合一固件实测证据（`exec:voice_scope_probe` 同连接发现 `e6e2f001`、离线中文 TTS 播报与 220ms 尾音后依次写出 `'m'`→`'u'`→`'l'`、`exec:standalone_demo` 7 步中文任务与 54ms 急停、`tests/e2e/test_testapp.py` 11/11 媒体外放不冲突）；因 INMP441 物理硅麦尚未到货且自动化回归禁触真实第三方应用，物理麦唤醒/口头续答与真实第三方应用切换沿用 `t039` 约定透明披露并由 `p034`/`p035`/`p037` 持续跟踪。

coverage = 3 / 4

verdict: FAIL

## Round 2 (2026-12-03T10:14:15+08:00)

- round：2
- reviewed_at：2026-12-03T10:14:15+08:00
- diff_anchor：`424167b76827cd00098e9cd7cf6377866c1c60eb`
- target：`git diff 424167b76827cd00098e9cd7cf6377866c1c60eb`

reviewed_scope: d869b769287e7fd3

### Findings

#### t042_test_f006 - 续听态取消口令、无帧 8000ms 超时与 `StandaloneVoiceRuntime` BLE 队列 FIFO 可补单测

- 严重度：minor
- 锚点：覆盖可扩展（AC-003 续听窗边界分支与生产控制队列单测覆盖）
- 位置：`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:426-555`、`src/app/src/test/java/com/aifei/agent/ui/VoiceScopeSettingsUiTest.kt:137-145`
- 问题：(1) `VoiceDialogCoordinatorTest.kt:426-477` 已补齐任务运行中（`RUNNING_TASK`）并发语音取消，但重构后未保留在 `AWAITING_FOLLOW_UP` 状态下直接说出取消口令（断言 `onHardStop` 触发、`runGoal` 不被调用且回到 `IDLE`）的显式子场景；(2) `VoiceDialogCoordinatorTest.kt:507-524` 覆盖了固件空静音 `FLAG_START`+`FLAG_END` 与丢 `FLAG_END` 看门狗（20000ms），但未单独触发无任何音频包到达时的 `DEFAULT_FOLLOW_UP_TIMEOUT_MS`（8000ms）定时器分支；(3) `VoiceScopeSettingsUiTest.kt:137-145` 构造 `StandaloneVoiceRuntime` 时传入 `transportProvider = { null }`，跳过对 `bleControlExecutor` 串行写出 `'m'`→`'u'`→`'l'` FIFO 顺序的 JVM 单测断言（当前仅靠真机探针 `exec:voice_scope_probe` 验证）。
- 建议：在 `VoiceDialogCoordinatorTest` 增补 `AWAITING_FOLLOW_UP` 态语音取消与无包 `DEFAULT_FOLLOW_UP_TIMEOUT_MS` 到期退回 `IDLE` 两个轻量断言；如有需要可为 `StandaloneVoiceRuntime` 增加最小写字节回调接缝以在 JVM 单测中校验 `'m'`→`'u'`→`'l'` 顺序。

### 结论

- 前轮 finding 复核：
    - `t042_test_f001`（important）：**已消除**。`src/app/src/test/java/com/aifei/agent/ui/VoiceScopeSettingsUiTest.kt:106-157` 已改为经 `voice.onGoalFinished(..., STATUS_ASK_USER)` 真实进入非空闲 `SPEAKING_QUESTION` 态后，仅调用 `StandaloneAgentHost.hardStop()` 断言状态复位 `IDLE`、停止离线 TTS（`fakeTts.stopped == true`）、置位 `AgentStopHub` 并向传输层下发 `reset`，原 `IDLE -> IDLE` 恒真断言已消除。
    - `t042_test_f002`（important）：**已消除**。生产代码已拆分独立 `defaultAsrExecutor` 与 `defaultTaskExecutor`（`src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:71-72,111,237,289-294`），`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:426-477` 使用独立双单线程池（`asrPool`、`taskPool`），在长任务阻塞占据 `taskExecutor` 且处于 `RUNNING_TASK` 期间并发注入「取消」音频流，断言在 2s 内立即触发 `onHardStop` 并退回 `IDLE`。
    - `t042_test_f003`（important）：**已消除**。生产 `LocalAgentRuntime` 全部 `STATUS_BLOCKED_*` 与 `runFastPath` 失败分支已补齐 `feedback.notify(..., FeedbackCategory.ERROR)`；`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:231-340` 对齐生产 `FilteredVoiceFeedback(speakAskUser = false)`，使用 `FakeTts(notifyCancelOnStop = true)` 精确断言默认静音（`["全部完成了"]`）、开启步骤播报（精确匹配 `["点击按钮", "全部完成了"]` 且抢占零报错不断静音）、受阻（`STATUS_BLOCKED_EXECUTION`/`STATUS_BLOCKED_STALE`）与高风险暂停的文案及 `mute` → 220ms 尾音窗 → `unmute` 成对序列，原弱断言 `size >= 2` 已消除。
    - `t042_test_f004`（important）：**已消除**。`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:120-228` 已改为驱动真实 `LocalAgentRuntime.run()` 闭环：验证 `DAILY` 模式下常规第三方应用（`com.tencent.mm`）正常规划执行 `Tap(300, 400)`、遇锁屏/防截屏/密码框/转账动作零动作下发并提示「请本人操作」、`DEV_TEST` 模式下第三方应用在动作下发前即返回 `STATUS_BLOCKED_RISK` 且零动作下发。
    - `t042_test_f005`（minor）：**已消除**。`VoiceDialogCoordinatorTest.kt:405-423,480-570` 已补齐空静音 `FLAG_START`+`FLAG_END`、丢 `FLAG_END` 20s 看门狗、ASR 异常、`openFollowUpListen() == false`、追问轮次上限、尾音窗取消、非法版本号与多字节小端 `seq`（`0x0105` → `261`）；`VoiceScopeSettingsUiTest.kt:85-86` 已改用 `.performClick()`；`tests/unit/firmware_wake_probe.cpp:141-145` 已验证常规 `trigger()` 恢复 1500ms 开口等待窗；`tests/unit/test_ble_gatt_uuid_contract.py:50-54` 已校验 `'m'`/`'u'`/`'l'` 与 `voice_service.h` 字节一致性。
- 改测方向复核：无。既有测试文件 `tests/unit/firmware_wake_probe.cpp` 与 `tests/unit/test_ble_gatt_uuid_contract.py` 均为纯追加，其余既有单测文件未改动，新增与修补断言均面向规格行为，无迁就实现的改测或弱化断言。
- 本轮新发现：1 条（minor 1，无 critical / important）。
- 未进表的提示：
    - 危险模式全量复扫零命中：无恒真断言、无弱化断言、无删/注断言、无 `.skip`/`.only`/`@Ignore`、无静默错误标注、无 mock 被测生产类或替代真实 UI 点击交互。
    - 6 个新增交付文件均已 `git add` 纳管（`git status --short` 仅余两份 `review_*.md` 未跟踪），本轮在 worktree 中独立重跑 `pytest tests/unit -q`（456 passed）与 `./src/gradlew -p src :app:testDebugUnitTest --rerun`（BUILD SUCCESSFUL，`VoiceScopeSettingsUiTest` 2/2、`VoiceDialogCoordinatorTest` 6/6、`VoiceCodecTest` 6/6，0 skipped）全部绿灯。
- 总体判断：Round 1 全部 4 条 important 阻断项与 1 条 minor 项均已真修验证，本轮仅余 1 条非阻断 minor 覆盖扩展建议，全部 AC 判定 `TICK-VALID`，本轮 PASS。
- 系统性 follow-up：无（物理 INMP441 硅麦到货后的现场声学实测继续由 `docs/pending/p034_t034_device_audio_verify.md`、`docs/pending/p035_app_voice_device_verification.md` 与 `docs/pending/p037_t038_offline_mac_free_agent_verify.md` 跟踪）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。重跑 `:app:testDebugUnitTest --rerun` 全绿；`VoiceScopeSettingsUiTest.kt:70-104` 以真实 `.performClick()` 验证默认 `DAILY` 与切 `DEV_TEST` 持久化回显，`VoiceDialogCoordinatorTest.kt:120-228` 经真实 `LocalAgentRuntime.run()` 闭环验证日常模式常规第三方应用正常执行、锁屏/防截屏/密码框/转账四类高风险零动作暂停并提示本人接管、开发测试模式第三方应用动作下发前零动作拦截。
- AC-002：TICK-VALID，re_verified。重跑 `:app:testDebugUnitTest --rerun` 全绿；`VoiceDialogCoordinatorTest.kt:231-340` 经真实 `LocalAgentRuntime` + `SpeechCoordinator(tailGuardMs=220ms)` + 生产配置 `FilteredVoiceFeedback(speakAskUser=false)` 精确验证中间步骤默认静音、开启开关后抢占零报错完整播报，以及完成、受阻（`STATUS_BLOCKED_EXECUTION`/`STATUS_BLOCKED_STALE`）、高风险暂停与提问确认均按 `mute` → 220ms 尾音窗 → `unmute` 离线播报。
- AC-003：TICK-VALID，re_verified。重跑 `pytest tests/unit -q`（456 passed，含 `firmware_wake_probe.cpp` 6000ms 续听与 1500ms 复位、`test_ble_gatt_uuid_contract.py` UUID/Flags/`'m'`/`'u'`/`'l'` 跨语言契约）与 `:app:testDebugUnitTest --rerun` 全绿；`VoiceDialogCoordinatorTest.kt:343-570` 与 `VoiceScopeSettingsUiTest.kt:106-157` 覆盖多轮 `ask_user` 播报完经 220ms 尾音窗解静音开续听、跨 2–3 轮保留回答上下文、轮次上限、双线程运行期并发语音取消急停、硬件空静音/丢 `FLAG_END` 看门狗/ASR 异常/拒绝续听/尾音窗取消安全回 `IDLE` 以及非空闲 `SPEAKING_QUESTION` 态 `StandaloneAgentHost.hardStop()` 复位与下发 `reset`。
- AC-004：TICK-VALID，trust_prior。属 `[deploy]` 实机验收项（可测试性声明列为无法纯离线模拟），依赖 `progress.md` 与 `docs/findings/d006_meizu_offline_tts_tail_guard.md` 记录的修复后魅族 20 重装 APK + 已烧录合一固件复测证据（`voice-scope-probe` 同连接发现 `e6e2f001`、离线中文 TTS 播报后按序写出 `events=[m=true, u=true, l=true]`、`dailyThird=true, devThird=false`；`standalone-demo` 7 步中文任务与 56ms 急停；`tests/e2e/test_testapp.py` 11/11 媒体外放不冲突）；因 INMP441 物理硅麦尚未到货且自动化回归严禁触碰真实第三方应用，物理麦唤醒/口头续答与真实第三方应用切换沿用 `t039` 约定透明披露并由 `p034`/`p035`/`p037` 持续跟踪。

coverage = 3 / 4

verdict: PASS
