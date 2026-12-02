# Task review t043（reviewer_focus: 代码）

- task：`t043_esp32_mouse_only_default_hid`
- spec：`docs/tasks/t043_esp32_mouse_only_default_hid/task.md`
- diff_anchor：`72fc0324077b71eb6f26b0c175df44361e7a9243`
- target：`git diff 72fc0324077b71eb6f26b0c175df44361e7a9243`
- round：1
- reviewed_at：2026-12-03T04:33:28+08:00

reviewed_scope: 1a81825d1546b58e

说明：已基于 `git diff 72fc0324077b71eb6f26b0c175df44361e7a9243`、`git status -uall --short` 与工作区文件完成代码轴全维度审查（安全、正确性、契约·Breaking、性能·资源、架构·可维护性、健壮性·可观测、文档与规格一致性），无未跟踪交付文件。独立复验实证：`pytest tests/unit/test_hid_session_firmware.py -v`（38 passed，含 `dual` 默认纯鼠标无键盘描述符/外观/拒绝/断连释放与 `dual_kbd` 可选键盘回归）；`pytest tests/unit/test_firmware_dual_mode.py -q`（32 passed）；`git diff --check 72fc0324077b71eb6f26b0c175df44361e7a9243` 无输出；核验当前默认构建产物 `src/firmware/hid_bridge/build/unified/hid_bridge.ino.bin` 与 `.map`（时间戳晚于所有源码修改），确认 `USBHIDKeyboard` 构造与描述符、`BleKeyboard`、`DualKeyboard` 均未链接进默认固件，`_ZZN6BleHid5beginERKSt8functionIFv9BLEServerEEE9reportMap` 为 `0x68`（104 B，仅含 Mouse + Consumer Control），且镜像包含 `,"keyboard":` 与 `err keyboard disabled`。

## Findings

### t043_code_f001 - `dual_hid.h` 与 `ble_hid.h` 对 `ENABLE_KEYBOARD` 的默认宏判定不一致，独立包含头文件时可能偏离双模默认关闭语义

- 严重度：minor
- 锚点：行为缺陷（头文件自包含性 / 宏默认值分叉）——若后续有单测或新编译单元在 `-DDUAL_MODE=1` 下直接 `#include "dual_hid.h"` 或 `#include "ble_hid.h"` 而未预先包含 `hid_bridge.ino` 或显式传 `-DENABLE_KEYBOARD=0`，`dual_hid.h:9` 先按未定义（`0`）跳过 `<USBHIDKeyboard.h>`，随后 `ble_hid.h:9-11` 将 `ENABLE_KEYBOARD` 默认定义为 `1`，导致 `DualKeyboard`/`BleKeyboard` 被意外启用，与 `hid_bridge.ino:23-25` 的 `(!DUAL_MODE)` 默认语义不一致。
- 位置：`src/firmware/hid_bridge/dual_hid.h:9-14`、`src/firmware/hid_bridge/ble_hid.h:9-11`、`src/firmware/hid_bridge/hid_bridge.ino:23-25`
- 问题：`hid_bridge.ino:23-25` 定义 `#define ENABLE_KEYBOARD (!DUAL_MODE)`，而 `ble_hid.h:9-11` 在未定义时一律 `#define ENABLE_KEYBOARD 1`，且 `dual_hid.h:9` 在 `#include "ble_hid.h"`（第 14 行）之前就判断 `#if ENABLE_KEYBOARD`。当前唯一宿主 `hid_bridge.ino` 在包含两者前已定义 `ENABLE_KEYBOARD` 且 `src/firmware/build.sh:51` 显式传入 `-DENABLE_KEYBOARD=...`，因此当前构建不触发故障；但头文件各自维护不同默认值降低了独立复用与单测编译安全性。
- 建议：在 `ble_hid.h` 与 `dual_hid.h`（或公共配置宏片段）统一先处理 `DUAL_MODE` 默认值并将 `ENABLE_KEYBOARD` 默认定义为 `(!DUAL_MODE)`，且在 `dual_hid.h` 中确保该默认宏定义位于 `#if ENABLE_KEYBOARD` 之前。

### t043_code_f002 - `src/firmware/hid_bridge/README.md` 命令总表未标注 `type`/`key` 在默认纯鼠标构建下已禁用

