# Task review t050（reviewer_focus: 测试）

- task：`t050_esp32_ble_pairing_window`
- spec：`docs/tasks/t050_esp32_ble_pairing_window/task.md`
- diff_anchor：`6b57bf9e313c6bd07d61481123e563247c744bf1`
- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：1
- reviewed_at：2026-12-03T21:10:26+08:00
    reviewed_scope: df993519fbf69198

## Findings

### t050_test_f001 - `firmware_wake_probe.cpp` 在语音结束后硬编码 `false, false` 代替真实 `VoiceSession` 状态，掩盖 `ENABLE_VOICE=1` 下实体按键解绑永久失效缺陷

- 严重度：critical
- 锚点：AC-003（触发实体按键超长按重置后清除绑定并重开 180 秒配对窗口）；可观测行为缺陷
- 位置：`tests/unit/firmware_wake_probe.cpp:153-168`（联动 `src/firmware/hid_bridge/voice_session.h:13,28,74-80,96`、`src/firmware/hid_bridge/voice_service.h:256-270`、`src/firmware/hid_bridge/pairing_window.h:650-675`）
- 问题：在 `tests/unit/firmware_wake_probe.cpp:153-158` 中，`voice.feed(speech.data(), ...)` 将 `VoiceSession::heardSpeech_` 置为 `true`，随后 `voice.stop(send)` 调用 `VoiceSession::abort()` 结束录音；但 `abort()`（`src/firmware/hid_bridge/voice_session.h:79`）仅调用 `abortAudioSession(ring_, vad_, framer_, recording_)`，从未清零 `heardSpeech_`，且 `VoiceSession::heardSpeech()`（`src/firmware/hid_bridge/voice_session.h:13`）直接返回裸成员变量 `heardSpeech_`。此后 `tests/unit/firmware_wake_probe.cpp:160-168` 停止传入真实的 `voice.recording(), voice.heardSpeech()`，改为硬编码 `pttReset.poll(true, false, false, 60000)` 至 `68020` 从而通过断言。但在实际 `ENABLE_VOICE=1` 生产固件中，`VoiceService::pollButton`（`src/firmware/hid_bridge/voice_service.h:259`）每次轮询都把 `state.stream.recording()` 与 `state.stream.heardSpeech()` 传给 `PairingResetButton::poll`：只要设备开机后完成过一次带人声对话，之后在 BLE 断连（`ready == false`，例如主人手机丢失或换机需要本地按键重置配对）、麦克风未就绪或静音状态下（`VoiceSession::trigger()` 不会执行从而不会清零 `heardSpeech_`）长按 GPIO 7 满 8 秒，`PairingResetButton::poll`（`src/firmware/hid_bridge/pairing_window.h:670-671`）会因残留的 `hasSpeech == true` 锁存 `blockedBySpeech_ = true`，导致 8 秒按键重置永久失效。若将 `tests/unit/firmware_wake_probe.cpp:160-168` 中的 `false, false` 改回真实的 `voice.recording(), voice.heardSpeech()`，第 168 行 `assert(pttReset.poll(..., 68020))` 直接失败。
- 建议：在生产侧确保 `VoiceSession::abort()` 同步清零 `heardSpeech_`（或 `VoiceSession::heardSpeech()` 仅在 `recording_ && heardSpeech_` 时为真），并在 `tests/unit/firmware_wake_probe.cpp:159-168` 中全程传入真实的 `voice.recording(), voice.heardSpeech()` 验证“说话结束后松手再次长按 8 秒（含未重触发录音直接按住的场景）必须成功触发重置”。

### t050_test_f002 - 固件集成测试仅以 `-DENABLE_VOICE=0` 编译，未覆盖生产固件 `VoiceService::pollButton` 与 `consumeUnpairRequest` 物理按键重置接线

- 严重度：important
- 锚点：AC-003（触发实体按键超长按重置）；测试可信「生产逻辑可达」
- 位置：`tests/unit/test_hid_session_firmware.py:60-63,116`、`tests/unit/hid_session/session_cases.cpp:672-728`（联动 `src/firmware/build.sh:32`、`src/firmware/hid_bridge/hid_bridge.ino:732-740`、`src/firmware/hid_bridge/voice_service.h:256-270`）
- 问题：实机合一固件通过 `src/firmware/build.sh:32` 以 `-DENABLE_VOICE=1` 构建，实体按键 8 秒解绑由 `src/firmware/hid_bridge/voice_service.h:256-270`（`VoiceService::pollButton`）检测、中止语音流并置位 `unpairRequested_`，再由主循环 `src/firmware/hid_bridge/hid_bridge.ino:732-735` 调用 `voice.consumeUnpairRequest()` 执行 `performControlledUnpair()`。但 `tests/unit/test_hid_session_firmware.py:60-63`（以及 `tests/unit/test_firmware_ble_touch.py:131`、`tests/unit/test_firmware_sketch.py:40`）仅以 `-DENABLE_VOICE=0` 编译 `hid_bridge.ino`，`pairing_button_long_press_unpairs_and_reopens_window` 仅执行到 `hid_bridge.ino:737` 的 `#else` 分支 `resetButton.poll(..., false, false, millis())`；全仓单测从未编译或调用 `VoiceService::pollButton` 与 `consumeUnpairRequest()`。即使修复 `f001` 的 `heardSpeech_` 残留问题，连接态下按键先触发 `state.stream.trigger(now, send)`、静音等待超时后继续按满 8 秒解绑、以及触发解绑时 `state.stream.abort()` 与 `performControlledUnpair()` 联动的真实 `ENABLE_VOICE=1` 路径仍没有任何自动化验证。
- 建议：为 `VoiceService::pollButton`（或将按键与语音门控决策抽入无 ESP-SR 依赖的纯 C++ 辅助逻辑 / 补齐 `VoiceService` host stub）建立宿主机测试，并在 `session_cases` 级或独立 `VoiceService` 探针中覆盖：已连接+已就绪时纯静音按住 8 秒触发 `consumeUnpairRequest()` 并中止录音、说话期间按住 8 秒被抑制、以及断开重连/无麦状态下直接按住 8 秒触发 `performControlledUnpair()`。

