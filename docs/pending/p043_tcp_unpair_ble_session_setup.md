---
pid: "p043"
slug: "tcp_unpair_ble_session_setup"
status: "closed"
resolution: "resolved"
reason: "将 tcp_unpair_clears_owner_and_reports_clear_failure 移至独立 BLE 前置块（先置 usb_mounted=false、setup() 与 pairPhone(1) 后再 openAuthenticatedSession()），并在失败与成功 unpair 后均校验 releaseAll()；pytest tests/unit/test_hid_session_firmware.py（66 passed）、Gradle 构建与单测及模板契约测试（393 passed, 1 skipped）全通过。"
fix_ref: "main"
---
# p043 隔离 tcp_unpair BLE 解绑测试前置 USB 状态

- 现象：`t050` 新增的 `wifi_debug-tcp_unpair_clears_owner_and_reports_clear_failure` 在 `t055` 合入后触发 `checkReleased()` 断言失败（`!usb_touch_pressed`）。
- 影响：`tests/unit/hid_session/session_cases.cpp` 中该解绑用例与 `t055` 分离后的有线 USB 触控状态校验不兼容。
- 根因：该用例原本挂在共用 `openAuthenticatedSession()` 之后，在 `usb_mounted == true`（`usb_abs`）下触发 `mouse.press()`，紧接着未释放 USB 就直接把 `usb_mounted` 设为 `false` 切换到 BLE 配对；已全量扫描 `tests/unit/hid_session/session_cases.cpp` 全部 27 处 `usb_mounted = false`，确认为唯一遗漏位点（已扫无同类）。
- 测试缺口：须将 `tcp_unpair_clears_owner_and_reports_clear_failure` 移至独立 BLE 路径前置块（在 `usb_mounted = false`、`setup()` 与 `pairPhone(1)` 之后建立按压并在失败/成功解绑时分别验证 `releaseAll()` 释放效果），并用全量单测复验。
- 线索：合入验证时 `pytest tests/unit/test_hid_session_firmware.py -k tcp_unpair_clears_owner_and_reports_clear_failure`。
- 处理：main；resolution=resolved；reason=将 tcp_unpair_clears_owner_and_reports_clear_failure 移至独立 BLE 前置块（先置 usb_mounted=false、setup() 与 pairPhone(1) 后再 openAuthenticatedSession()），并在失败与成功 unpair 后均校验 releaseAll()；pytest tests/unit/test_hid_session_firmware.py（66 passed）、Gradle 构建与单测及模板契约测试（393 passed, 1 skipped）全通过。