- 严重度：minor
- 锚点：文档与实现不一致（diff 相关）——开发者仅查阅 `src/firmware/hid_bridge/README.md` 的 `Commands` 协议表时，无法看出 `type` 与 `key` 在默认双模构建中会立即返回 `err keyboard disabled`。
- 位置：`src/firmware/hid_bridge/README.md:52,83,96-97`
- 问题：本 diff 已在 `src/firmware/hid_bridge/README.md:52` 的 `BLE control and voice` 小节补充默认构建中 `type` 和 `key` 回复 `err keyboard disabled`，但下方 `Protocol -> Commands` 参考表（第 96–97 行）仍直接将 `type TEXT` 与 `key COMBO` 记为常规命令而未注明 `(ENABLE_KEYBOARD=1 only; default dual-mode replies err keyboard disabled)`（同表第 87–90 行已为绝对坐标命令标注 `(absolute build)`）。
- 建议：在 `src/firmware/hid_bridge/README.md:96-97` 的 `type TEXT` 与 `key COMBO` 说明中补充默认纯鼠标构建禁用及 `ENABLE_KEYBOARD=1` 可选开关说明，与第 52 行保持一致。

## 结论

- 本轮新发现：2 条（0 critical / 0 important / 2 minor）。
- 契约 drift 核对：相对 `72fc0324077b71eb6f26b0c175df44361e7a9243`，`task.md` 契约区正文未做任何篡改（仅 3 条 AC 由 `- [ ]` 勾选为 `- [x]`）；`未知契约清单` 已完成 `d002` 真机核实，无残留 `UNVERIFIED-BLOCKING` / `UNVERIFIED-SPIKE` / `UNVERIFIED`。
- 未进表的提示：
    - 文件过大（按降级规则不进 finding 表）：`src/firmware/hid_bridge/hid_bridge.ino` 由 `951` 行净增 `39` 行至 `990` 行（超过实现源码 `800` 行阈值），建议后续按模块拆出 Wi-Fi 调试通道或命令执行层；其余改动文件均低于阈值（`ble_hid.h` 294、`dual_hid.h` 118、`build.sh` 58、`session_cases.cpp` 344、`BLE.h` 174、`arduino_stubs.h` 215、`test_hid_session_firmware.py` 90）。
    - 圈复杂度提示：本 diff 仅增加编译期 `#if ENABLE_KEYBOARD` 条件与 `runCommonCommand` 内的单条早退分支（`runCommonCommand` CC ≈ 6 < 10），未推高既有函数运行时圈复杂度；`hid_bridge.ino:880-990` 的 `loop()` 仍属既有高复杂度函数，建议随后续文件拆分一并收敛。
    - 范围外观察：`src/firmware/hid_bridge/hid_bridge.ino:126` 的 `TYPE_BUDGET_MS` 在 `ENABLE_KEYBOARD=0` 时无引用（`static const` 不触发报错），后续可顺手纳入 `#if ENABLE_KEYBOARD`；`docs/blueprint/architecture.md:43` 仍描述 `TextInputRouter` 旧三层方案（属非范围，由 `t044` 改造）。
- 总体判断：默认纯鼠标 + 返回/回桌面功能键改造（USB/BLE 键盘描述符剔除、BLE 外观切换 `0x03C2`、`status.keyboard=false`、`type`/`key` 即刻返回 `err keyboard disabled` 及断连/急停仅释放鼠标与功能键）实现完整、边界清晰且保留 `ENABLE_KEYBOARD=1` 可选开关，无未解决 critical / important 阻断项，本轮判 PASS。
- 系统性 follow-up：物理 USB OTG 插拔实机与第三方输入框实测已在既有 `docs/pending/p033_t033_dual_mode_device_verify.md` 与 `docs/pending/p036_app_ble_hid_device_verification.md` 挂账，手机端免实体键盘输入链路已立项 `t044`，无需重复新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `src/firmware/build.sh:36,51`、`src/firmware/hid_bridge/hid_bridge.ino:23-25,29-31,97-99,373-374,830-832`、`src/firmware/hid_bridge/dual_hid.h:9-11,57-94`、`src/firmware/hid_bridge/ble_hid.h:65-100,206-213,237-281` 并核验默认构建 `.map`/`.bin`（无 `USBHIDKeyboard`/`BleKeyboard`/`DualKeyboard` 链接、`reportMap` 仅含 Mouse + Consumer 共 104 B、`statusJson` 输出 `"keyboard":false`）及重跑 `pytest tests/unit/test_hid_session_firmware.py -v`（38 passed）。
- AC-002：TICK-VALID，re_verified。核查 `src/firmware/hid_bridge/hid_bridge.ino:249-274,552-563,586-588` 与 `src/firmware/hid_bridge/ble_hid.h:140-158`，确认 `runCommonCommand` 在 `hidReady()` 之前对 `type`/`key` 立即返回 `err keyboard disabled` 且零报告发送，不阻塞后续指针/滚动/`back`/`homescreen` 指令，断连与 `reset` 仅释放鼠标与功能键；独立重跑 `pytest tests/unit/test_hid_session_firmware.py -v`（含 `dual_mouse_only_no_keyboard_descriptor`、`dual_mouse_only_rejects_keyboard_when_hid_unavailable` 及断连释放用例）38/38 通过。
- AC-003：TICK-VALID，trust_prior。实现层已完整支撑有线与蓝牙双路纯鼠标及返回/回桌面功能键且不注册实体键盘；真机运行态依赖魅族 20 与 ESP32-S3 实体设备无法由代码 reviewer 离线复验，依托 `docs/findings/d002_meizu_ble_mouse_consumer_ime.md` 记录的魅族 20 清除旧配对后 BLE 重连实测证据（蓝牙类 `0x000580`、`KeyboardType: 1`、`-keyb/v/h`、「输入设备」常开下系统搜索框搜狗完整软键盘正常弹出、无「Shift + 空格」提示条，与 `可测试性声明` 一致；物理 OTG 线直连与第三方 App 输入框因无 OTG 线及开发测试围栏未上真机，已如实挂账 `p033`/`p036`）。