### t050_test_f003 - 缺少 NVS 已存主人冷启动恢复、TCP `unpair` 及客户端 CLI `unpair` 回归用例

- 严重度：minor
- 锚点：AC-002 / AC-003 边界覆盖扩展
- 位置：`tests/unit/hid_session/session_cases.cpp:584-621`、`tests/unit/test_hid_client.py:525-577`
- 问题：`tests/unit/hid_session/session_cases.cpp` 中 5 个配对场景全部以 `Preferences::phone = ""` 冷启动（`tests/unit/hid_session/session_cases.cpp:545,585,623,673,730`），未在集成级验证 `Preferences::phone` 已持久化主人地址时重启 `setup()` 从 NVS 恢复主人锁与豁免回连（仅在 `tests/unit/pairing_window_probe.cpp:597` 单测了 `PairingWindow::begin`）；`pairing_within_180s_binds_owner_and_persists_after_timeout`（`tests/unit/hid_session/session_cases.cpp:616-619`）重连后直调 `runGattCommand` 而未走 `ble_sdk::writeControl` + `hello` 鉴权控制通道；此外 `src/firmware/hid_bridge/hid_bridge.ino:479-482` 新增的 TCP `unpair` 分支与 `scripts/hid_client.py:399,441` 新增的 `unpair` CLI 子命令尚无对应单测。
- 建议：在 `tests/unit/hid_session/session_cases.cpp` 补充 NVS 预置主人冷启动与重连走 `writeControl` 鉴权路径的断言，并在 `wifi_debug` 与 `tests/unit/test_hid_client.py` 中补充 `unpair` 命令执行用例。

### t050_test_f004 - Android 端缺少 `unpair` 失败路径、解绑后重连不发 `reset` 及配对窗文案分支测试

- 严重度：minor
- 锚点：状态查询与客户端受控解绑界面分支覆盖扩展
- 位置：`src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:235-241`、`src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:268-325`
- 问题：`BleHidClientTest.kt:235-241` 仅覆盖 `unpair()` 成功返回 `ok` 的主路径，未覆盖未鉴权/固件返回 `err` 时的异常语义以及 `unpair()` 将 `resetOnReconnect` 置为 `false` 后再次 `connect()` 不再补发 `reset` 的行为；`StandaloneStandbyUiTest.kt:268-325` 仅覆盖 `blePaired == true` 的渲染及点击解绑成功流，未覆盖 `StandaloneAgentHost.unpairPeripheral()` 失败保留错误提示及 `AgentSettingsActivity.kt:159-163` 中「配对窗开放中（剩余 X 秒）」与「未绑定且配对窗已关闭」两条界面渲染分支。
- 建议：补充 `BleHidClient.unpair()` 失败与重连行为单测，以及 `StandaloneStandbyUiTest` 对失败提示与配对窗开放/关闭文案的断言。

## 结论

