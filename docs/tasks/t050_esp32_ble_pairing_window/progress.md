---
tid: "t050"
slug: "esp32_ble_pairing_window"
title: "外设通电限时蓝牙配对安全窗与重绑定机制"
status: "done"
branch: "t050_esp32_ble_pairing_window"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "6b57bf9e313c6bd07d61481123e563247c744bf1"
spec_source_sha: "6b57bf9e313c6bd07d61481123e563247c744bf1"
depends_on: ""
conflicts_with: ""
note: "借鉴竞品经验：刚通电前3分钟开放新手机配对，超时锁死仅认主人手机，支持受控重开配对窗"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 固件侧：新增纯 C++ 策略头 `src/firmware/hid_bridge/pairing_window.h`（`aifei::PairingWindow` 180 秒配对窗与 32 位 `millis()` 回绕安全比较、`aifei::PairingResetButton` 20ms 消抖 + 8000ms 长按阈值 + 录音/说话抑制 + 松手防误触发）；在 `protocol.h` 新增 `Kind::kUnpair`（`unpair`）；在 `ble_hid.h` 将 `PairingWindow` 与 `Preferences` `"phone"`、NimBLE `deleteBond`/`deleteAllBonds` 集成，在 `service()` 统一驱动超时关窗、非主人强制清理与广播断线自恢复（避免在 `onDisconnect` GAP 回调内重复抢占启动）；在 `hid_bridge.ino`、`voice_service.h`、`voice_session.h` 打通 `status` 新增字段（`ble_paired`、`pairing_window_open`、`pairing_window_remaining_sec`）、GATT/TCP 已鉴权 `unpair`（先回发 reply 后延迟 60ms 释放输入、清 NVS 与 bond 并重开 180s 窗）及空闲 8 秒物理按键重置。
- 客户端与 App 侧：`scripts/hid_client.py` 与 Android 端 `hid_protocol.kt` / `ble_hid_client.kt` / `peripheral_actuator.kt` / `standalone_agent_host.kt` / `AgentSettingsActivity.kt` / `activity_agent_settings.xml` 校验并解析可选配对窗字段，暴露 `unpair` 命令与设置页解绑按钮；`BleHidClient.send()` 新增针对空闲 10 秒 GATT 会话超时的非手势单次无感重鉴权恢复（`authenticateSession` + `authEpoch` 并发防重，手势中途 `sendInGesture` 拒绝静默续签并立即失效会话）。
- Round 1 缺陷修复与二轮实机复验：
    - 修复 `VoiceSession::abort()` 未清零 `heardSpeech_` 缺陷（`voice_session.h:13,79-85`），暴露 `VoiceService::pollButton`（`voice_service.h:256-270`），并在 `tests/unit/test_hid_session_firmware.py` 启用 `-DENABLE_VOICE=1`（`voice_prod`）验证语音停录/断连后的 8 秒按键重置闭环；
    - 修复 `BleHid::onConnect()`/`service()` 跨核 `uint32_t` 下溢竞态（`memory_order_release`/`acquire` + 后置采样 + 有符号时间差），拆分 `clearStoredOwner()` / `finishUnpair()` 先验证 NVS 擦除成功再回复 `"ok"`（失败返回 `err unpair failed`），补充 `src/firmware/hid_bridge/README.md` 协议文档；
    - 重新编译合一固件（`./src/firmware/build.sh`）并经全盘 16 MiB 备份校验（`nvs_compatible=true`）以 `preserve-nvs` 刷入 ESP32-S3：断电重刷后自动保留旧主人并恢复 `HOGP connection state=2` 加密直连；魅族 20 打开设置页等待超 10 秒空闲窗后点击「解除外设绑定并重开配对窗」，经单次重鉴权成功重开 180 秒配对窗并重配对恢复控制。
- Round 2 边界加固与终版实机复验：
    - 修复 GATT `unpair` 已擦除 NVS 后回包前瞬时断链未走 `finishUnpair()` 的事务分支遗漏（`hid_bridge.ino:784-797`），并在 `arduino_stubs.h` / `BLE.h` / `session_cases.cpp` 补齐真实断链清尾验证及移除 `consumeUnpairRequest()` 冗余断言；
    - 修复 `BleHidClient.authenticateSession()` 在 `err auth` 静默重鉴权期间提前清零 `authenticated` 的状态抖动、后移 `authEpoch++` 至 `needsReset` 完成之后、校验 `stopEpoch` 防止急停后重发普通指令，并补充双线程防抖与急停拦截单测；
    - 终版固件（1193952 bytes）经全盘 16 MiB 备份校验 `preserve-nvs` 刷机、魅族 20 重装 `app-debug.apk` 后复验保留 NVS 自动直连（`HOGP connection state=2`）、超 10s 空闲 `unpair`、蓝牙重配对及黑盒门禁全部通过。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T21:14:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t050_code_f001|important|已修|在 `VoiceSession::abort()` 同步清零 `heardSpeech_` 与 `speechWaitMs_` 并限定 `heardSpeech()` 仅在录音中有效，且恢复 `firmware_wake_probe.cpp` 传入真实状态|src/firmware/hid_bridge/voice_session.h:13,79-85; tests/unit/firmware_wake_probe.cpp:154-169|