coverage = 2/3
建议合并前人工抽查 trust_prior 项

verdict: PASS

## Round 2 (2026-12-03T04:50:30+08:00)

- diff_anchor：`72fc0324077b71eb6f26b0c175df44361e7a9243`
- target：`git diff 72fc0324077b71eb6f26b0c175df44361e7a9243`
- round：2
- reviewed_at：2026-12-03T04:50:30+08:00

reviewed_scope: af872d72b2952590

说明：已基于 `git diff 72fc0324077b71eb6f26b0c175df44361e7a9243`、`git status -uall --short`、`git diff --check 72fc0324077b71eb6f26b0c175df44361e7a9243` 与工作区文件完成 Round 2 独立代码复审（覆盖安全、正确性、契约·Breaking、性能·资源、架构·可维护性、健壮性·可观测、文档与规格一致性 7 视角），无未跟踪交付文件。独立复验实证：`pytest tests/unit/test_hid_session_firmware.py -v`（38 passed）与 `pytest tests/unit/test_firmware_dual_mode.py -q`（32 passed）全部通过；核验最新默认构建产物 `src/firmware/hid_bridge/build/unified/hid_bridge.ino.bin` 与 `.map`（构建时间晚于 Round 2 全部源码改动），确认 `BleKeyboard`/`DualKeyboard` 零符号链接、`USBHIDKeyboard` 业务构造与描述符符号均被 `--gc-sections` 裁剪、`_ZZN6BleHid5beginERKSt8functionIFv9BLEServerEEE9reportMap` 保持 `0x68`（104 B，仅 Mouse + Consumer Control），镜像包含 `,"keyboard":` 与 `err keyboard disabled`；同时核查 `scripts/hid_client.py:406-407` 与 `src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt:27-28`，确认新增 `status.keyboard` 字段与既有解析方完全向后兼容。

### Findings

无（Round 2 零新发现）。

### 结论

- 前轮 finding 复核：
    - `t043_code_f001`（minor）：**已消除**。`src/firmware/hid_bridge/ble_hid.h:9-15` 与 `src/firmware/hid_bridge/dual_hid.h:8-19` 均已在 `#if ENABLE_KEYBOARD` 之前统一先处理 `DUAL_MODE` 默认值并将 `ENABLE_KEYBOARD` 默认定义为 `(!DUAL_MODE)`（`ble_hid.h` 单模默认 `DUAL_MODE=0`、`dual_hid.h` 双模默认 `DUAL_MODE=1`），与 `src/firmware/hid_bridge/hid_bridge.ino:19-25` 及 `src/firmware/build.sh:36,45,51` 语义完全一致。
    - `t043_code_f002`（minor）：**已消除**。`src/firmware/hid_bridge/README.md:96-97` 的 `Commands` 总表已明确标注 `type TEXT` 与 `key COMBO` 仅在 `ENABLE_KEYBOARD=1` 时启用、默认构建返回 `err keyboard disabled`，与第 52 行保持一致。
