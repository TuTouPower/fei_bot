# Task review t047（reviewer_focus: 测试）

- task：`t047_unified_hid_contract`
- spec：`docs/tasks/t047_unified_hid_contract/task.md`
- diff_anchor：`07dc72e11e9aa179f01c239b7088dbe18283117c`
- target：`git diff 07dc72e11e9aa179f01c239b7088dbe18283117c`
- round：1
- reviewed_at：2026-12-03T15:47:26+08:00
    reviewed_scope: a82fc41bcdc48561

## Findings

### t047_test_f001 - 相对移动断连测试弱化 Consumer 释放断言并丧失中性鼠标释放验证

- 严重度：important
- 锚点：AC-003 与行为缺陷——相对移动中途断连时，测试无法检出未发送中性鼠标释放报告的回归，且 `>= 1` 断言掩盖重复 BLE 释放通知。
- 位置：`tests/unit/test_firmware_relative_move.py:120-175`、`tests/unit/firmware_stubs/BLE.h:78-102`
- 问题：
    1. `test_unified_ble_rel_move_stops_when_session_drops_and_next_session_works`（`tests/unit/test_firmware_relative_move.py:152-162`）将原有断连释放断言 `assert events == ["release:255"]` 改为 `assert events == []`。由于 `tests/unit/firmware_stubs/BLE.h:81-87` 仅在 `prev & MOUSE_LEFT` 非零时才向 `test_mouse_events` 写入 `"release:1"`、对未按下状态的中性零按钮报告不做记录，因此即便 `releaseAll()` 漏发 BLE 鼠标中性报告，`assert events == []` 仍会通过，测试丧失了对相对移动断连中性释放的保护。
    2. 上述用例（`:160`）以及 `test_unified_ble_rel_flick_releases_held_button_when_session_drops`（`:173`）将原有精确断言 `assert consumer_releases == 1` 弱化为 `assert consumer_releases >= 1`，`test_unified_ble_rel_flick_after_peer_close_never_presses`（`:135`）同样仅断言 `>= 1`（命中危险模式「弱化断言：`==` → `>=`」），掩盖了 `hid_bridge.ino` 中 `releaseAll()` 同时经 `consumer.release()` 与 `bleHid.release()` 重复发送中性报告以及断连重复调用 `releaseAll()` 的通知放大问题。
- 建议：在 `tests/unit/firmware_stubs/BLE.h` 中记录中性鼠标报告事件或计数，使 `rel_move_interrupted` 能明确断言断连发送了中性 BLE 鼠标释放报告；并将三处 `consumer_releases >= 1` 恢复为精确计数断言（若存在非预期重复释放，应先修正生产逻辑而非用 `>= 1` 迁就实现）。

### t047_test_f002 - `session_cases.cpp` 就地反转/修改旧场景预期并删除部分订阅未就绪断言

- 严重度：important
- 锚点：AC-001 / AC-003 与行为缺陷——沿用旧测试名就地将失败预期反转为成功、删除关键状态断言且未说明被删旧测的失效契约，违反本仓 TDD 改测规矩并弱化部分订阅门控验证。
- 位置：`tests/unit/hid_session/session_cases.cpp:589-647`、`tests/unit/test_hid_session_firmware.py:74-109`
- 问题：
    1. `ble_notify_failure`（`tests/unit/hid_session/session_cases.cpp:636-647`）保持原场景名不变，却将旧单模 `USE_BLE_HID=1` 契约断言 `CHECK(previous->replied("1 err phone ble release pending"))` 就地反转为 `CHECK(previous->replied("1 ok"))`；同文件 `ble_reconnect`（`:597`）与 `ble_unavailable_at_auth`（`:611`）同样保持原场景名就地把 `"2 err phone ble unavailable"` 改为 `"2 err hid unavailable"`，属于「就地把旧测试预期改成新实现输出」。
    2. `ble_partial_subscription`（`tests/unit/hid_session/session_cases.cpp:616-625`）在沿用原场景名的同时直接删去了 `CHECK(releasePending);`，且未补充等价断言（如 `CHECK(!bleHid.ready());` / `CHECK(!hidReady());`），导致“Consumer 取消订阅期间链路维持未就绪、须待重订阅完成中性释放后才就绪”的中间门控状态缺乏校验。
    3. `tests/unit/test_hid_session_firmware.py:74-109` 删除了旧的 `USE_ABS_MOUSE=0/1`、`USE_BLE_HID=1`、`dual_kbd` 矩阵及 `dual_kbd_ble_arms_before_touch_subscription` 场景，同时移除了原有的替代说明注释，未按 `task.md` 测试策略写明被删测试对应的失效契约。
