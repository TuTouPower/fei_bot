---
tid: "t042"
slug: "app_voice_dialog_and_scope_modes"
title: "语音交互闭环：日常与测试双模式围栏、步骤静音开关与提问自动连麦"
status: "done"
branch: "t042_app_voice_dialog_and_scope_modes"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "424167b76827cd00098e9cd7cf6377866c1c60eb"
spec_source_sha: "424167b76827cd00098e9cd7cf6377866c1c60eb"
depends_on: "t039,t041"
conflicts_with: ""
note: "交互与风控隔离：日常全App开放/测试锁靶场、干活默认静音可开、提问自动续听"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-03T09:18:00+08:00 完成 `UNVERIFIED-SPIKE` 魅族 20 离线中文 TTS 播报完成回调与扬声器尾音排空延迟实测并沉淀发现 [`docs/findings/d006_meizu_offline_tts_tail_guard.md`](../../findings/d006_meizu_offline_tts_tail_guard.md)：默认引擎 `com.google.android.tts` 内置 9 个本地离线中文音色（`zhCN=1`），三组短/中/提问句 `onDone` 瞬间 `AudioManager.isMusicActive` 均为 `true`、需继续排空 `109–121ms`。确定 `SpeechCoordinator` 采用 `220ms` 尾音防回声保护窗，回填 `task.md` 后严格 `preflight --require-verified` PASS。
- 2026-12-03T09:28:00+08:00 TDD 先红后绿完成端侧与固件语音交互闭环：
    - 固件侧（`src/firmware/hid_bridge/voice_session.h`、`voice_service.h`）：`VoiceSession` 新增 `triggerFollowUp(now, send)`（`kFollowUpWaitMs = 6000ms` 开口等待窗，无声超时安全发 `kEnd`）；`VoiceService` 语音控制特征（`e6e2f003`）新增单字节指令 `'l'`（解除静音并触发一次免唤醒续听）。在 `tests/unit/firmware_wake_probe.cpp` 与 `tests/unit/test_ble_gatt_uuid_contract.py` 补齐固件续听单测及语音 UUID + `AudioFlags`（`kData=0x00, kStart=0x01, kEnd=0x02`）跨语言契约校验。
    - App BLE 语音通道（`ble_voice_gatt.kt`、`ble_gatt_transport.kt`）：同连接发现并订阅 `e6e2f001`/`e6e2f002` 音频通知、解包转发 `AudioFramer` 二进制帧，经 `attWriteLock` 串行写出 `'m'`/`'u'`/`'l'` 控制字节。
    - 日常/测试双模式与步骤静音（`agent_config.kt`、`local_agent_store.kt`、`system_intent.kt`、`peripheral_actuator.kt`、`local_agent_runtime.kt`、`AgentSettingsActivity.kt`）：新增 `AgentScopeMode`（默认 `DAILY` 开放常规应用但保留锁屏/黑屏/密码框/高风险词拦截；`DEV_TEST` 严格锁定系统界面与测试靶场，自动化测试入口强制启用）与 `announceSteps`（默认 `false` 静音，完成/受阻/高风险/提问常播），设置页可切换并持久化。
    - 语音协调与总装（`tts_controller.kt`、`voice_bridge.kt`、`voice_dialog_coordinator.kt`、`standalone_voice_runtime.kt`、`standalone_agent_host.kt`）：`OfflineTtsEngine` 升级 `UtteranceProgressListener` + `ConcurrentHashMap` + `USAGE_ASSISTANT` 音频属性；`SpeechCoordinator` 线程安全内置 `220ms` 尾音保护与中途取消立即解静音；`StandaloneVoiceRuntime` 共用单线程队列保证 `'m'`→`'u'`→`'l'` 严格 FIFO；`VoiceDialogCoordinator` 串联 BLE 音频流→ASR→取消口令急停→任务执行→`ask_user` 播报+尾音保护+免唤醒续听→合并上下文续跑（上限 3 轮）与超时静默退回待命。