- 改测方向复核：无（本轮未改坏或迁就既有测试，所有测试文件修改均为新增用例或补充 `BLE.h`/`Preferences.h`/`Arduino.h` 桩方法）。
- 本轮新发现：4 条（critical 1 条、important 1 条、minor 2 条）。
- 未进表的提示：本轮独立复跑 `pytest tests/unit/test_firmware_pairing_window.py tests/unit/test_hid_session_firmware.py tests/unit/test_firmware_dual_mode.py tests/unit/test_firmware_protocol.py tests/unit/test_firmware_wake.py tests/unit/test_firmware_ble_touch.py tests/unit/test_hid_client.py -v`（220 passed）与 `./src/gradlew -p src :app:testDebugUnitTest --tests "com.aifei.agent.bridge.*" --tests "com.aifei.agent.ui.StandaloneStandbyUiTest"`（BUILD SUCCESSFUL），同时验证 `test_firmware_sketch.py`（10 passed）；另建议补齐 `ENABLE_VOICE=1` 用例时一并检查静默按住触发 `trigger()` 后若环境底噪短暂超过 `kSpeechThreshold` 对 8 秒按键解绑的干扰边界。
- 总体判断：存在 1 条 critical 与 1 条 important 阻断项，AC-003 实体按键超长按重置的假绿测试掩盖了 `ENABLE_VOICE=1` 生产路径缺陷且缺少可达验证，判定 FAIL。
- 系统性 follow-up：经只读运行 `.repo_template/scripts/task.py list` 核对（`t001`–`t056`），当前无已建「为 `VoiceService` 补齐 `ENABLE_VOICE=1` 宿主机测试基础设施」task；`f001` 与 `f002` 直接影响本 task 的 AC-003 正确性与可信度，须在本 task 内修复，若需扩展全量 `VoiceService` 捕获循环到集成桩，可另建 follow-up「为合一固件语音服务补齐 ENABLE_VOICE=1 宿主机测试桩」（`firmware-voice-service-host-harness`，非阻断）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_firmware_pairing_window.py`（`unbound_window_lifecycle`、`claim_owner_and_reject_stranger`）、`tests/unit/test_hid_session_firmware.py`（`pairing_window_closes_at_180s_when_unbound`、`pairing_within_180s_binds_owner_and_persists_after_timeout`）、`tests/unit/test_hid_client.py` 与 `HidProtocolTest` 均独立复跑通过，真实覆盖 180 秒前首设备认主、满 180 秒自动关窗、超时后拒连/拒配及 `status` 状态字段回报。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_firmware_pairing_window.py`、`tests/unit/test_hid_session_firmware.py`（`pairing_within_180s_binds_owner_and_persists_after_timeout` 与 `pairing_unauthenticated_unpair_rejected_and_authenticated_unpair_reopens_window`）均独立复跑通过，覆盖主人设备在 180 秒窗口关闭后回连操控与非主人设备在窗口内外被拒连、防覆盖及清理非法 bond。
- AC-003：TICK-VOID，re_verified。GATT 会话未鉴权拒绝与已鉴权 `unpair` 重开窗口已由 `test_firmware_dual_mode.py`、`test_hid_session_firmware.py`、`BleHidClientTest` 与 `StandaloneStandbyUiTest` 复跑验证；但实体按键 8 秒重置在 `tests/unit/firmware_wake_probe.cpp:160-168` 以硬编码 `false, false` 掩盖了 `VoiceSession::heardSpeech()` 未随 `stop()/abort()` 清零的实机失效缺陷（`f001`），且 `tests/unit/test_hid_session_firmware.py` 仅以 `-DENABLE_VOICE=0` 编译，未触达生产构建 `ENABLE_VOICE=1` 的 `VoiceService::pollButton` 与 `consumeUnpairRequest` 接线（`f002`）。
- AC-004：TICK-VALID，trust_prior。依赖 ESP32-S3 实体板蓝牙协议栈与魅族 20 真机系统配对交互，依 `docs/tasks/t050_esp32_ble_pairing_window/progress.md` 记录的单板与魅族 20 实测证据（通电窗口配对状态、433 秒超窗重连与 GATT `unpair` 后重配恢复控制闭环）予以采信。

coverage = 3/4

verdict: FAIL

## Round 2 (2026-12-03T22:02:52+08:00)

- diff_anchor：`6b57bf9e313c6bd07d61481123e563247c744bf1`
- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：2
- reviewed_at：2026-12-03T22:02:52+08:00
    reviewed_scope: 8ba552f906cb858f

### 本轮 Findings

#### t050_test_f005 - `pairing_voice_service_button_unpair_respects_speech_and_resets_after_abort` 在 `loop()` 消费标志后调用 `consumeUnpairRequest()` 形成冗余恒真断言

- 严重度：minor
- 锚点：测试结构清理（`tests/unit/hid_session/session_cases.cpp:893-895`）
- 位置：`tests/unit/hid_session/session_cases.cpp:893-895`（联动 `src/firmware/hid_bridge/hid_bridge.ino:738-740`、`src/firmware/hid_bridge/voice_service.h:58`）
- 问题：`tests/unit/hid_session/session_cases.cpp:893` 先调用了 `loop()`，而 `hid_bridge.ino:738-740` 在 `#if ENABLE_VOICE` 下会执行 `if (voice.consumeUnpairRequest()) performControlledUnpair();` 并通过 `unpairRequested_.exchange(false)` 将标志清零；因此紧随其后的第 894 行 `CHECK(!voice.consumeUnpairRequest());` 在任何情况下都会读到 `false`。虽然第 895 行 `CHECK(bleHid.paired());` 仍能拦截误解绑使该场景保持有效，但第 894 行本身无法独立验证 `captureStep()` 是否置位了 `unpairRequested_`。
- 建议：若需直接断言 `pollButton` 未置位请求标志，可在调用 `loop()` 之前检查（或增加只读查询），否则可移除冗余的第 894 行并保留第 895 行 `CHECK(bleHid.paired())`（及补充 `CHECK(Preferences::phone == phone)`）。

### Round 2 结论