- 建议：将失效的旧单模 `USE_BLE_HID=1` 场景整体删除并在 `tests/unit/test_hid_session_firmware.py` 注释写明失效契约（旧 `USE_BLE_HID` / `USE_ABS_MOUSE` / `ENABLE_KEYBOARD` 独立编译契约已由 t047 统一纯指针镜像取代），再以独立新场景名覆盖统一固件的 `reset` 延迟重试与断连行为；在部分订阅场景补回 `CHECK(!bleHid.ready());` 与 `CHECK(!hidReady());` 中间状态断言。

### t047_test_f003 - `PointerExecutorTest.kt` 删去未知模式错误断言，`test_firmware_sketch.py` 静默过滤 `warn ` 回复并就地改写 `boundary_512` 预期

- 严重度：important
- 锚点：AC-001 / AC-003 与行为缺陷——删除异常原因校验与静默过滤告警会掩盖非预期异常与慢指令回归；沿用旧 `type` 场景就地把 `ok` 改成 `err` 违反本仓 TDD 改测规矩。
- 位置：`src/app/src/test/java/com/aifei/agent/executor/PointerExecutorTest.kt:90-95`、`tests/unit/test_firmware_sketch.py:64-66,178-185`
- 问题：
    1. `PointerExecutorTest.kt:90-95`（`unknown mode or missing path_guard aborts before any input command`）删去了原有 `assertTrue(e.message!!.contains("未知"))`，改为裸 `catch (_: ExecutorAborted) {}`。若未知模式路径因无关错误（如链路异常、屏幕尺寸非法等）抛出 `ExecutorAborted`，该断言仍会通过。
    2. `tests/unit/test_firmware_sketch.py:64-66` 在 `run_scenario()` 新增 `if not reply.startswith(("status ", "warn ")):`，静默丢弃所有 `warn ` 响应（含 `warn slow ...`）。快速协议单测若因回归意外触发慢指令告警会被测试框架悄然吞掉。
    3. `tests/unit/test_firmware_sketch.py:178-185` 复用原 `boundary_512`（`1 type y...`）场景，就地将预期从 `["ok hello", "1 ok", "2 ok"]`、`typed == b"y" * 505` 改写为 `["ok hello", "1 err keyboard disabled", "2 ok"]`、`typed == b""`；同时 `tests/unit/test_firmware_sketch.py`（删除 `test_type_preserves_whitespace_through_the_sketch`、`test_type_empty_payload_is_valid`）、`src/app/src/test/java/com/aifei/agent/bridge/HidProtocolTest.kt`（删除 `parseMode...`）与 `src/app/src/test/java/com/aifei/agent/executor/PointerExecutorTest.kt`（删除 `calibration...`）删去旧测试时均未写明失效契约理由。
- 建议：
    1. 在 `PointerExecutorTest.kt:93` 恢复异常消息断言（如 `assertTrue(e.message!!.contains("未知"))`）。
    2. 在 `tests/unit/test_firmware_sketch.py:65` 仅过滤周期性 `"status "` 推送，不再静默过滤 `"warn "`。
    3. 对因移除旧键盘/旧单模/旧校准契约而整体删除的旧测试补充简明失效契约说明，并为 512 字节边界新建独立场景与测试（避免沿用旧 `type` 用例把 `ok` 改成 `err`）。

