---
tid: "t047"
slug: "unified_hid_contract"
title: "固件与手机、Mac 统一 HID 及升级恢复契约"
status: "done"
branch: "t047_unified_hid_contract"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "07dc72e11e9aa179f01c239b7088dbe18283117c"
spec_source_sha: "fe71c6b6ece1204242c4262b8f62eda3c879f7a6"
depends_on: "t046"
conflicts_with: ""
note: "来源全仓开发铁律审阅，问题 2,3,5,11,14,15,17,18,29,30,51,54–56,59,60,63–65,77,78,81,82,85–92"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 固件统一为单一纯指针三路径（`usb_abs` / `ble_abs` / `ble_rel`）合一构建：移除 `DUAL_MODE`/`USE_BLE_HID`/`USE_ABS_MOUSE`/`ENABLE_KEYBOARD`/`ENABLE_BLE_TOUCH` 遗留宏及实体键盘描述符；默认 `ENABLE_WIFI_DEBUG=0`、`ENABLE_VOICE=1`；`type`/`key` 固定返回 `err keyboard disabled`；在 `protocol.h::parseGuardedCommand` 统一解析 `in_mode` 并在 BLE GATT 与调试 TCP 共享路径保护校验；抽离并复用 `executeRelativeHome`（经 `movePacedInternal`）、`executeRelativeMove`、`executeRelativeFlick`。
- 手机端：`HidProtocol` 改用 `org.json.JSONObject`/`JSONArray` 严格校验三路径状态（要求显式布尔 `ble_abs`/`path_guard`）与唤醒词列表；`BleHidClient`/`BleGattTransport` 暴露当前已连接外设身份 `PeripheralIdentity`；`AndroidBleAbsProbe` 绑定当前已连接外设身份与能力并在多同名设备无法按 MAC 消歧时 fail-closed；`SharedPrefsBlePointerPreferenceStore` 按手机+外设 MAC 隔离探测缓存并移除生产区 `InMemoryBlePointerPreferenceStore`（迁入 `src/app/src/test`）；`PointerExecutor` 强制要求 `path_guard=true`、接入实时 `screenSizeProvider`（几何变更清相对光标并重归零）、改用固件 `in_mode ble_rel home` 并移除未接线 `cursorReader` 闭环；`StandaloneAgentHost` 与 `AgentSettingsActivity` 移除 `DEFAULT_WAKE_WORDS` 回退，显式展示空词表/读取失败并在断开或空词表时禁用切换按钮。
- Mac 客户端：`scripts/hid_client.py` 统一 `parse_hid_status`（仅认 `usb_abs`/`ble_abs`/`ble_rel`，要求显式布尔 `path_guard`/`keyboard`），`RelativePointer.home` 改用固件 `in_mode ble_rel home`，CLI `_dispatch_gesture` 与 `HidBridge` 支持 `in_mode`；`tests/e2e/e2e_agent.py` 移除无调用 `hid_firmware_mode` 及重复状态映射，`HidGestures` 在每次手势与输入前刷新固件模式、切换时清相对缓存并发送 `in_mode`；`tests/e2e/mock_hid_bridge.py` 对齐输出 `usb_abs`/`path_guard:true`/`keyboard:false` 并实现 `in_mode` 与 `home`。
- 刷写备份与回滚：新增 `scripts/firmware_flash.py`（`backup`/`verify-backup`/`flash`/`rollback`），要求刷写前已校验 16 MiB 备份（大小 + SHA-256 + `0x8000` 分区表及 MD5）或显式 `--blank-board`，`preserve-nvs` 强制核对 `0x9000/0x5000` NVS 布局，回滚前先校验备份并在写后执行 `verify-flash`；同步更新 `README.md`、`src/firmware/hid_bridge/README.md`、`docs/blueprint/architecture.md`、`docs/blueprint/domain.md`、`docs/blueprint/testing.md`。
- 遵循本仓 TDD 规矩删除的旧契约测试（已由新契约测试替换，无就地改旧断言）：
    - `HidProtocolTest.kt`: 删除 `parseMode accepts both firmware and bridge mode names`、`parseMode and parseBleAbsCapable recognize ble_abs status`（旧 `abs`/`rel` 别名与缺失 `ble_abs` 推断契约已退役）。
    - `BleHidClientTest.kt`: 删除 `send uses increasing ids and exposes status mode`、`pending queue rejects overlapping commands`（旧无 `ble_abs`/`path_guard` 与 `abs` 模式状态契约已退役）。
    - `PointerExecutorTest.kt`: 删除旧 `abs`/`rel` 无 `in_mode` 保护、客户端两次 `move -656 -656 40` 归零与未接线 `cursorReader` 校准的 8 个旧用例（对应旧契约全部退役）。
    - `BleAbsFallbackExecutorTest.kt`: 删除旧 `pathGuard=false` 无保护传输及客户端两次 `move -656 -656 40` 归零的 8 个旧用例（保留 `hotplug before relative click rejects the old gesture without clicking USB` 原样不变）。
    - `StandaloneStandbyUiTest.kt`: 删除 `settings shows the board wake word and releases HID through the hard stop button`（其断开分支依赖已退役的 `DEFAULT_WAKE_WORDS` 回退使断开态按钮保持可点）。
    - `test_firmware_sketch.py`: 删除 `test_type_preserves_whitespace_through_the_sketch`、`test_type_empty_payload_is_valid`、`test_request_line_at_512_bytes_executes`、`test_unauthenticated_overlong_request_is_auth_failure`（依赖已移除的实体键盘描述符及 `type` 打字输出）。
    - `test_firmware_relative_move.py`: 删除 `test_relative_flick_after_peer_close_never_presses`、`test_relative_move_stops_when_session_drops_and_next_session_works`、`test_relative_flick_releases_held_button_when_session_drops`（依赖旧单模 USB 键盘 `release_all==1` 与 `USBHIDMouse` `release:255`）。
    - `test_firmware_scroll.py`: 删除 `test_readme_documents_the_scroll_support_matrix`（锁定旧 `USE_ABS_MOUSE=0` 构建矩阵行）。
    - `test_hid_session_firmware.py` / `session_cases.cpp`: 删除旧 `0`/`1`/`ble`/`dual_kbd` 单模与键盘编译矩阵及 `dual_kbd_ble_arms_before_touch_subscription`。
    - `test_hid_client.py`: 删除 8 个锁定旧 `abs`/`rel` 状态、无 `in_mode` 保护或客户端两次 `move -656 -656 40` 归零的旧用例。
    - `test_e2e_agent.py`: 删除 11 个锁定旧 `abs`/`rel`、`keyboard` 缺省为 `True`、构造期缓存模式、客户端两次 `move -656 -656 40` 归零及旧单模文档短语的旧用例（含 `test_relative_and_absolute_mode_compatibility_documented`）。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T15:49:05+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t047_code_f001|important|已修|新增 `wakeUsbIfMounted()` 在 `runCommand`/`runGattCommand` 入口唤醒挂起 USB 并刷新挂起释放，避免轮询阻塞与 USB 挂起死锁|`src/firmware/hid_bridge/hid_bridge.ino:131`, `tests/unit/hid_session/session_cases.cpp:478`|