- 2026-12-03T09:50:00+08:00 固件实板烧录与魅族 20 真机实测 + 全量门禁全绿：
    - 使用 `arduino-cli`（`DUAL_MODE=1 ENABLE_VOICE=1 ENABLE_KEYBOARD=0 ENABLE_WIFI_DEBUG=0`）编译并经 `esptool` 刷写 `app0`（`0x10000`，Hash verified，保留 NVS 蓝牙配对与 `0x9F0000` 13 套唤醒模型）。
    - 魅族 20 实测 `exec:voice_scope_probe`（清除旧 GATT 缓存后无反射复测）：`conn=true, hasVoice=true, ttsAvail=true, started=true, events=[m=true, u=true, l=true], dailyThird=true, devThird=false`，验证同连接发现 `e6e2f001`、离线中文 TTS 播报提问、等待 220ms 尾音后按序写出加密 BLE `'m'`→`'u'`→`'l'` 与双模式判定；`exec:standalone_demo`（强制 `DEV_TEST` 围栏）`status=finished, steps=7, frames=15, etName="你好，独立助手"`, `54ms` 急停释放；`tests/e2e/test_testapp.py` 11/11 通过（含系统媒体视频/音频外放不冲突基线）。
    - 透明披露（沿用 `t039`/`t043` 约定）：因 INMP441 物理硅麦尚未到货且自动化回归严禁触碰第三方真实应用，`[deploy] AC-004` 中依赖物理硅麦人声唤醒/口头续答与真实第三方应用切换的现场实测不虚报，继续由 `p034`/`p035`/`p037` 统一承接，待硅麦到货后现场补验销账。
    - 全量门禁：`py_compile` 通过；`pytest tests/unit -q` 456/456 通过；Gradle `:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 通过；模板契约 393 passed / 1 skipped；更新 `docs/specs/standalone_voice_assistant.md`、`docs/blueprint/{architecture,domain,testing}.md` 与 `docs/handoff.md`。
- 2026-12-03T10:07:40+08:00 Round 1 双轴复审 FAIL（代码 6 条 / 测试 5 条）后撤回全部 AC 打勾，完成 11 条发现全量修复与重验：
    - 将 `VoiceDialogCoordinator` 拆分为独立 `asrExecutor` 与 `taskExecutor`（任务阻塞期说出取消口令立即触发 `onHardStop()`）；`SpeechCoordinator.speak()` 抢占旧播报前先推进 `generation` 并过滤旧代际 `onError`（避免误解静音与误报错）；`LocalAgentRuntime` 全部 `STATUS_BLOCKED_*` 分支补齐 `feedback.notify(..., FeedbackCategory.ERROR)`；续听期收到 `FLAG_START` 重置为 `20s` 采音看门狗、断连 `handleLinkTransition` 调用 `voiceRuntime?.cancelAll()`、`transcribeWav` 异常兜底；多轮追问传递累计 `effectiveGoal` 上下文；`StandaloneVoiceRuntime.shutdown()` 关闭 `bleControlExecutor`。
    - 补齐真实非空闲 `SPEAKING_QUESTION -> StandaloneAgentHost.hardStop() -> IDLE + reset` 测试、真实双线程并发取消测试、全部受阻态播报与静音守卫测试、`LocalAgentRuntime` 双模式全闭环测试、硬件空静音/丢 `FLAG_END` 看门狗/ASR 异常/拒绝续听/轮次上限/多字节 `seq` 与固件 1500ms 复位及控制字节契约测试。
    - 修复后全量门禁与魅族 20 真机复测全绿：`py_compile` 通过；`pytest tests/unit -q` 456/456；Gradle `:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 通过；模板契约 393 passed / 1 skipped；魅族 20 重装 APK 实测 `voice-scope-probe conn=true hasVoice=true ttsAvail=true started=true events=[m=true, u=true, l=true] dailyThird=true devThird=false`、`standalone-demo status=finished steps=7 frames=15 etName="你好，独立助手"`、`56ms` 急停释放。重新勾选全部 AC。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T10:07:40+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t042_code_f001|important|已修|`VoiceDialogCoordinator` 拆分为独立 `asrExecutor` 与 `taskExecutor`，任务运行期 ASR 并发识别取消口令立即触发 `onHardStop()`|`src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:67-75,112,217-237`|
