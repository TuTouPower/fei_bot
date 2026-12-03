---
tid: "t056"
slug: "ble_ota_firmware_upgrade"
title: "实现手机端 BLE OTA 无线固件升级与双分区自动切换回滚"
status: "done"
branch: "t056_ble_ota_firmware_upgrade"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "d28bef4ba8d993f13227d66e071ced818e7bdf7d"
spec_source_sha: "d28bef4ba8d993f13227d66e071ced818e7bdf7d"
depends_on: ""
conflicts_with: ""
note: "复用既有 app0/app1/otadata 分区实现蓝牙无线升级固件、校验切换与失败自动回滚"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 固件双槽与自检确认（`src/firmware/hid_bridge/ota_session.h`、`ota_service.h`、`hid_bridge.ino`、`protocol.h`）：
    - 经核查 `esp32:esp32@4.0.0` 核心源码，`initArduino()` 会在 `setup()` 前默认调用 `verifyOta()` 自动标记 valid；固件通过覆盖 `extern "C" bool verifyRollbackLater() { return true; }` 将确认权延迟到 `loop()` 中的 `pollBootConfirm(subsystemsReady, voiceReady)`，在所有外设与核心 0 语音引擎就绪且稳定运行 1 秒后才调用 `esp_ota_mark_app_valid_cancel_rollback()`，失败或超时 5 秒即触发 `esp_ota_mark_app_invalid_rollback_and_reboot()`。
    - 新增私有 OTA GATT 服务 `b2fe0000-5a1e-4c1f-9a20-3d0b1c2e4f01`（数据写入特征 `b2fe0001` 强制 `WriteEncrypted`、窗口确认通知 `b2fe0002` 强制 `ReadEncrypted`），写入缓冲采用 20 槽位动态环形队列加 `portMUX_TYPE` 自旋锁，严格绑定加密 `ownerLink()`，写入前释放活跃 HID、暂停语音推理并在每个分块刷新 10 秒控制会话心跳与任务看门狗，仅在 `ota_end` 整包 SHA-256 与 `esp_ota_end()` 校验通过后切换 `otadata`，绝不触碰 `nvs` 与 `model` 分区。
- 手机端校验与流控实现（`src/app/.../bridge/ble_ota_image.kt`、`ble_ota_gatt.kt`、`ble_gatt_transport.kt`、`agent/standalone_agent_host.kt`、`ui/AgentSettingsActivity.kt`）：
    - 本地强校验 `0xE9` 镜像头、`chip_id == 0x0009`、`esp_app_desc` 魔数、体积上限（`<= 3 MiB`）、流式 SHA-256 及 `AIFEI_FW_META` 版本提取；升级开始前自动刷新/续签因超过 10 秒闲置过期的 BLE 控制鉴权并关闭后台自动重连竞争，重启回连阶段轮询等待 `pending_verify` 落定并能捕捉二次回滚重启。
    - 针对 `AgentSettingsActivity` 与 `StandaloneAgentHost` 的实测反馈，补充了已连接会话 `activeHidToken()` 记忆回退与升级错误在 `tvOtaProgress` 就近展示、任务/OTA 互斥门禁。