|t050_code_f002|important|已修|在 `onConnect`/`service` 使用 release/acquire 发布 `handshakeStarted_` 与 `peer_`，后置取样 `handshakeNow` 并以有符号差值判定 10s 超时，新增回归用例防回退|src/firmware/hid_bridge/ble_hid.h:53-56,237-245; tests/unit/hid_session/session_cases.cpp:839-857|
|t050_code_f003|minor|已修|明确注释 NimBLE 不触发 `onSecurityRequest`、由 `onIdentity` + `pruneUnauthorizedBonds` 强制执行主人锁，并补充绕过 `onSecurityRequest` 的测试场景|src/firmware/hid_bridge/ble_hid.h:34-40; tests/unit/hid_session/session_cases.cpp:785-816|
|t050_code_f004|minor|已修|同步更新固件 `README.md` 的 180 秒配对窗、GPIO 7 8s 按键重置、`unpair` 命令及 `status` 配对字段说明|src/firmware/hid_bridge/README.md|
|t050_code_f005|minor|已修|拆分 `BleHid::clearStoredOwner()` 与 `finishUnpair()`，GATT/TCP `unpair` 先检查 NVS 清除结果失败返回 `err unpair failed`，成功后延时断连重开窗|src/firmware/hid_bridge/ble_hid.h:264-304; src/firmware/hid_bridge/hid_bridge.ino:475-477,615-618,677-682,784-792|
|t050_test_f001|critical|已修|移除 `firmware_wake_probe.cpp` 中的硬编码 `false, false`，全程传入 `voice.recording(), voice.heardSpeech()` 验证说话停录与断连后 8 秒按键重置|tests/unit/firmware_wake_probe.cpp:154-170|
|t050_test_f002|important|已修|暴露 `VoiceService::pollButton` 与 `captureStep`，在 `test_hid_session_firmware.py` 新增 `-DENABLE_VOICE=1`（`voice_prod`）集成测试覆盖说话抑制、停录清零与 8 秒解绑|src/firmware/hid_bridge/voice_service.h:256-272; tests/unit/hid_session/session_cases.cpp:859-955; tests/unit/test_hid_session_firmware.py|
|t050_test_f003|minor|已修|补充持久化主人 NVS 重启 `setup()`、陌生人走真实 `writeControl` 拒绝、`err unpair failed` 与 TCP/CLI `unpair` 回归用例|tests/unit/hid_session/session_cases.cpp:777-838,1160-1183; tests/unit/test_hid_client.py|
|t050_test_f004|minor|已修|补充 `BleHidClient.unpair()` 失败与空闲 `err auth` 无感重鉴权用例及 `StandaloneStandbyUiTest` 错误/配对窗倒计时文案覆盖|src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:234-312; src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:327-412|

### Round 2 (2026-12-03T22:07:03+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t050_code_f006|minor|已修|在 GATT `unpair` 分支确保一旦 `clearStoredOwner()` 返回 `"ok"` 即使回包前链路断开也必须执行 `finishUnpair()` 与 `resetControlAfterUnpair()`，并新增断链清尾集成用例|src/firmware/hid_bridge/hid_bridge.ino:784-797; tests/unit/hid_session/session_cases.cpp:841-868|
|t050_code_f007|minor|已修|静默重鉴权不再提前清零 `authenticated`，后移 `authEpoch++` 至 `needsReset` 成功后并按捕获 `stopEpoch` 阻断急停后重发，新增并发与急停并发单测|src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:68-156; src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:314-403|
|t050_test_f005|minor|已修|移除 `loop()` 消费后冗余恒真 `!voice.consumeUnpairRequest()` 断言，保留主人未解绑与 NVS 未清空校验|tests/unit/hid_session/session_cases.cpp:923-929|

### Round 3 (2026-12-03T22:33:30+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t050_test_f006|minor|已修|移除 `Thread.sleep(50)`，改为 `CountDownLatch(2)` 精确等待两路并发均命中 `err auth` 后再放行重握手，并补齐重连 `reset` 失败保留 `resetOnReconnect` 单测|src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:357-427|

### Round 4 (2026-12-03T22:47:10+08:00)

Round 4 零 finding

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`pytest tests/unit -q`（513 passed）；Android `./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 通过；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 与 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）通过；`./src/firmware/build.sh` 合一固件构建通过（1193952 bytes）
- 黑盒：`adb get-state` 与 `python3 tests/e2e/test_testapp.py` 选中 11 项、执行 11 项、通过 11 项、失败 0 项（终版 `[deploy] AC-004` 实机覆盖保 NVS 重刷回连 `HOGP connection state=2`、超 10s 空闲设置页 `unpair` 经单次重鉴权成功重开 180s 窗及蓝牙重配对恢复控制闭环）
- review：Round 4 独立代码与测试双评审均零 finding PASS（`reviewed_scope=81bdac79a06a4747`，`coverage=3/4`，`AC-001`..`AC-003` 为 `re_verified`，`[deploy] AC-004` 为 `trust_prior` 附真机实测）
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 完成 ESP32-S3 单板外设 180 秒通电配对安全窗、NVS 主人绑定锁、受控 `unpair` 指令及 8 秒空闲按键重置闭环，并补齐 `scripts/hid_client.py` 与 Android 端状态展示及解绑入口；通过单板与魅族 20 真机全链路验收与宿主机/Android 离线测试门禁。

### 长期文档闭环

- specs_index：`docs/specs/standalone_voice_assistant.md` front matter `tasks` 已登记 `t050` 并补充配对安全窗与受控重绑定条款；同步更新 `docs/blueprint/architecture.md` 与 `docs/blueprint/testing.md`。