### t047_test_f004 - 两端 `status` JSON 解析测试对可选布尔字段的非法类型覆盖不对称

- 严重度：minor
- 锚点：AC-001 覆盖扩展（非阻断）
- 位置：`src/app/src/test/java/com/aifei/agent/bridge/HidProtocolTest.kt:42-74`、`tests/unit/test_hid_client.py:498-520`
- 问题：
    1. `HidProtocolTest.kt:48,53` 传入不含 `keyboard` 的载荷，且未测试 `keyboard` 为非布尔值（如 `"keyboard":"false"`）时的拒绝路径；同时 `HidProtocol.parseMode` 仍保留在生产代码中，旧测试删除后已无任何单测覆盖。
    2. `test_hid_client.py:509-520` 未测试 `ble_abs` 为非布尔值（如 `{"mode": "usb_abs", "ble_abs": "true", "path_guard": True, "keyboard": False}`）时的拒绝路径。
- 建议：在 `HidProtocolTest.kt` 补充 `keyboard` 非布尔拒绝用例（若 `parseMode` 已无调用方可同步评估移除或补测），在 `test_hid_client.py` 补充 `ble_abs` 非布尔拒绝用例。

### t047_test_f005 - 新增路径保护解析、固件相对归零中断与刷写工具异常分支可扩展覆盖

- 严重度：minor
- 锚点：AC-001 / AC-002 / AC-003 / AC-004 边缘与失败路径覆盖建议（非阻断）
- 位置：`tests/unit/test_firmware_sketch.py`、`tests/unit/test_hid_session_firmware.py`、`tests/unit/test_firmware_flash.py`、`src/app/src/test/java/com/aifei/agent/executor/PointerExecutorTest.kt`
- 问题：
    1. `src/firmware/hid_bridge/protocol.h:346-379` 新增的 `parseGuardedCommand()` 缺少畸形语法用例（如 `in_mode usb_abs` 缺命令、`in_mode abs tap 1 2` 非法路径、`in_mode usb_abs status` 非指针命令）。
    2. `src/firmware/hid_bridge/hid_bridge.ino:271-281` 的 `executeRelativeHome()` 缺少归零中途被 BLE 断连、USB 热插拔或 GATT `reset` 中断的专项用例（当前 `ble_home_burst` 仅覆盖正常连发）。
    3. `tests/unit/test_firmware_flash.py` 尚未覆盖 `fresh` 模式传入损坏 `--backup` 被拒绝、缺少构建产物（`hid_bridge.ino.merged.bin` 或分段文件缺失）以及 `main(argv)` CLI 入口分发。
    4. `PointerExecutorTest.kt` 尚未覆盖 `screenSizeProvider` 返回无效尺寸（`0x0` 或负数）触发 `ExecutorAborted` 的分支。
- 建议：按需在上述测试文件中补充对应边界与失败路径用例。

## 结论