- 真机 SPIKE 与实测结论（2026-12-03，魅族 20 无线 ADB + ESP32-S3 N16R8，全程无 USB 串口调试干扰且以 `scripts/firmware_flash.py` 完成 16 MiB 备份留底）：
    - **吞吐对照**：1,203,008 B 合一镜像在 MTU 517 / 496 B 分块下，`WRITE_TYPE_DEFAULT` 传输加写入耗时 147,453 ms（约 7.97 KiB/s，端到端 150,304 ms）；`WRITE_TYPE_NO_RESPONSE` + 4096 B 窗口确认仅耗时 29,391–29,534 ms（约 39.8–40.0 KiB/s，端到端含重启回连自检 28,178–32,357 ms），提速约 5 倍，零断链与看门狗触发。
    - **真机全场景通过**：`app0 (v0.4.0) -> app1 (v0.4.1)` 无线升级切换成功（保留蓝牙配对与 13 套 WakeNet9 唤醒词）；损坏镜像（`hid_bridge_corrupt.bin`）被外设 `err ota invalid image` 拒收且 `app0` 不变；传输中途点击「中止升级」在 3.7 s 内安全取消并保持 `app1`；下发启动自检失败测试包（`0.4.2-bad`）至 `app0` 后外设自动回滚至 `app1 (v0.4.1)` 并在设置页显式提示「已自动回滚（失败槽位：app0）」；最终再次无线升级恢复 `v0.4.0` 至 `app0` 保持基线整洁。
    - **Round 1 修复后真机复测（2026-12-03）**：针对已绑定旧固件升级后的系统 GATT 服务缓存问题，为 `BleGattTransport` 补充缺少 OTA 服务时单次 `refreshGattCache()` 自动重探逻辑；复测完成双向无线 OTA（`app0 v0.4.0 -> app1 v0.4.1` 传输写入 24,915 ms、全流程 27,644 ms；`app1 v0.4.1 -> app0 v0.4.0` 传输写入 29,574 ms、全流程 32,515 ms），回连后确认 `nihaoxiaozhi` 与 `app0 valid` 均正常。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T20:25:36+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t056_code_f001|important|已修|区分 `kReceiving` 与 `kRebooting` 状态，断链/超时/重鉴权仅中止接收态，宽限期 `ota_abort`/`ota_end` 返回 `err ota rebooting`|`src/firmware/hid_bridge/ota_session.h`、`ota_service.h`、`hid_bridge.ino`|
|t056_code_f002|important|已修|在 `ota_end` 发送前保存并在异常失败分支恢复 `BleBridgeSession.autoReconnectEnabled`|`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`|
|t056_code_f003|important|已修|将 `otaNotifyQueue.clear()` 移至 `connect()` 并在 `pollOtaNotify()` 判断链；OTA 特征仅在 `NOTIFY_UUID` CCCD `GATT_SUCCESS` 后发布|`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt`|
|t056_code_f004|important|已修|新增 `executionLock` 互斥同步 `otaRunning` 与 `taskRunning` 的检查与置位，消除 TOCTOU 竞态|`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`|
|t056_code_f005|minor|已修|将 `endOta()` 对 `activeLink_`、`ringOverflow_`、`malformedPacket_`、`head_`、`tail_` 的快照检查纳入 `ringMux_` 临界区|`src/firmware/hid_bridge/ota_service.h`|
|t056_code_f006|minor|已修|取消 `otaMaxPayloadBytes()` 20 B 下限强制钳位，并要求可用分块载荷不低于 24 字节头最小尺寸|`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt`、`ble_ota_gatt.kt`|
|t056_code_f007|minor|已修|区分 `openInputStream` 异常/空流原因并通过 `reportOtaSelectionError()` 显式汇报读取失败|`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt`、`standalone_agent_host.kt`|
|t056_code_f008|minor|已修|拆出 `parseOtaBeginArgs()`、`reconcilePendingNvs()`、`validateChunkPreconditions()`、`abortReceivingOta()`、`processGattControlFrames()`、`prepareUpgrade()`/`streamImageAndEnd()` 与 `bindOtaControls()`|`src/firmware/hid_bridge/protocol.h`、`ota_service.h`、`ota_session.h`、`hid_bridge.ino`、`ble_ota_gatt.kt`、`AgentSettingsActivity.kt`|
|t056_test_f001|important|已修|`BLE.h` 桩强制校验 `WriteEncrypted`/`ReadEncrypted` 并新增契约断言，sketch 单测覆盖未加密/未鉴权/超期/`hello` 错口令/TCP 拒绝|`tests/unit/firmware_stubs/BLE.h`、`tests/unit/test_ble_gatt_uuid_contract.py`、`tests/unit/firmware_sketch_probe.cpp`、`tests/unit/test_firmware_sketch.py`|
|t056_test_f002|important|已修|在 `gatt_ota_happy_and_input_lock` 输出并断言 `press:1` / `release:1` 与 `last_mouse_buttons=0`|`tests/unit/firmware_sketch_probe.cpp`、`tests/unit/test_firmware_sketch.py`|
|t056_test_f003|important|已修|在 `boot_confirm_and_rollback` 直接驱动 `!subsystemsReady` 与 5000 ms `!voiceReady` 超时路径，断言 `mark_invalid_rollback_calls` 与 `boot_slot` 切回|`tests/unit/firmware_ota_probe.cpp`、`tests/unit/test_firmware_ota.py`|
|t056_test_f004|minor|已修|补齐畸形/超长/零长/尾块溢出/缓冲溢出/`esp_ota_end` 失败/`kRebooting` 宽限期防取消，及逐字节写入与 `ble_hid:phone` NVS 保留、断链恢复断言|`tests/unit/firmware_ota_probe.cpp`、`tests/unit/test_firmware_ota.py`、`tests/unit/firmware_sketch_probe.cpp`、`tests/unit/test_firmware_sketch.py`|
|t056_test_f005|minor|已修|补齐 UI 中止/`Failed`/`RolledBack` 渲染、`buildConnectedPeripheralSnapshot` 快照解析及 `BleOtaTest` 错误分支与逐字节载荷断言并删冗余断言|`src/app/src/test/java/com/aifei/agent/ui/OtaSettingsUiTest.kt`、`src/app/src/test/java/com/aifei/agent/bridge/BleOtaTest.kt`|