- 前轮 finding 复核：
    - `t050_test_f001`（critical）：**已消除**。`src/firmware/hid_bridge/voice_session.h:13,79-83` 已在 `VoiceSession::abort()` 中清零 `heardSpeech_` 与 `speechWaitMs_` 并限定 `heardSpeech()` 仅在 `recording_` 为真时返回；`tests/unit/firmware_wake_probe.cpp:154-170` 已移除硬编码 `false, false`，全程传入真实的 `voice.recording(), voice.heardSpeech()` 验证“按住说话触发录音 → `stop()` 后状态归零 → 断连/无重新 `trigger` 直接按住 7999ms 不触发、8000ms 触发重置”。
    - `t050_test_f002`（important）：**已消除**。`src/firmware/hid_bridge/voice_service.h:258-319` 已公开 `pollButton` / `processFrame` / `captureStep`，`tests/unit/test_hid_session_firmware.py:71,133-146` 新增 `voice_prod`（`-DENABLE_VOICE=1 -DARDUINO_RUNNING_CORE=1`）构建矩阵，使全部 `UNIFIED_GATT_CASES`（含 `pairing_button_long_press_unpairs_and_reopens_window` 经 `stepBoard()`）及新增 `pairing_voice_service_button_unpair_respects_speech_and_resets_after_abort`（`tests/unit/hid_session/session_cases.cpp:859-955`）均在真实 `ENABLE_VOICE=1` 生产路径下编译运行，完整覆盖 `VoiceService::captureStep` → `pollButton` → `processFrame` → `syncLink` → `consumeUnpairRequest` → `performControlledUnpair()` 闭环（包含带人声抑制、断连中止后 8s 解绑及纯静音等待超时后 8s 解绑）。
    - `t050_test_f003`（minor）：**已消除**。`tests/unit/hid_session/session_cases.cpp:777-838,1160-1183` 新增 `pairing_restores_persisted_owner_across_reboot_and_uses_authenticated_control`（验证 NVS 预置主人冷启动 `setup()` 恢复、绕过 `onSecurityRequest` 时 `onIdentity` 仍拒连并清理非法 bond、以及 `ble_sdk::writeControl` `hello` 鉴权操控与 `unpair`）、`pairing_unpair_persistence_failure_reports_error_and_keeps_owner` 与 `wifi_debug` 下的 `tcp_unpair_clears_owner_and_reports_clear_failure`；`tests/unit/test_hid_client.py:860-882` 新增 `test_cli_unpair_sends_authenticated_unpair_command` 覆盖 CLI `unpair` 子命令。
    - `t050_test_f004`（minor）：**已消除**。`src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:248-262` 新增 `unpair throws and restores reset on reconnect when firmware returns error` 覆盖固件返回 `err unpair failed` 时保留 `resetOnReconnect` 行为；`src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:327-412` 新增配对窗开放倒计时（`配对窗开放中（剩余 120 秒）`）、未绑定且配对窗已关闭文案与 `unpair` 失败保留连接及错误提示断言。
- 新增 `BleHidClient` 空闲重鉴权与跨核时间差用例复核：
    - `src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:264-312` 新增 3 条单测（`unpair re-authenticates once when firmware idle session times out with err auth`、`in-gesture command refuses silent re-auth on err auth and marks disconnected`、`persistent err auth fails after single re-auth attempt without looping`），均真实经由 `BleHidClient` 与 `HidProtocol` 生产逻辑断言（其中第 1 条专门以 `maxPending = 1` 验证重试前释放 `pending` 队列槽位），未 mock 被测逻辑或弱化断言。
    - `tests/unit/hid_session/session_cases.cpp:839-857` 新增 `pairing_handshake_timestamp_underflow_does_not_drop_connection` 覆盖跨核 `millis()` 负时间差不误断与满 10 秒超时断开。
- 改测方向复核：无（本轮修复未修改或弱化既有测试预期，全部为针对 Round 1 缺陷的真实行为修复与新增回归用例）。
- 本轮新发现：1 条（minor 1 条；critical 0 条，important 0 条）。
- 未进表的提示：
    - 本轮独立复跑 `pytest tests/unit/test_firmware_pairing_window.py tests/unit/test_hid_session_firmware.py tests/unit/test_firmware_wake.py tests/unit/test_hid_client.py tests/unit/test_firmware_dual_mode.py tests/unit/test_firmware_ble_touch.py tests/unit/test_firmware_sketch.py tests/unit/test_firmware_protocol.py -v` 全部 254 项通过；独立复跑 `./src/gradlew -p src :app:testDebugUnitTest --tests "com.aifei.agent.bridge.*" --tests "com.aifei.agent.ui.StandaloneStandbyUiTest"` 构建并运行通过（`BleHidClientTest` 13 项、`HidProtocolTest` 6 项、`StandaloneStandbyUiTest` 7 项，共 26 项 0 失败 0 跳过）。
    - 可选覆盖扩展：`BleHidClient.authenticateSession(expectedAuthEpoch)`（`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:70-75`）对多线程并发遇到 `err auth` 仅触发一次重握手的防重入保护目前暂无并发单测，后续如需强化客户端并发健壮性可补一条双线程竞态用例。
