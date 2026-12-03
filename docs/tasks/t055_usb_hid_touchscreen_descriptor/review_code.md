# Task review t055（reviewer_focus: 代码）

- task：`t055_usb_hid_touchscreen_descriptor`
- spec：`docs/tasks/t055_usb_hid_touchscreen_descriptor/task.md`
- diff_anchor：`f439669513f6539dd8b0da788b9cf1ffc68cbcbf`
- target：`git diff f439669513f6539dd8b0da788b9cf1ffc68cbcbf`
- round：1
- reviewed_at：2026-12-04T01:18:26+08:00

reviewed_scope: a9ebdc69900a59a5

## Findings

### t055_code_f001 - `AbsMouse::DESCRIPTOR` 中触控集合的 `Physical Minimum/Maximum` 全局项跨集合泄漏至滚轮集合

- 严重度：minor
- 锚点：HID 描述符规范卫生（USB HID 1.11 §6.2.2.7 全局项跨集合持久化语义；不影响 Android 目标行为）
- 位置：`src/firmware/hid_bridge/abs_mouse.h:121-174`
- 问题：`AbsMouse::DESCRIPTOR` 在 Touch Screen 的 X/Y 段设置了 `0x35, 0x00`（`Physical Minimum (0)`）与 `0x46, 0xFF, 0x7F`（`Physical Maximum (32767)`，第 121–122 行）。按 USB HID 1.11 规范，全局项会跨越 `End Collection`（第 141 行）持续生效；紧随其后的独立 `Consumer Control` / `Mouse` 物理滚轮集合（第 145–173 行）未重置 `Physical Minimum (0)` / `Physical Maximum (0)`，导致相对 `X`/`Y`/`Wheel`（逻辑范围 `-127..127`）与 `Button 1..5`（`0..1`）继承了非默认的 `Physical 0..32767` 状态（同仓库 `src/firmware/hid_bridge/ble_hid.h:69-156` 因相对鼠标在先、触控在后而未触发该泄漏）。Linux/Android `hid-input` 对 `EV_REL` 与 `EV_KEY` 忽略物理极值，因此不影响魅族 20 真机行为，但在严格 HID 解析器下语义不洁净。
- 建议：在 `Wheel` 集合前（第 145 行之前）补充 `0x35, 0x00, 0x45, 0x00` 重置 `Physical Minimum/Maximum` 为 `0`（或以 `Push`/`Pop` 隔离 X/Y 的物理范围）。

## 结论

- 本轮新发现：1 条（0 critical、0 important、1 minor）
- 未进表的提示：
    - 文件规模与圈复杂度：`src/firmware/hid_bridge/abs_mouse.h` 190 行（方法 CC ≤ 4）、`src/firmware/hid_bridge/dual_hid.h` 117 行（方法 CC ≤ 3），均未达告警阈值。
    - 测试桩观察（留待测试侧参考）：`tests/unit/hid_session/arduino_stubs.h:206-208` 中 `USBHID::SendReport` 收到 `id == 12`（`WheelReport`）时直接执行 `mouse_buttons = bytes[0]`，若后续新增在按住触控期间同时滚轮的会话用例会误清桩内 `mouse_buttons` 状态，且其返回类型为 `void`（真实 ESP32 SDK `USBHID.h` 与 `tests/unit/firmware_stubs/USBHID.h` 为 `bool`）；现有场景未受影响。
- 总体判断：有线 USB HID 描述符重构为标准 Digitizer 多点触控屏（Report ID 10 + Feature Report ID 11 `MAX_CONTACTS=2`）与独立 `Consumer Control` 滚轮通道（Report ID 12），全范围边界、无实体键盘、错误契约及断连/急停/模式切换/挂起唤醒释放实现正确完整，仅存在 1 条非阻断描述符全局项卫生 minor，同意 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核对 `src/firmware/hid_bridge/abs_mouse.h:20-190`、`src/firmware/hid_bridge/dual_hid.h:47-76` 与 `src/firmware/hid_bridge/hid_bridge.ino:329-416,654-667`，确认改用 Digitizers Touch Screen（`0x0D/0x04`、`0..32767`、`TouchReport` 7B）覆盖按下/移动/长按/滑动/抬起且全程无键盘描述符，并重跑 `pytest tests/unit -q`（458 passed）与真实 ESP32-S3 `arduino-cli compile` 通过。
- AC-002：TICK-VALID，re_verified。核对 `src/firmware/hid_bridge/abs_mouse.h:143-184` 独立 `Consumer Control / Mouse` 滚轮通道（Report ID 12）、`src/firmware/hid_bridge/hid_bridge.ino:196-218,417-425,474-485` 水平滚动/键盘显式拒绝契约及 `src/firmware/hid_bridge/dual_hid.h:71-75` 的 `clear()`/`resetState()` 释放路径，并由 `pytest tests/unit -q` 相关固件单测复验通过。
- AC-003：TICK-VALID，re_verified。在工作区独立复跑 `python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -q`（458 passed）、`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest --rerun-tasks --console=plain`（BUILD SUCCESSFUL）、真实 `arduino-cli compile`（ESP32-S3 镜像 1184620 B 编译通过）及 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）。
- AC-004：TICK-VALID，trust_prior。依赖 `docs/tasks/t055_usb_hid_touchscreen_descriptor/task.md`「未知契约清单」中记录的 2026-12-04 魅族 20 + ESP32-S3 原生 USB OTG 真机实测证据（`/dev/input/event9` 枚举为 `TOUCH | TOUCH_MT | EXTERNAL`、`INPUT_PROP_DIRECT`、`ABS_MT_SLOT: min=0, max=1` 且无 `ROTARY_ENCODER`；`/dev/input/event10` 为 `CURSOR` 滚轮通道；`-keyb/v/h` 与搜狗软键盘正常弹出；`TestInputProbeActivity`/`TestCanvasActivity` 精准命中且 `flags=0`；`hold_reset` 在 51ms 中断长按并抬起）。