|t042_code_f002|important|已修|`SpeechCoordinator.speak()` 在调用 `engine.stop()` 前推进 `generation`，且 `completeImmediately()` 返回布尔值过滤旧代际 `onError`，消除抢占时误解静音与误报错|`src/app/src/main/java/com/aifei/agent/voice/tts_controller.kt:48-115`|
|t042_code_f003|important|已修|`LocalAgentRuntime` 全部 `STATUS_BLOCKED_GOAL`/`STATUS_BLOCKED_STALE`/`STATUS_BLOCKED_DECISION`/`STATUS_BLOCKED_EXECUTION` 分支与 `runFastPath` 补齐 `feedback.notify(..., FeedbackCategory.ERROR)`|`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:79-185,204-224`|
|t042_code_f004|important|已修|收到 `FLAG_START` 重置 20s 采音看门狗防止丢 `FLAG_END` 永久滞留；`StandaloneAgentHost.handleLinkTransition()` 断连/重连失败调用 `voiceRuntime?.cancelAll()`；`transcribeWav` 增加 `runCatching` 保护|`src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:96-107,196-207`; `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:296-315`|
|t042_code_f005|minor|已修|多轮 `ask_user` 追问将累计上下文 `effectiveGoal` 传入 `onGoalFinished` 并持续累加 `turnCount`，保留全部前序回答|`src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt:125-140,229-236`|
|t042_code_f006|minor|已修|`StandaloneVoiceRuntime.shutdown()` 显式调用 `bleControlExecutor.shutdownNow()` 释放实例级后台线程|`src/app/src/main/java/com/aifei/agent/voice/standalone_voice_runtime.kt:77-81`|
|t042_test_f001|important|已修|`VoiceScopeSettingsUiTest` 改为注入真实 `StandaloneVoiceRuntime` 进入 `SPEAKING_QUESTION` 非空闲态，仅调用 `StandaloneAgentHost.hardStop()` 断言回到 `IDLE`、停止 TTS 并向传输层写出 `reset`|`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:207-212`; `src/app/src/test/java/com/aifei/agent/ui/VoiceScopeSettingsUiTest.kt:105-156`|
|t042_test_f002|important|已修|新增双线程并发用例，长任务阻塞占据 `taskExecutor` 期间并发注入「取消」音频流，断言 `asrExecutor` 立即触发 `onHardStop()`|`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:405-451`|
|t042_test_f003|important|已修|补齐 `STATUS_BLOCKED_EXECUTION`/`STATUS_BLOCKED_STALE`/`RISK_PAUSE` 播报与静音/恢复断言、抢占零报错断言、精确列表断言及 `speakAskUser=false` 验证|`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:230-325`|
|t042_test_f004|important|已修|改为经真实 `LocalAgentRuntime` 闭环验证 `DAILY` 第三方应用执行与 4 类高风险零动作暂停、`DEV_TEST` 第三方应用动作下发前零动作拦截|`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:116-228`|
|t042_test_f005|minor|已修|补齐空静音 `FLAG_START`+`FLAG_END`、丢 `FLAG_END` 看门狗、ASR 异常、`openFollowUpListen()==false`、追问轮次上限、多字节 `seq`/非法版本、设置页 `.performClick()`、固件常规 1500ms 复位及控制字节 `'m'`/`'u'`/`'l'` 契约校验|`src/app/src/test/java/com/aifei/agent/voice/VoiceDialogCoordinatorTest.kt:327-532`; `src/app/src/test/java/com/aifei/agent/ui/VoiceScopeSettingsUiTest.kt:79-80`; `tests/unit/firmware_wake_probe.cpp:138-145`; `tests/unit/test_ble_gatt_uuid_contract.py:47-55`|