- 改测方向复核：存在迁就当前实现与违反 TDD 改测规矩之处。具体包括：`tests/unit/test_firmware_relative_move.py:135,157,160,173` 将 `consumer_releases == 1` 弱化为 `>= 1` 且将 `events == ["release:255"]` 改为 `[]`；`tests/unit/hid_session/session_cases.cpp:597,611,616-625,636-647` 沿用旧场景名就地反转/改写回复预期并删去 `CHECK(releasePending);`；`src/app/src/test/java/com/aifei/agent/executor/PointerExecutorTest.kt:93` 删去未知模式错误消息断言；`tests/unit/test_firmware_sketch.py:65,178-185` 静默过滤 `"warn "` 并复用旧 `boundary_512` 场景把 `ok` 改成 `err`；同时多处删除旧契约测试未记录失效契约理由。其余因统一契约（移除 `abs`/`rel`、`ENABLE_KEYBOARD`、`cursorReader`、`move -656 -656 40` 客户端归零）而整体替换的新测试方向与 spec 契约一致。
- 本轮新发现：5 条（important 3 条、minor 2 条）
- 未进表的提示：
    - `src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:226-263` 拆出空/错误词表与断连禁按钮用例，移除了旧用例在断连后点击 `btnApplyWakeWord` 触发 `"外设未连接"` 的断言；因新 UI 在断连时已将按钮置为禁用（`applyWakeButton.isEnabled = false`），该删除与当前 UI 契约一致，属合法演进。
    - `tests/unit/test_firmware_flash.py` 仅在 `esptool` 子进程边界替换 `runner`，完整触达生产 `sha256_file`、`parse_partition_table`、`verify_backup`、`run_backup`、`run_flash` 与 `run_rollback`，测试隔离干净可信。
- 总体判断：四个 AC 均具备真实触达生产逻辑且独立复跑通过的自动化测试，但本轮存在 3 条 `important` 阻断项（弱化断言、删除关键断言、静默过滤 `warn ` 与就地反转旧测试预期），需修复后重审。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立复跑 `pytest tests/unit -q`（449 passed）与 `:app:testDebugUnitTest --rerun-tasks` 通过，`test_hid_session_firmware.py`、`test_firmware_sketch.py`、`HidProtocolTest.kt`、`test_hid_client.py` 与 `test_e2e_agent.py` 实测统一三路径状态契约、纯指针无键盘拒绝与调试 TCP `in_mode` 校验。
- AC-002：TICK-VALID，re_verified。独立复跑 `:app:testDebugUnitTest --rerun-tasks` 通过，`BleAbsFallbackExecutorTest.kt`、`BlePointerPreferenceStoreTest.kt`、`PointerExecutorTest.kt`、`StandaloneRuntimeWiringTest.kt`、`StandaloneStandbyUiTest.kt` 与 `HidProtocolTest.kt` 覆盖已连接外设身份绑定、旋转几何重归零、空/失败词表显式报错与结构化 JSON 解析。
- AC-003：TICK-VALID，re_verified。独立复跑 `pytest tests/unit -q` 与 `:app:testDebugUnitTest --rerun-tasks` 通过，`PointerExecutorTest.kt`、`BleAbsFallbackExecutorTest.kt`、`test_hid_client.py`、`test_e2e_agent.py`、`test_firmware_ble_touch.py`、`test_firmware_relative_move.py` 与 `test_hid_session_firmware.py` 验证主机固件 `home` / `in_mode` 调用、固件共享相对步进实现及 USB/BLE 切换清缓存不沿用过期路径（注：相对断连断言弱化项见 `t047_test_f001`）。
- AC-004：TICK-VALID，re_verified。独立复跑 `pytest tests/unit -q`（含 `tests/unit/test_firmware_flash.py` 5 个用例及文档契约测试）与 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）通过，并核验 `src/firmware/hid_bridge/README.md` 与 `docs/blueprint/testing.md` 已明确单一合一镜像与备份/恢复前置条件。

coverage = 4 / 4

verdict: FAIL

## Round 2 (2026-12-03T16:06:56+08:00)

- round：2
- reviewed_at：2026-12-03T16:06:56+08:00

reviewed_scope: f8995f5a2da64c06

### Findings

无（本轮未发现新问题）。

### 结论