### Round 2 (2026-12-03T21:44:53+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t056_test_f006|minor|遗留|Round 2 代码评审零 finding（PASS）；测试评审新增 1 条非阻断 minor：宿主单测待补 `err ota already active`、`err ota incomplete` 与 `verifyEnd` 失败清理 3 个边缘用例，已登记待办并在保持已审指纹下收尾|p041|

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`./src/firmware/build.sh`（ESP32-S3 合一固件编译通过，1,202,628 B）｜`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 通过（`app` 225 passed、`testapp` 19 passed，0 failed / 0 errors / 0 skipped，lint 与 release 清单合并无错）｜`py_compile scripts/*.py tests/e2e/*.py` 通过｜`pytest tests/unit -q`（480 passed）｜`pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）
- 黑盒：已在魅族 20 + ESP32-S3 N16R8 真机完成 BLE 无线 OTA 闭环演练与 Round 1 修复复测：含 1.2 MB `app0 <-> app1 <-> app0` 双向正常切换（最高传输速率 ~47 KiB/s、全流程 27.6–32.5 s）、双写法吞吐对比（约 40 KiB/s vs 8 KiB/s）、坏包拒收、传输中途 `ota_abort` 取消、自检异常固件自动回滚（回连显式上报 `last_invalid=app0`）、旧绑定 GATT 缓存自动刷新以及 13 套唤醒词与蓝牙配对保留校验
- review：Round 2 代码评审 `PASS`（0 新 finding，Round 1 全部 8 条已处置；`coverage = 4 / 5`，AC-001..AC-004 `TICK-VALID` / `re_verified`，AC-005 `TICK-VALID` / `trust_prior`）；Round 2 测试评审 `PASS`（Round 1 全部 5 条已消除，新增 1 条非阻断 minor `t056_test_f006` 已登记 `p041` 遗留；`coverage = 4 / 5`，AC 全部 `TICK-VALID`）
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 实现 ESP32-S3 合一固件加密 BLE GATT OTA 服务、双槽位完整性校验与 `verifyRollbackLater()` 延迟启动自检回滚，以及手机端镜像校验、496 B 分块 / 4096 B 窗口确认传输器、重启自检等待重连、会话闲置自动续签与设置页 UI 控件。

### 长期文档闭环

- specs_index: not_applicable: 本任务为外设蓝牙无线固件升级工程能力补全，沿用既有 16 MiB 分区表与加密 BLE 控制信道边界，未修改长期规格 `docs/specs/standalone_voice_assistant.md` 的需求条目。
