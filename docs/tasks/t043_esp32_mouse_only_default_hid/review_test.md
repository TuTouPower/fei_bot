# Task review t043（reviewer_focus: 测试）

- task：`t043_esp32_mouse_only_default_hid`
- spec：`docs/tasks/t043_esp32_mouse_only_default_hid/task.md`
- diff_anchor：`72fc0324077b71eb6f26b0c175df44361e7a9243`
- target：`git diff 72fc0324077b71eb6f26b0c175df44361e7a9243`
- round：1
- reviewed_at：2026-12-03T04:32:51+08:00
    reviewed_scope: 1a81825d1546b58e

## Findings

### t043_test_f001 - AC-003 打勾证据不足：有线连接与非系统/第三方输入框均未真机验证且未在 pending 落账

- 严重度：important
- 锚点：AC-003
- 位置：`docs/tasks/t043_esp32_mouse_only_default_hid/task.md:30`、`docs/findings/d002_meizu_ble_mouse_consumer_ime.md:4-5`、`docs/pending/p033_t033_dual_mode_device_verify.md:13-14`、`docs/pending/p036_app_ble_hid_device_verification.md:11-12`
- 问题：`task.md:30` 已将 `[deploy] AC-003` 勾选为完成（`- [x]`），但 AC-003 契约明确要求「有线与蓝牙连接下外设移动、点击、长按、拖动与返回均正常工作；同时在系统搜索框及第三方输入框点击聚焦时，搜狗屏幕软键盘正常弹出」。当前真实证据 `docs/findings/d002_meizu_ble_mouse_consumer_ime.md:4-5` 仅覆盖「蓝牙连接 + 系统设置搜索框」场景：(1) 有线（USB OTG）连接在魅族 20 真机上的枚举与搜狗软键盘弹出完全未实测（USB HID 描述符与 BLE HOGP 走 Android InputReader 不同解析路径，不能由蓝牙实测直接推论有线必不触发外接键盘判定）；(2) 第三方输入框（乃至项目自带测试靶场 App `testapp` 的表单输入框）均无搜狗软键盘弹出实测记录；(3) 实施笔记虽称交由 `p033`/`p036` 承接，但本次 diff 并未修改 `docs/pending/p033_t033_dual_mode_device_verify.md` 或 `docs/pending/p036_app_ble_hid_device_verification.md`，两者仍停留在旧的带实体键盘验收描述，未登记 `t043` 遗留项。
- 建议：撤回 AC-003 的 `- [x]`。若具备 OTG 线则补做魅族 20 有线连接与非系统输入框真机核验并补充实证；若受无物理 OTG 线与开发测试防封号红线约束，至少在蓝牙连接下补做 `testapp` 输入框的搜狗软键盘弹出真机核验并记录证据，同时经用户确认修订 AC-003 契约表述并将有线 OTG 纯鼠标软键盘核验正式写入对应 pending 条目或独立 follow-up，随后再重新打勾派审。

### t043_test_f002 - AC-002 急停释放为未按键前置下的伪验证，且默认纯鼠标 BLE 路径缺失按住释放、断连释放与长按/拖动不阻塞测试

- 严重度：important
- 锚点：AC-002
- 位置：`tests/unit/hid_session/session_cases.cpp:97-104`、`tests/unit/hid_session/session_cases.cpp:122-157`
- 问题：
    1. 急停释放伪验证（命中恒真前置危险模式）：在 `dual_mouse_only_no_keyboard_descriptor`（`tests/unit/hid_session/session_cases.cpp:97-104`）中，`reset` 调用（第 102 行）紧跟在同步释放型指令 `click`/`back`/`homescreen` 之后。此时 `mouse_buttons` 已为 `0`、`consumer_pressed` 已为 `false`、`holdUntil` 已为 `0`，随后 `checkReleased()`（第 103 行）必然恒真通过；即使 `!ENABLE_KEYBOARD` 下 `reset` 漏调 `releaseAll()` 或 `BleHid::release()` 未释放按住键，测试仍会假绿。
    2. BLE 路径按住释放与断连释放完全未测：本次改动修改了 `src/firmware/hid_bridge/ble_hid.h:140-158`（`BleHid::release()` 在 `!ENABLE_KEYBOARD` 下的释放逻辑），但默认纯鼠标模式（`dual`）中的 `dual_gatt_disconnect_releases_usb_hid` 与 `dual_gatt_hold_disconnect_releases_usb_hid`（`session_cases.cpp:122-157`）均在默认 `usb_mounted = true`（USB 路径）下运行；没有任何 `dual` 用例在 BLE 路径（`usb_mounted = false`）按住鼠标键（`press`/`press_for` 后确认 `mouse_buttons != 0` 与 `holdUntil != 0`）时验证 `reset` 急停释放或 BLE 断连/取消订阅释放。
    3. 长按与拖动不阻塞未覆盖：拒绝 `type`/`key` 后（第 97-101 行）仅测试了 `move`/`click`/`scroll`/`back`/`homescreen`，未验证 AC-002 明确列出的长按（`press_for` 或 `press`+`release`）与拖动（`press`+`move`+`release` 或 `flick`）。