- 前轮 finding 复核：
    - `t047_test_f001`（important）：已消除。`tests/unit/firmware_stubs/BLE.h:87-89` 新增零按钮中性报告记录 `"release:neutral"`；`tests/unit/test_firmware_relative_move.py:132,143,165,168,178,181` 恢复对中性鼠标释放（`events == ["release:neutral"]`）与精确 `consumer_releases == 1` 的断言（配合生产 `src/firmware/hid_bridge/hid_bridge.ino:196-209` 去重 BLE 释放），模块头注释（`:6-11`）补充了失效旧契约说明。
    - `t047_test_f002`（important）：已消除。`tests/unit/hid_session/session_cases.cpp:664-746` 移除旧单模 `ble_*` 场景名并改用独立 `unified_ble_*` 场景名覆盖统一固件行为；`unified_ble_partial_subscription`（`:691-704`）补全 `CHECK(!bleHid.ready())`、`CHECK(!hidReady())`、`CHECK(bleHid.ready())`、`CHECK(hidReady())` 门控状态断言；`tests/unit/test_hid_session_firmware.py:1-8` 写明已移除的 `USE_ABS_MOUSE` / `USE_BLE_HID` / `ENABLE_KEYBOARD` 旧测试矩阵失效契约。
    - `t047_test_f003`（important）：已消除。`src/app/src/test/java/com/aifei/agent/executor/PointerExecutorTest.kt:99` 恢复异常原因校验（`e.message?.contains("未知") == true`）；`tests/unit/test_firmware_sketch.py:70` 仅过滤 `"status "` 不再吞掉 `"warn "`；`tests/unit/test_firmware_sketch.py:200-217` 与 `tests/unit/firmware_sketch_probe.cpp:164-167` 以独立的 `boundary_512_ping` / `boundary_513_ping` 场景覆盖 512/513 字节协议边界；`test_firmware_sketch.py:6-10`、`HidProtocolTest.kt:13-17`、`PointerExecutorTest.kt:14-18` 均已写明被删旧测的失效契约说明。
    - `t047_test_f004`（minor）：已消除。`src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt` 已移除死方法 `parseMode`；`src/app/src/test/java/com/aifei/agent/bridge/HidProtocolTest.kt:47-85`、`tests/unit/test_hid_client.py:30-55` 与 `tests/unit/test_e2e_agent.py:87-103` 对称覆盖 `mode` 及 `ble_abs`/`path_guard`/`keyboard` 全部四项必填与非布尔类型拒绝路径。
    - `t047_test_f005`（minor）：已消除。`tests/unit/test_firmware_sketch.py:150-165`（`malformed_in_mode`）覆盖 `parseGuardedCommand()` 三类畸形语法；`tests/unit/hid_session/session_cases.cpp:513-543`（`unified_ble_home_and_move_interrupted_by_gatt_reset`）覆盖 `home`/`move`/`flick` 在手势中被 GATT `reset` 中断；`tests/unit/test_firmware_flash.py:241-305` 覆盖 `fresh` 损坏 `--backup`、缺合并/分段产物及 `main(argv)` CLI 分发；`src/app/src/test/java/com/aifei/agent/executor/PointerExecutorTest.kt:170-184` 覆盖非法屏幕尺寸中止路径。
- Round 1 代码修复回归测试复核：
    - `t047_code_f001`：`tests/unit/hid_session/session_cases.cpp:469-488`（`unified_usb_suspended_wakes_on_command`，在 `prod` 与 `wifi_debug` 双构建下运行）实测 USB 挂载挂起后命令入口远程唤醒恢复 `usb_abs` 并执行 `in_mode usb_abs tap`。
    - `t047_code_f002`：`tests/unit/hid_session/session_cases.cpp:489-512`（`unified_release_clears_ble_state_when_usb_suspended`）实测 USB 挂起时 `reset` 仍立即清零 BLE 鼠标软件按键状态且后续 `move` 不再携带 `MOUSE_LEFT`。
    - `t047_code_f003`：`HidProtocolTest.kt:47-85`、`test_hid_client.py:30-55`、`test_e2e_agent.py:87-103` 完整覆盖两端统一 4 字段必填与类型拒绝。
    - `t047_code_f004`：`src/app/src/test/java/com/aifei/agent/executor/BleAbsFallbackExecutorTest.kt:338-416` 实测单板复合 BLE 外设（触控 + `Consumer Control` 双子节点、40 位 SHA-1 `descriptor`、命名与空名身份）正常通过，且无关触控屏、多板同名歧义、空地址、不支持 `ble_abs` 与断连均保守拒绝。
    - `t047_code_f005`：`session_cases.cpp:513-543` 实测在线 GATT `reset` 中断 `home`/`move`/`flick` 统一返回 `"err gesture interrupted"`。
    - `t047_code_f006`：`tests/unit/test_firmware_flash.py:213-238`（`test_flash_preserve_nvs_rejects_mismatched_target_partition_table`）实测 `preserve-nvs` 拒绝 `model`/`nvs` 布局错位的待刷写分区表且零 `esptool` 调用。