- 总体判断：Round 1 全部 4 条 finding 均已在代码与测试侧真实消除，仅余 1 条测试结构清理类 `minor` 提示，全部 4 条 AC 均有可信证据支撑，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_firmware_pairing_window.py`（4 项）、`tests/unit/test_hid_session_firmware.py`（`prod` / `voice_prod` / `wifi_debug` 三构建下的 `pairing_window_closes_at_180s_when_unbound`、`pairing_within_180s_binds_owner_and_persists_after_timeout`、`pairing_recovers_dropped_advertising_and_unpair_stays_discoverable`）、`tests/unit/test_hid_client.py` 与 `HidProtocolTest` 均独立复跑通过，真实覆盖未绑定 180 秒配对窗口倒计时、首设备加密认主、满 180 秒自动关窗停播拒连及 `status` 字段回报。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_firmware_pairing_window.py`、`tests/unit/test_hid_session_firmware.py`（三构建下的 `pairing_within_180s_binds_owner_and_persists_after_timeout`、`pairing_restores_persisted_owner_across_reboot_and_uses_authenticated_control`、`pairing_handshake_timestamp_underflow_does_not_drop_connection`）均独立复跑通过，真实覆盖冷启动 NVS 主人恢复、180 秒窗口关闭后主人加密回连操控以及非主人设备在 `onSecurityRequest` 跳过场景下仍被 `onIdentity` 拒绝并清理非法 bond。
- AC-003：TICK-VALID，re_verified。`tests/unit/test_firmware_wake.py`（`tests/unit/firmware_wake_probe.cpp:148-170` 已传入真实 `voice.recording(), voice.heardSpeech()`）、`tests/unit/test_hid_session_firmware.py`（含 `-DENABLE_VOICE=1` `voice_prod` 下的 `pairing_button_long_press_unpairs_and_reopens_window`、`pairing_voice_service_button_unpair_respects_speech_and_resets_after_abort` 与 `pairing_unauthenticated_unpair_rejected_and_authenticated_unpair_reopens_window` 等）、`tests/unit/test_firmware_dual_mode.py`、`tests/unit/test_hid_client.py`、`BleHidClientTest` 与 `StandaloneStandbyUiTest` 均独立复跑通过，完整验证未鉴权 `unpair` 拒绝、已鉴权 GATT/TCP `unpair` 与 `ENABLE_VOICE=1` 下 8 秒按键重置清除绑定、释放输入并重开 180 秒窗允许新设备配对。
- AC-004：TICK-VALID，trust_prior。依赖 ESP32-S3 实体开发板蓝牙协议栈广播/加密行为与魅族 20 真机系统配对交互，依 `docs/tasks/t050_esp32_ble_pairing_window/progress.md` Round 2 实机复验记录（保 NVS 重刷恢复主人直连 `HOGP connection state=2`、超 10 秒空闲窗设置页点击解绑经单次重鉴权成功重开 180 秒窗并重配恢复控制闭环，以及 `test_testapp.py` 11/11 通过）予以采信。

coverage = 3/4

verdict: PASS

## Round 3 (2026-12-03T22:33:30+08:00)

- diff_anchor：`6b57bf9e313c6bd07d61481123e563247c744bf1`
- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：3
- reviewed_at：2026-12-03T22:33:30+08:00

reviewed_scope: b24c512d50563ae7

### 本轮 Findings

#### t050_test_f006 - `concurrent err auth performs single re-hello and retries cleanly` 使用固定 `Thread.sleep(50)` 协调线程，存在高负载下跳过并发 `err auth` 竞争窗口的竞态

- 严重度：minor
- 锚点：测试并发同步健壮性（`src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:358-401`）
- 位置：`src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:358-401`
- 问题：该用例在主线程等待 `firstPingHitErrAuth.await(2, TimeUnit.SECONDS)` 后仅执行 `Thread.sleep(50)` 即调用 `releaseHello.countDown()`（放行第 2 次 `"hello test-token"` 并将 `reauthComplete` 置为 `true`），且未断言线程 `t2` 确实在 `reauthComplete = true` 之前收到 `"err auth"`。若测试宿主机发生线程调度抖动导致 `t2` 延迟超过 50ms 才执行 `client.send("ping")`，`t2` 将直接收到 `"2 ok"` 而未进入 `authenticateSession()` 的 `authLock` 排队与 `authEpoch` 去重分支，测试仍会以 `t1/t2 == "ok"` 和 `transport.hellos == 2` 通过。
- 建议：移除 `Thread.sleep(50)`，改为在 `transport.write` 命中 `"err auth"` 时递减一个 `CountDownLatch(2)`（或等待两笔原始 `"ping"` 均已发出且命中 `"err auth"`）后再释放 `releaseHello`，并断言两线程均触发过重鉴权前窗口（`writes` 包含两次前置 `ping` 后仅有 2 次 `hello`）。

### Round 3 结论