- 建议：在 `dual` 默认纯鼠标测试中：(1) 在拒绝 `type`/`key` 后补充长按（如 `press_for` / `press`）与拖动（`press`+`move`+`release` 或 `flick`）验证；(2) 在 `press` 或 `press_for 60000` 保持按住并显式断言 `mouse_buttons != 0`（以及 `holdUntil != 0`）后，分别验证 `reset` 急停释放与 BLE 路径（`usb_mounted = false`）断连/重连后 `checkReleased()` 与 `holdUntil == 0` 生效。

### t043_test_f003 - AC-001 在默认纯鼠标模式的 USB 路径验证与防回归断言偏弱

- 严重度：minor
- 锚点：AC-001
- 位置：`tests/unit/hid_session/session_cases.cpp:57-105`、`tests/unit/hid_session/arduino_stubs.h:204-210`、`tests/unit/test_hid_session_firmware.py:37-41`
- 问题：
    1. `dual` 默认纯鼠标模式下未在有线路径（`usb_mounted = true`、`mode=usb_abs`）验证 `status` 输出 `"mode":"usb_abs"`、`"usb":"ok"`、`"keyboard":false`，也未验证 USB 路径下拒绝 `type`/`key` 与正常执行 `tap`/`swipe`/`scroll`/`back`/`homescreen`。
    2. `arduino_stubs.h:204-206` 仅在 `USBHIDKeyboard::begin()` 置 `usb_keyboard_begun = true`，且 `test_hid_session_firmware.py:39` 在 `dual` 模式下仍无条件生成 `USBHIDKeyboard.h` stub；真实 ESP32-S3 Arduino Core 中 `USBHIDKeyboard` 构造阶段即向 `USBHID` 注册描述符，若后续回归仅删 `begin()` 而残留对象实例，现有断言无法捕获。
    3. `session_cases.cpp:97-101` 对 `move`/`click`/`scroll`/`back`/`homescreen` 仅断言返回 `"ok"`，未断言 `ble_sdk::sent` 实际递增。
- 建议：在 `dual` 测试中补充 `usb_mounted = true` 时的 `status`/`type`/`key`/`tap`/`swipe`/`back`/`homescreen` 验证；在 `test_hid_session_firmware.py` 中对 `dual`（非 `dual_kbd`）省略生成 `USBHIDKeyboard.h`（或在 `USBHIDKeyboard` 构造函数记录实例化标志）以在编译/构造期锁定无 USB 键盘依赖；对 BLE 正常操作补充 `ble_sdk::sent` 递增断言。

## 结论