coverage = 3 / 4

verdict: PASS

## Round 2 (2026-12-04T01:43:41+08:00)

- task：`t055_usb_hid_touchscreen_descriptor`
- spec：`docs/tasks/t055_usb_hid_touchscreen_descriptor/task.md`
- diff_anchor：`f439669513f6539dd8b0da788b9cf1ffc68cbcbf`
- target：`git diff f439669513f6539dd8b0da788b9cf1ffc68cbcbf`
- round：2
- reviewed_at：2026-12-04T01:43:41+08:00

reviewed_scope: e35158edd3f55c48

## Findings

无（0 条新发现）。

## 结论

- 前轮 finding 复核：`t055_code_f001`（`minor`）仍保留于 `src/firmware/hid_bridge/abs_mouse.h:121-174`；核对 `src/` 相对 Round 1 未作任何改动（与魅族 20 物理 OTG 实测固件及 App 字节完全一致），该非阻断 HID 全局项卫生项已由 `docs/pending/p042_usb_hid_physical_item_reset.md`（`status: todo`）就地跟踪并在 `docs/tasks/t055_usb_hid_touchscreen_descriptor/progress.md` 登记为「遗留 -> `p042`」，不阻断 PASS。
- 本轮新发现：0 条
- 未进表的提示：
    - 测试桩变更复核：`tests/unit/hid_session/arduino_stubs.h:66-69,107-109,158,197-218` 将 `USBHID::SendReport` 返回类型对齐真实 ESP32 SDK 的 `bool`、以 `tud_hid_n_ready(0)`（`usb_mounted && usb_ready`）门控发报并分离 `usb_touch_pressed`（Report ID 10）与 `usb_wheel_buttons`（Report ID 12）；`tests/unit/firmware_stubs/Arduino.h:23`、`tests/unit/firmware_stubs/USBHID.h:11,22,26-35`、`tests/unit/firmware_stubs/WiFi.h:12-18,75-77`、`tests/unit/firmware_stubs/stubs.cpp:23-24,37,48` 与 `tests/unit/firmware_stubs/tusb.h:21-24` 补齐 `tud_hid_n_ready(0)` 门控、`tud_remote_wakeup()` 唤醒计数、`_onGetFeature` 及多客户端回包跟踪。上述改动严格限定在 `tests/unit/` 测试桩层，既未修改 `src/` 生产代码或通信契约，也消除了 Round 1 提示的 `mouse_buttons` 混用观测风险。
    - 文件规模与圈复杂度：`src/firmware/hid_bridge/abs_mouse.h` 190 行（方法 CC ≤ 4）、`src/firmware/hid_bridge/dual_hid.h` 117 行（方法 CC ≤ 3），均未达阈值。
- 总体判断：Round 2 仅补齐 `tests/unit/` 测试及测试桩并完成 `p042` 挂起登记，`src/` 固件与 App 实现及架构文档相对 Round 1 无回归改动，实现完整满足 AC-001..AC-004 且全量构建与测试复验通过，无未解决 critical / important finding，本轮维持 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核对 `src/firmware/hid_bridge/abs_mouse.h:20-190`、`src/firmware/hid_bridge/dual_hid.h:47-76` 与 `src/firmware/hid_bridge/hid_bridge.ino:329-416,654-667` 相对 Round 1 无改动，标准 HID Digitizer 多点触控屏描述符（`0x0D/0x04`、`0..32767`、`TouchReport` 7 字节、`Feature Report ID 11` `MAX_CONTACTS=2`）与全程无实体键盘不变量完整，且 `./src/firmware/build.sh` 与 `pytest tests/unit -q`（466 passed）独立复验通过。
- AC-002：TICK-VALID，re_verified。核对 `src/firmware/hid_bridge/abs_mouse.h:143-184` 独立 `Consumer Control / Mouse` 滚轮通道（`REPORT_ID_WHEEL = 12`）、`src/firmware/hid_bridge/hid_bridge.ino:196-218,417-425,474-485` 水平滚动与 `type`/`key` 显式拒绝契约及 `src/firmware/hid_bridge/dual_hid.h:71-75` 的 `clear()`/`resetState()` 释放路径，并确认 `tests/unit/hid_session/arduino_stubs.h` 与 `tests/unit/firmware_stubs/` 桩更新与硬件行为一致、`pytest tests/unit -q` 全部通过。
- AC-003：TICK-VALID，re_verified。在工作区独立复跑 `./src/firmware/build.sh`（ESP32-S3 镜像 1184620 B 编译通过）、`python3 -m py_compile scripts/*.py tests/e2e/*.py`（退出 0）、`pytest tests/unit -q`（466 passed）、`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug --console=plain`（及 `--rerun-tasks` 重跑 `:app`/`:testapp` JVM 单测 `BUILD SUCCESSFUL`）与 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）全部通过。
- AC-004：TICK-VALID，trust_prior。`src/` 固件与 App 字节相对 Round 1 零变化，沿用 `docs/tasks/t055_usb_hid_touchscreen_descriptor/task.md`「未知契约清单」记录的 2026-12-04 魅族 20 + ESP32-S3 原生 USB OTG 真机实测证据（`/dev/input/event9` 直驱 `TOUCH_SCREEN` 无 `ROTARY_ENCODER`、`/dev/input/event10` 独立 `CURSOR` 滚轮、`-keyb/v/h` 与搜狗软键盘弹出、`TestInputProbeActivity`/`TestCanvasActivity` `flags=0` 精准命中及 `hold_reset` 51ms 中断抬起）。

coverage = 3 / 4

verdict: PASS