- 前轮 finding 复核：
    - `t050_test_f005`（minor）：**已消除**。`tests/unit/hid_session/session_cases.cpp:923-929`（原 Round 2 行号 `893-895` 因前文新增用例顺移）已删除 `loop()` 消费请求后冗余恒真的 `CHECK(!voice.consumeUnpairRequest())`，完整保留 `CHECK(bleHid.paired())`、`CHECK(Preferences::phone == phone)` 与 `CHECK(!bleHid.pairingWindowOpen())` 状态结果断言，且第 `930-961` 行紧接着验证断连清零 `heardSpeech_` 后再次长按 7995ms 未解绑、8005ms 成功解绑并清空 NVS 主人记录。
- 针对 `t050_code_f006` / `t050_code_f007` 新增用例质量核查：
    - `pairing_unpair_disconnect_during_nvs_clear_still_finishes_cleanup`（`tests/unit/hid_session/session_cases.cpp:841-870`、桩扩展 `tests/unit/hid_session/BLE.h:67,75-80` 与 `tests/unit/hid_session/arduino_stubs.h:195,214`、`tests/unit/test_hid_session_firmware.py:131`）：**有效且未弱化**。通过 `Preferences::on_clear` 在 NVS `"phone"` 刚擦除瞬间设置 `ble_sdk::disconnect_on_conn_info = true`，令 `hid_bridge.ino:785` 下一条 `bleHid.ownerLink()` 调用 `server_.getConnInfo()` 时真实触发断链并进入 `stillConnected == false` 分支；断言验证 `ble_sdk::control_replies.size() == repliesBefore`（未在断链后回发无效 reply）、NVS 已空、`!bleHid.paired()`、`bleHid.pairingWindowOpen()`、`bleHid.pairingWindowRemainingSec() == 180`、旧 bond 清空、广播重启与 `ownerLink() == 0`，且在 `prod` / `voice_prod`（`-DENABLE_VOICE=1`）/ `wifi_debug` 全部三个固件构建变体下通过。
    - `silent re-auth keeps connected true during handshake and cancels if emergencyStop intervenes`（`src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:314-355`）：**有效且未弱化**。利用 `helloStarted` 与 `allowHelloFinish` 两个 `CountDownLatch` 精确卡住第 2 次 `"hello"` 往返窗口，实测握手途中 `client.connected == true`（无状态抖动），随后在握手完成前并发执行 `client.emergencyStop()` 并校验 `pingTask` 失败且 `transport.writes` 精确为 `["hello test-token", "1 ping", "hello test-token", "2 reset"]`（未在急停后重发 `"1 ping"`）。
    - `concurrent err auth performs single re-hello and retries cleanly`（`src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:357-401`）：真实并发启动双线程校验 `authLock` + `authEpoch` 单次重握手去重与重试返回 `"ok"`，存在 1 项 `Thread.sleep(50)` 同步竞态可加固（见 `t050_test_f006`，`minor`）。
- 改测方向复核：无（本轮仅移除 1 处冗余恒真断言 `t050_test_f005` 并新增 3 项针对并发/断链边界的回归用例，无迁就实现的改测或弱化断言）。
- 本轮新发现：1 条（minor 1 条；critical 0 条，important 0 条）。
- 未进表的提示：
    - 本轮独立复跑 `pytest tests/unit/test_hid_session_firmware.py tests/unit/test_firmware_pairing_window.py tests/unit/test_firmware_wake.py tests/unit/test_hid_client.py tests/unit/test_firmware_dual_mode.py tests/unit/test_firmware_ble_touch.py tests/unit/test_firmware_sketch.py tests/unit/test_firmware_protocol.py -v` 全部 257 项通过（0 失败 0 跳过）；独立使用 `--rerun-tasks` 复跑 `./src/gradlew -p src :app:testDebugUnitTest --rerun-tasks --tests "com.aifei.agent.bridge.*" --tests "com.aifei.agent.ui.StandaloneStandbyUiTest"` 构建并执行通过（`BleHidClientTest` 15 项、`HidProtocolTest` 6 项、`StandaloneStandbyUiTest` 7 项，共 28 项 0 失败 0 跳过）。
    - 可选覆盖扩展：`BleHidClient.authenticateSession` 中将 `authEpoch++` 后移至 `if (needsReset) send("reset", ...)` 成功之后（`t050_code_f007` 第 2 点修复）目前尚未单独构造 `needsReset = true` 时 `"reset"` 超时/失败后并发重试仍会补发 `"reset"` 的单测，可在后续顺手补齐。