- 改测方向复核：无「迁就实现」的改测。`tests/unit/test_hid_session_firmware.py:78-85` 将原依赖实体键盘的 `dual_ble_arms_after_subscription` 完整保留并迁至 `dual_kbd`（`ENABLE_KEYBOARD=1`）变体，为默认纯鼠标 `dual` 变体新增独立用例；`session_cases.cpp:23-25`、`43-45` 的 `#if ENABLE_KEYBOARD` 属于多配置编译守卫，未删减原有断言。
- 本轮新发现：3 条（`important` 2 条：`t043_test_f001`、`t043_test_f002`；`minor` 1 条：`t043_test_f003`）。
- 未进表的提示：`docs/pending/p033_t033_dual_mode_device_verify.md` 与 `docs/pending/p036_app_ble_hid_device_verification.md` 仍包含旧的实体键盘测试描述（如 `type BLE-OK`、释放键盘），后续更新 pending 时建议一并按纯鼠标默认架构修订。
- 总体判断：存在 2 条未解决 `important` finding（AC-002 急停释放伪验证与默认纯鼠标 BLE 释放/长按拖动漏测、AC-003 有线与非系统输入框缺验证却已打勾），且 AC-002 与 AC-003 打勾复核为 `TICK-VOID`，判定 FAIL。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立运行 `pytest tests/unit/test_hid_session_firmware.py`（38/38 通过）与全量 `pytest tests/unit`（418/418 通过），核查 `hid_bridge.ino`/`ble_hid.h`/`dual_hid.h` 与 `dual_mouse_only_no_keyboard_descriptor`，确认默认双模剔除 USB/BLE 实体键盘描述符、BLE 广播外观设为 `0x03C2` 且 `status` 汇报 `"keyboard":false`。
- AC-002：TICK-VOID，re_verified。独立核查 `tests/unit/hid_session/session_cases.cpp:97-104` 与 `122-157`，虽已测 `type`/`key` 立即返回 `err keyboard disabled` 且 BLE 零报告发送，但 `reset` 急停在未按键前置下执行 `checkReleased()` 属伪验证，且默认纯鼠标 BLE 路径缺失按住状态的急停/断连释放及长按拖动不阻塞测试（见 `t043_test_f002`）。
- AC-003：TICK-VOID，trust_prior。仅依赖 `docs/findings/d002_meizu_ble_mouse_consumer_ime.md` 记录的蓝牙 + 系统设置搜索框实测，AC-003 要求的有线连接与第三方/非系统输入框均未真机验证且未在 `p033`/`p036` 登记，现有证据不足以支持打勾（见 `t043_test_f001`）。

coverage = 2 / 3
建议合并前人工抽查 trust_prior 项

verdict: FAIL

## Round 2 (2026-12-03T04:52:00+08:00)

reviewed_scope: af872d72b2952590

### Findings

本轮 0 条新 finding。

### 结论

- 前轮 finding 复核：
    - `t043_test_f001`（important，AC-003）：已消除。核验源码确认项目靶场 `src/testapp/src/main/java/com/aifei/testapp/TestFormActivity.kt:13-14` 与 `src/testapp/src/main/java/com/aifei/testapp/TestAdvancedListActivity.kt:51` 显式调用 `setShowSoftInputOnFocus(false)` 主动禁弹软键盘，不适合作软键盘弹出判据；本轮 diff 已正式更新 `docs/pending/p033_t033_dual_mode_device_verify.md:13-14` 与 `docs/pending/p036_app_ble_hid_device_verification.md:12-13`（均为 `todo`），补记 `t043` 魅族 20 蓝牙纯鼠标 + 搜狗软键盘弹出实测结论（`d002`），并明确承接物理 USB OTG 有线枚举/软键盘弹出实测（`p033`，当前板子经 UART 连 Mac 无物理 OTG 线）与第三方 App 输入框抽查（`p036`，受开发测试防封号围栏约束）。符合本仓 `[deploy]` AC 的 `trust_prior` + pending 挂账规范。
    - `t043_test_f002`（important，AC-002）：已消除。核验 `tests/unit/hid_session/session_cases.cpp:97-155` 与 `tests/unit/hid_session/BLE.h:47,95`：拒绝 `type`/`key` 且零报告发送后，BLE 路径补充了移动、按住拖动（`press` 断言 `mouse_buttons == MOUSE_LEFT` → `move` → `release`）、点击、滚动、返回与回桌面；急停 `reset` 改为在 `press` 且断言 `mouse_buttons == MOUSE_LEFT` 的按住前置下执行，并显式断言 `ble_sdk::sent_by_id[BleHid::Mouse] == beforeResetMouse + 1`、`ble_sdk::sent_by_id[BleHid::Consumer] > beforeResetConsumer`、`ble_sdk::sent_by_id[BleHid::Keyboard] == 0` 与 `checkReleased()`（`bleHid.release()` 位于 `mouse.clear()` 之后，确保 `mouse_buttons` 反映真实 BLE 释放报告）；新增 BLE 路径按住态断连释放（`session_cases.cpp:125-130`）以及 USB 路径 `tap`/`hold`/`swipe`/`scroll`/`back`/`homescreen` 与按住态 `reset` 释放（`session_cases.cpp:144-154`）。
    - `t043_test_f003`（minor，AC-001）：已消除。核验 `tests/unit/test_hid_session_firmware.py:29-43`，默认 `dual` 测试构建已不再生成 `USBHIDKeyboard.h` 与 `keyboardLayout/KeyboardLayout.h` stub，从编译期锁定无键盘头依赖；`session_cases.cpp:98-112` 为 BLE 正常操作补齐 `ble_sdk::sent` 递增断言；`session_cases.cpp:132-155` 补齐 USB 路径（`usb_mounted = true`）下 `status` 汇报 `"mode":"usb_abs"` / `"keyboard":false`、拒绝 `type`/`key` 及完整手势与释放验证。