### Round 2 (2026-12-03T10:16:02+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t042_code_f007|minor|遗留|非阻断边界细化：动作执行中急停先判 `stop.isStopped()` 与取帧分支对齐，随端侧长链路真机收口一并打磨|p037|
|t042_code_f008|minor|遗留|非阻断并发窗口细化：ASR 网络在途期间遇 `cancelAll()` 按代际跳过延迟回包，随真机语音全链路实测一并打磨|p035|
|t042_test_f006|minor|遗留|非阻断单测覆盖细化：续听态直接取消、8s 无包超时及 `StandaloneVoiceRuntime` FIFO JVM 补充断言，随语音链路联调补齐|p035|

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：AC-001、AC-002、AC-003 及 AC-004 离线中文 TTS 尾音保护 + 烧录固件加密 BLE `'m'`/`'u'`/`'l'` 通道 + 确定性回归部分全部满足；AC-004 中依赖 INMP441 物理硅麦人声唤醒/续答及第三方应用实测按 `t039`/`t043` 约定挂账 `p034`/`p035`/`p037`
- 测试：`py_compile` 通过；`pytest tests/unit -q` 456/456 通过（含固件续听 6000ms/1500ms 复位与语音 GATT UUID/`AudioFlags`/控制字节跨语言契约）；Gradle `:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 通过；模板契约 393 passed / 1 skipped
- 黑盒：ESP32-S3 刷入最新合一固件 `app0`（`0x10000`，Hash verified，保留 NVS 与 13 套唤醒模型）；魅族 20 实测 `d006`（`com.google.android.tts` 9 套本地中文音色、`onDone` 后扬声器排空 109–121ms）、`exec:voice_scope_probe`（`conn=true, hasVoice=true, ttsAvail=true, events=[m=true, u=true, l=true], dailyThird=true, devThird=false`）、`exec:standalone_demo`（强制 `DEV_TEST` 围栏，`status=finished, steps=7, etName="你好，独立助手"`, `56ms` 急停）及 `tests/e2e/test_testapp.py` 11/11 通过
- review：双轴独立复审 Round 2 均 PASS（`reviewed_scope: d869b769287e7fd3`，Round 1 全部 11 条 finding 均已消除，Round 2 0 blocking / 3 minor 挂账 `p035`/`p037`，AC-001..AC-004 全部 `TICK-VALID`）
- AC 判定：见 `task.md` 行内打勾；`[deploy]` AC-004 非麦真机闭环已实测，物理硅麦与第三方真机现场实测透明挂账 `p034`/`p035`/`p037`

### 结果摘要

- 端侧与 ESP32-S3 固件完成语音交互闭环：新增日常（默认全应用开放 + 高风险拦截）/开发测试（锁系统与靶场）双模式围栏、执行步骤默认静音开关、`BleVoiceGatt`/`BleGattTransport` 同连接语音通道与固件 `'l'` 6s 免唤醒续听触发、`SpeechCoordinator` 220ms 尾音防回声保护窗（`d006`）以及 `VoiceDialogCoordinator` 双线程池并发取消急停与多轮追问上下文续跑；3 条 Round 2 minor 发现挂账 `p035`/`p037`。

### 长期文档闭环

- specs_index：已在 [`docs/specs/standalone_voice_assistant.md`](../../specs/standalone_voice_assistant.md) front matter `tasks` 清单登记 `t042`。
- blueprint：已同步更新 [`docs/blueprint/architecture.md`](../../blueprint/architecture.md)、[`docs/blueprint/domain.md`](../../blueprint/domain.md)、[`docs/blueprint/testing.md`](../../blueprint/testing.md) 及 [`docs/handoff.md`](../../handoff.md)。
- spike/finding：魅族 20 离线中文 TTS 可用性与 `onDone` 后 109–121ms 扬声器排空实测结论沉淀于 [`docs/findings/d006_meizu_offline_tts_tail_guard.md`](../../findings/d006_meizu_offline_tts_tail_guard.md)，已被 `SpeechCoordinator`（220ms 保护窗）采纳落地，无需额外后续 task。