- 总体判断：前轮 `t050_test_f005` 已真实消除，针对 `t050_code_f006` / `t050_code_f007` 新增的断链清尾与并发/急停用例均有效触达生产逻辑且复跑全部通过，本轮仅发现 1 条非阻断级 `minor` 并发同步加固建议，全部 4 条 AC 均有可靠依据，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_firmware_pairing_window.py`（4 项）、`tests/unit/test_hid_session_firmware.py`（`prod` / `voice_prod` / `wifi_debug` 三构建下的 `pairing_window_closes_at_180s_when_unbound`、`pairing_within_180s_binds_owner_and_persists_after_timeout`、`pairing_recovers_dropped_advertising_and_unpair_stays_discoverable`）、`tests/unit/test_hid_client.py` 与 `HidProtocolTest`（6 项）均独立复跑通过，真实覆盖未绑定 180 秒配对窗口倒计时、首设备加密认主、满 180 秒自动关窗停播拒连及 `status` 字段回报。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_firmware_pairing_window.py`、`tests/unit/test_hid_session_firmware.py`（三构建下的 `pairing_within_180s_binds_owner_and_persists_after_timeout`、`pairing_restores_persisted_owner_across_reboot_and_uses_authenticated_control`、`pairing_handshake_timestamp_underflow_does_not_drop_connection`）及 `BleHidClientTest`（含新增无感重鉴权期间状态保持与急停拦截单测）均独立复跑通过，真实覆盖冷启动 NVS 主人恢复、180 秒窗口关闭后主人加密回连操控、跨核时差不误断以及非主人设备在 `onSecurityRequest` 跳过场景下仍被 `onIdentity` 拒绝并清理非法 bond。
- AC-003：TICK-VALID，re_verified。`tests/unit/test_firmware_wake.py`（`tests/unit/firmware_wake_probe.cpp:148-170` 传入真实 `voice.recording(), voice.heardSpeech()`）、`tests/unit/test_hid_session_firmware.py`（含 `-DENABLE_VOICE=1` `voice_prod` 下的 `pairing_button_long_press_unpairs_and_reopens_window`、`pairing_voice_service_button_unpair_respects_speech_and_resets_after_abort`、`pairing_unauthenticated_unpair_rejected_and_authenticated_unpair_reopens_window` 与新增 `pairing_unpair_disconnect_during_nvs_clear_still_finishes_cleanup`）、`tests/unit/test_firmware_dual_mode.py`、`tests/unit/test_hid_client.py`、`BleHidClientTest`（15 项）与 `StandaloneStandbyUiTest`（7 项）均独立复跑通过，完整验证未鉴权 `unpair` 拒绝、已鉴权 GATT/TCP `unpair`（含 NVS 擦除瞬间断链清尾）与 `ENABLE_VOICE=1` 下 8 秒按键重置清除绑定、释放输入并重开 180 秒窗允许新设备配对。
- AC-004：TICK-VALID，trust_prior。依赖 ESP32-S3 实体开发板蓝牙协议栈广播/加密行为与魅族 20 真机系统配对交互，依 `docs/tasks/t050_esp32_ble_pairing_window/progress.md` 终版实机复验记录（全盘 16 MiB 备份校验 `preserve-nvs` 刷机及魅族 20 重装 `app-debug.apk` 后复验保留 NVS 自动直连 `HOGP connection state=2`、超 10 秒空闲 `unpair`、蓝牙重配对及黑盒 `test_testapp.py` 11/11 通过）予以采信。

coverage = 3/4

verdict: PASS

## Round 4 (2026-12-03T22:45:35+08:00)

- diff_anchor：`6b57bf9e313c6bd07d61481123e563247c744bf1`
- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：4
- reviewed_at：2026-12-03T22:45:35+08:00

reviewed_scope: 81bdac79a06a4747

### 本轮 Findings

无（零 finding；Round 3 遗留的 `t050_test_f006` 已彻底消除，新增 `failed reset during reconnect preserves resetOnReconnect for next connect` 用例有效且未弱化断言）。

### Round 4 结论

- 前轮 finding 复核：
    - `t050_test_f006`（minor）：**已消除**。`src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:357-398` 已移除 `Thread.sleep(50)` 固定等待，改为在 `transport.write` 命中 `"ping" && !reauthComplete` 时对 `bothHitErrAuth = CountDownLatch(2)` 递减并返回 `"err auth"`，主线程经 `bothHitErrAuth.await(2, TimeUnit.SECONDS)` 确认两路并发请求均已先进入 `err auth` 竞争窗口后才释放 `releaseHello.countDown()` 放行第 2 次 `"hello test-token"` 与置位 `reauthComplete = true`；同时对 `writes.add` 与 `++hellos` 加 `synchronized(writes)` 消除并发容器/计数竞态，最终严格断言两路返回 `"ok"`、`transport.hellos == 2` 及 `transport.writes.count { it.endsWith("ping") } == 4`（2 次初始失败 + 2 次重放成功），同步机制确定可靠且断言强度优于前版。
- 新增测试用例核查：
    - `failed reset during reconnect preserves resetOnReconnect for next connect`（`src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:400-427`）：**有效且未弱化**。在 `client.onDisconnected()` 后通过 `transport.rawReplies["1 reset"] = "err auth"` 使首次 `client.connect()` 内 `needsReset` 分支的 `send("reset", ..., allowReauth = false)` 抛出 `HidLinkException`，验证异常中断后 `!client.connected`；随后移除故障注入再次调用 `client.connect()`，以精确列表 `assertEquals(listOf("hello test-token", "hello test-token", "1 reset", "hello test-token", "2 reset"), transport.writes)` 与 `assertTrue(client.connected)` 验证 `BleHidClient.authenticateSession` 在 `reset` 失败时未误清除 `resetOnReconnect` 并在下次重连成功补发复位，直接触达 `src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:105-115` 生产路径且未 mock 被测逻辑。