|t047_code_f002|important|已修|在 `DualMouse`/`DualConsumer` 拆离 `clearUsb`/`clearBleState`/`releaseUsb`，`releaseAll()` 始终清零 BLE 软件态且仅发一次中性 BLE 报告|`src/firmware/hid_bridge/dual_hid.h:63`, `src/firmware/hid_bridge/hid_bridge.ino:195`|
|t047_code_f003|important|已修|Android `HidProtocol.parseStatus` 与 Mac `parse_hid_status` 统一强制校验 `mode`/`ble_abs`/`path_guard`/`keyboard` 全部 4 字段，移除无调用 `parseMode`|`src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt:34`, `scripts/hid_client.py:33`|
|t047_code_f004|important|已修|`AndroidBleAbsProbe` 先筛选外接直驱触控节点（排除同板 Consumer Control 子节点）并按不同 SHA-1 descriptor 保守判多板歧义|`src/app/src/main/java/com/aifei/agent/executor/ble_pointer_preference.kt:114`, `src/app/src/test/java/com/aifei/agent/executor/BleAbsFallbackExecutorTest.kt:337`|
|t047_code_f005|minor|已修|`executeRelativeMove` 与 `executeRelativeFlick` 在 `MOVE_ABORTED` 分支改用 `gestureError()` 区分在线急停与断连|`src/firmware/hid_bridge/hid_bridge.ino:294`, `tests/unit/hid_session/session_cases.cpp:524`|
|t047_code_f006|minor|已修|`preserve-nvs` 刷写前新增 `has_expected_model_layout` 并校验构建目录 `hid_bridge.ino.partitions.bin` 的 `nvs` 与 `model` 布局|`scripts/firmware_flash.py:95`, `tests/unit/test_firmware_flash.py:224`|
|t047_test_f001|important|已修|`BLE.h` stub 记录中性鼠标释放 `release:neutral`，`test_firmware_relative_move.py` 恢复精确 `events` 与 `consumer_releases == 1` 断言|`tests/unit/firmware_stubs/BLE.h:83`, `tests/unit/test_firmware_relative_move.py:130`|
|t047_test_f002|important|已修|以 `unified_ble_*` 新场景替换旧 `USE_BLE_HID=1` 单模场景、补回 `!bleHid.ready()`/`!hidReady()` 门控断言并写明被删旧矩阵失效契约|`tests/unit/hid_session/session_cases.cpp:693`, `tests/unit/test_hid_session_firmware.py:1`|
|t047_test_f003|important|已修|恢复 `PointerExecutorTest` 未知模式消息断言，`test_firmware_sketch.py` 不再过滤 `warn `、新建 512 字节 `ping` 边界场景并补充删测说明|`src/app/src/test/java/com/aifei/agent/executor/PointerExecutorTest.kt:94`, `tests/unit/test_firmware_sketch.py:67`|
|t047_test_f004|minor|已修|Android 与 Python 状态解析单测对称覆盖 `ble_abs`/`path_guard`/`keyboard` 缺失及非布尔拒绝，并移除无调用 `HidProtocol.parseMode`|`src/app/src/test/java/com/aifei/agent/bridge/HidProtocolTest.kt:46`, `tests/unit/test_hid_client.py:509`|
|t047_test_f005|minor|已修|补充畸形 `in_mode` 语法、`home`/`move`/`flick` 在线 GATT `reset` 中断、刷写异常/CLI 分发及非法屏幕尺寸测试|`tests/unit/test_firmware_sketch.py:148`, `tests/unit/test_firmware_flash.py:255`, `src/app/src/test/java/com/aifei/agent/executor/PointerExecutorTest.kt:163`|