- 改测方向复核：无。前轮识别的弱化断言、删除关键断言、静默过滤 `warn ` 与就地改写旧测预期已全部修正；全量 diff 无新增迁就实现改测、无跳过标记或恒真断言。
- 本轮新发现：0 条
- 未进表的提示：`unified_release_clears_ble_state_when_usb_suspended` 已实测 `ble_rel` 分支的 `BleMouse` 软件态清零（直接命中共享 `DualMouse::clearBleState()`），后续若扩展用例可顺带补一条 `ble_abs` 按住触控时的同等场景（可选扩展，非阻断）。
- 总体判断：Round 1 全部 5 条测试 finding 与 6 条代码修复的回归测试均已真实落地、直达生产逻辑并通过独立复跑验证，无阻断问题，本轮判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立复跑 `python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -q`（460 passed）与 `:app:testDebugUnitTest --rerun-tasks`（BUILD SUCCESSFUL）全部通过；`test_hid_session_firmware.py`、`test_firmware_sketch.py`、`HidProtocolTest.kt`、`test_hid_client.py` 与 `test_e2e_agent.py` 实测三路径唯一状态契约（4 字段必填与类型拒绝）、纯指针无键盘拒绝及调试 TCP `in_mode` 校验。
- AC-002：TICK-VALID，re_verified。独立复跑 `:app:testDebugUnitTest --rerun-tasks` 通过；`BleAbsFallbackExecutorTest.kt`（含复合单板与多板歧义 `AndroidBleAbsProbe` 实测）、`BlePointerPreferenceStoreTest.kt`、`PointerExecutorTest.kt`（含旋转重归零与非法屏幕尺寸中止）、`StandaloneRuntimeWiringTest.kt`、`StandaloneStandbyUiTest.kt` 与 `HidProtocolTest.kt` 完整覆盖。
- AC-003：TICK-VALID，re_verified。独立复跑 `pytest tests/unit -q`（460 passed）与 `:app:testDebugUnitTest --rerun-tasks` 通过；`test_firmware_relative_move.py`（精确中性鼠标与单次 Consumer 释放）、`test_hid_session_firmware.py`（含 USB 挂起唤醒、USB 挂起清 BLE 状态与 GATT `reset` 中断 `home`/`move`/`flick`）、`PointerExecutorTest.kt`、`BleAbsFallbackExecutorTest.kt`、`test_hid_client.py` 与 `test_e2e_agent.py` 完整覆盖主机路径保护、固件归零与 USB/BLE 切换不沿用过期路径。
- AC-004：TICK-VALID，re_verified。独立复跑 `pytest tests/unit -q`（含 `tests/unit/test_firmware_flash.py` 7 个用例覆盖全盘备份/校验、`fresh`/`preserve-nvs` 保护与目标分区表拦截、损坏备份/缺产物拒绝、CLI 分发与 `rollback`+`verify-flash`）与 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）通过，并核验 `test_e2e_agent.py` 与 `test_firmware_scroll.py` 对文档单一镜像及恢复前置条件的断言。

coverage = 4 / 4

verdict: PASS