- 改测方向复核：无（本轮仅修复 `t050_test_f006` 线程同步竞态并新增 1 条断连复位失败回归用例，全量 diff 无迁就实现的改测、恒真断言、注释/跳过测试或弱化断言等危险模式）。
- 本轮新发现：0 条（critical 0 条，important 0 条，minor 0 条）。
- 未进表的提示：
    - 本轮独立复跑 `pytest tests/unit/test_hid_session_firmware.py tests/unit/test_firmware_pairing_window.py tests/unit/test_firmware_wake.py tests/unit/test_hid_client.py tests/unit/test_firmware_dual_mode.py tests/unit/test_firmware_ble_touch.py tests/unit/test_firmware_sketch.py tests/unit/test_firmware_protocol.py -v` 全部 257 项通过（0 失败 0 跳过）。
    - 本轮独立使用 `--rerun-tasks` 复跑 `JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home" ANDROID_HOME="/opt/homebrew/share/android-commandlinetools" ./src/gradlew -p src :app:testDebugUnitTest --rerun-tasks --tests "com.aifei.agent.bridge.*" --tests "com.aifei.agent.ui.StandaloneStandbyUiTest"` 构建并执行通过（`30 actionable tasks: 30 executed`，`BleHidClientTest` 16 项、`HidProtocolTest` 6 项、`StandaloneStandbyUiTest` 7 项，共 29 项 0 失败 0 跳过）。
- 总体判断：Round 3 遗留的 `t050_test_f006` 已彻底消除，新增回归用例有效触达生产逻辑且独立复跑门禁全数通过，本轮零新 finding，全部 4 条 AC 均成立，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_firmware_pairing_window.py`（4 项）、`tests/unit/test_hid_session_firmware.py`（`prod` / `voice_prod` / `wifi_debug` 三构建下的 `pairing_window_closes_at_180s_when_unbound`、`pairing_within_180s_binds_owner_and_persists_after_timeout`、`pairing_recovers_dropped_advertising_and_unpair_stays_discoverable`）、`tests/unit/test_hid_client.py` 与 `HidProtocolTest`（6 项）均本轮独立复跑通过，真实覆盖未绑定 180 秒配对窗口倒计时、首设备加密认主、满 180 秒自动关窗停播拒连及 `status` 字段回报。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_firmware_pairing_window.py`、`tests/unit/test_hid_session_firmware.py`（三构建下的 `pairing_within_180s_binds_owner_and_persists_after_timeout`、`pairing_restores_persisted_owner_across_reboot_and_uses_authenticated_control`、`pairing_handshake_timestamp_underflow_does_not_drop_connection`）及 `BleHidClientTest`（16 项，含确定性双线程 `CountDownLatch(2)` 并发重鉴权与 `reset` 失败保留 `resetOnReconnect` 回归用例）均本轮独立复跑通过，真实覆盖冷启动 NVS 主人恢复、180 秒窗口关闭后主人加密回连操控、跨核时差不误断、客户端无感重鉴权并发与断连复位恢复，以及非主人设备在 `onSecurityRequest` 跳过场景下仍被 `onIdentity` 拒绝并清理非法 bond。
- AC-003：TICK-VALID，re_verified。`tests/unit/test_firmware_wake.py`（`tests/unit/firmware_wake_probe.cpp:148-170` 传入真实 `voice.recording(), voice.heardSpeech()`）、`tests/unit/test_hid_session_firmware.py`（含 `-DENABLE_VOICE=1` `voice_prod` 下的 `pairing_button_long_press_unpairs_and_reopens_window`、`pairing_voice_service_button_unpair_respects_speech_and_resets_after_abort`、`pairing_unauthenticated_unpair_rejected_and_authenticated_unpair_reopens_window` 与 `pairing_unpair_disconnect_during_nvs_clear_still_finishes_cleanup`）、`tests/unit/test_firmware_dual_mode.py`、`tests/unit/test_hid_client.py`、`BleHidClientTest`（16 项）与 `StandaloneStandbyUiTest`（7 项）均本轮独立复跑通过，完整验证未鉴权 `unpair` 拒绝、已鉴权 GATT/TCP `unpair`（含 NVS 擦除瞬间断链清尾）与 `ENABLE_VOICE=1` 下 8 秒按键重置清除绑定、释放输入并重开 180 秒窗允许新设备配对。
- AC-004：TICK-VALID，trust_prior。依赖 ESP32-S3 实体开发板蓝牙协议栈广播/加密行为与魅族 20 真机系统配对交互，依 `docs/tasks/t050_esp32_ble_pairing_window/progress.md` 终版实机复验记录（全盘 16 MiB 备份校验 `preserve-nvs` 刷机及魅族 20 重装 `app-debug.apk` 后复验保留 NVS 自动直连 `HOGP connection state=2`、超 10 秒空闲 `unpair`、蓝牙重配对及黑盒 `test_testapp.py` 11/11 通过）予以采信。

coverage = 3/4

verdict: PASS