### Round 2 (2026-12-03T16:08:26+08:00)

Round 2 零 finding（代码复审 PASS、测试复审 PASS，`reviewed_scope: f8995f5a2da64c06`，4/4 `TICK-VALID`）。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -q`（460 passed）、`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug --console=plain`（`:app` 214 passed、`:testapp` 19 passed，assembleDebug/lintDebug/release manifest 全绿）、`pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）、`arduino-cli compile` ESP32-S3 合一固件（`ENABLE_WIFI_DEBUG=0 ENABLE_VOICE=1` 编译通过）、`git diff --check` 无输出。
- 黑盒：当前真机锁屏不可交互，按 `docs/blueprint/testing.md` 设备不可用分支完成全量软件门禁与 `pytest tests/unit/test_e2e_regression.py -q`（包含在 460 passed 中）。
- review：Round 1 发现（代码 6 条、测试 5 条）已全部根因修复并重验；Round 2 双轴独立复审（[`review_code.md`](review_code.md)、[`review_test.md`](review_test.md)）均 PASS（零 finding，`reviewed_scope: f8995f5a2da64c06`，4/4 `TICK-VALID`）。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 完成全仓开发铁律审阅第 2,3,5,11,14,15,17,18,29,30,51,54–56,59,60,63–65,77,78,81,82,85–92 项（共 31 项）根因修复，统一固件、手机端、Mac 客户端的三路径纯指针 HID 契约及刷写备份回滚保护。

### 长期文档闭环

- specs_index: not_applicable: 本任务按用户授权落地开发铁律审阅修复，不修改长期规格 docs/specs/standalone_voice_assistant.md。