- 本轮新发现：0 条（0 critical / 0 important / 0 minor）。
- 契约 drift 核对：相对 `72fc0324077b71eb6f26b0c175df44361e7a9243`，`docs/tasks/t043_esp32_mouse_only_default_hid/task.md` 契约区正文未做篡改，3 条 AC 保持 `- [x]`；`未知契约清单` 无残留 `UNVERIFIED-BLOCKING` / `UNVERIFIED-SPIKE` / `UNVERIFIED`；`docs/pending/p033_t033_dual_mode_device_verify.md:13-14` 与 `docs/pending/p036_app_ble_hid_device_verification.md:12-13` 已补记 `t043` 蓝牙实测结果并正式承接物理 USB OTG 与真实第三方输入框抽查。
- 未进表的提示：
    - 文件过大（按降级规则不进 finding 表）：`src/firmware/hid_bridge/hid_bridge.ino` 维持 `990` 行（本 task 净增 `39` 行，超过实现源码 `800` 行阈值），建议后续按模块拆出 Wi-Fi 调试通道或命令执行层；其余改动文件均低于阈值（`ble_hid.h` 298、`dual_hid.h` 126、`build.sh` 58、`README.md` 147、`session_cases.cpp` 395、`BLE.h` 176、`arduino_stubs.h` 215、`test_hid_session_firmware.py` 94）。
    - 圈复杂度提示：Round 2 仅新增头文件预处理宏守卫与文档补充，未增加任何函数运行时分支或圈复杂度；`hid_bridge.ino:880-990` 的 `loop()` 仍属既有高复杂度函数，建议随后续拆分收敛。
    - 范围外观察：`src/firmware/hid_bridge/hid_bridge.ino:126` 的 `TYPE_BUDGET_MS` 在 `ENABLE_KEYBOARD=0` 时无引用，后续可顺手纳入 `#if ENABLE_KEYBOARD`；`docs/blueprint/architecture.md:43` 的 `TextInputRouter` 旧三层描述属非范围，由 `t044` 演进。
- 总体判断：Round 1 全部 2 条 minor finding 均已彻底消除，Round 2 零新问题且无未解决 critical / important 阻断项，全部 3 条 AC 从代码实现层复核有效，本轮判 PASS。
- 系统性 follow-up：物理 USB OTG 插拔与真实第三方 App 输入框抽查已分别在 `docs/pending/p033_t033_dual_mode_device_verify.md` 与 `docs/pending/p036_app_ble_hid_device_verification.md` 正式挂账，免实体键盘文字输入链路由 `t044` 负责，无需重复新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `src/firmware/build.sh:36,51`、`src/firmware/hid_bridge/hid_bridge.ino:19-25,29-31,96-100,373-374,829-833`、`src/firmware/hid_bridge/dual_hid.h:8-19,65-102`、`src/firmware/hid_bridge/ble_hid.h:9-20,69-104,210-217,241-285` 与 Round 2 最新 `.map`/`.bin`（无 `USBHIDKeyboard`/`BleKeyboard`/`DualKeyboard` 业务符号链接，`reportMap` 为 `0x68` = 104 B，`statusJson` 输出 `"keyboard":false`），并独立重跑 `pytest tests/unit/test_hid_session_firmware.py -v`（38 passed）与 `pytest tests/unit/test_firmware_dual_mode.py -q`（32 passed）。
- AC-002：TICK-VALID，re_verified。核查 `src/firmware/hid_bridge/hid_bridge.ino:249-274,552-563,581-590` 与 `src/firmware/hid_bridge/ble_hid.h:144-162`，确认 `runCommonCommand` 在 `hidReady()` 之前即拒绝 `type`/`key` 返回 `err keyboard disabled` 且零报告发送，不阻塞后续移动/长按拖动/点击/滚动/`back`/`homescreen`，断连与急停 `reset` 仅释放鼠标与功能键；重跑宿主机单测 38/38 通过（含按住态 BLE/USB 急停释放、按住态 BLE 断连释放与长按拖动断言）。
- AC-003：TICK-VALID，trust_prior。实现层已完整提供默认双路纯鼠标 + 返回/回桌面功能键及旧配对清理说明（`src/firmware/hid_bridge/README.md:3`）；真机运行态依赖魅族 20 与 ESP32-S3 实体设备无法离线复验，依托 `docs/findings/d002_meizu_ble_mouse_consumer_ime.md` 记录的魅族 20 清除旧配对重连后 BLE 实测证据（`0x000580`、`KeyboardType: 1`、`-keyb/v/h`、「输入设备」常开下系统搜索框搜狗完整软键盘正常弹出、无「Shift + 空格」提示条），且物理 USB OTG 插拔与真实第三方 App 输入框抽查已在 `docs/pending/p033_t033_dual_mode_device_verify.md:13-14` 与 `docs/pending/p036_app_ble_hid_device_verification.md:12-13` 正式登记承接。

coverage = 2/3
建议合并前人工抽查 trust_prior 项

verdict: PASS