- 改测方向复核：无「迁就实现」的改测。本轮在 `tests/unit/hid_session/BLE.h`、`tests/unit/hid_session/session_cases.cpp` 与 `tests/unit/test_hid_session_firmware.py` 均为增量补强断言与编译期隔离，既有 `dual_kbd` 与单模用例断言未被弱化或改写。
- 本轮新发现：0 条。
- 未进表的提示：
    - `tests/unit/hid_session/session_cases.cpp:125-130` 在 `usb_mounted = false` 时验证 BLE 按住态断连释放，因 `arduino_stubs.h:64,188` 默认 `usb_ready = true` 且共享 `mouse_buttons` 状态，若未来需防回归捕获 `DualMouse::clear()` 漏调 `ble_.clear()`，可在断连后保持 `usb_mounted = false` 重新 `pairPhone` 并执行一次 `move` 断言 `mouse_buttons == 0`；此外也可在 `dual` 用例中补一条 `press_for` 后 `reset` 验证 `holdUntil == 0`（均为可选覆盖扩展，不阻断）。
- 总体判断：Round 1 全部 3 条 finding（含 2 条 `important`）均已实证消除，独立复跑 `pytest tests/unit/test_hid_session_firmware.py -v`（38/38）与全量 `pytest tests/unit -q`（418/418）全部通过，无新 finding 且全部 AC 打勾成立，判 PASS。
- 系统性 follow-up：无（`p033`/`p036` 为既有 pending 承接真机补验，非新增 follow-up）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立运行 `pytest tests/unit/test_hid_session_firmware.py -v`（38 passed）与 `pytest tests/unit -q`（418 passed），核查 `test_hid_session_firmware.py:29-43`（默认 `dual` 编译期剔除 `USBHIDKeyboard.h` 与 `KeyboardLayout.h`）、`ble_hid.h:69-103` 与 `session_cases.cpp:57-89,132-140`，确认默认双模在 BLE 与 USB 两条路径均仅暴露指针与返回/回桌面能力、无实体键盘描述符、BLE 外观为 `0x03C2` 且 `status` 明确汇报 `"keyboard":false`。
- AC-002：TICK-VALID，re_verified。独立复跑上述 38/38 固件会话单测并核查 `session_cases.cpp:90-171`、`BLE.h:47,95` 与 `hid_bridge.ino:249-274,581-590`，确认默认纯鼠标模式在 BLE 就绪、BLE 未就绪与 USB 路径下均立即拒绝 `type`/`key` 并返回 `"err keyboard disabled"` 且零报告发送，不阻塞后续移动/点击/长按/拖动/滚动/返回/回桌面操作，按住鼠标左键前置下的 `reset` 急停释放（验证 Mouse/Consumer 释放报告与 Keyboard 零报告）及断连释放均真实生效。
- AC-003：TICK-VALID，trust_prior。`[deploy]` 实机项无法由 reviewer 离线独立复验；蓝牙连接 + 系统搜索框聚焦场景依赖实施侧在 `docs/findings/d002_meizu_ble_mouse_consumer_ime.md` 记录的魅族 20 + ESP32-S3 真机实证（蓝牙类 `0x000580`、`HOGP state=2`、`KeyboardType: 1`、`-keyb/v/h`、`mInputShown=true`、`mImeWindowVis=3` 且无外接键盘提示条）；`testapp` 源码（`TestFormActivity.kt:13-14`、`TestAdvancedListActivity.kt:51`）已核实显式禁弹软键盘；物理 USB OTG 插线枚举/软键盘实测与第三方 App 输入框抽查已分别正式登记在 `docs/pending/p033_t033_dual_mode_device_verify.md:13-14` 与 `docs/pending/p036_app_ble_hid_device_verification.md:12-13`（`todo`）挂账补验，本轮不宣称已完成物理 OTG 与第三方 App 实测。

coverage = 2 / 3
建议合并前人工抽查 trust_prior 项

verdict: PASS
