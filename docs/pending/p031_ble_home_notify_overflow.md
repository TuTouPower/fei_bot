---
pid: "p031"
slug: "ble_home_notify_overflow"
status: "closed"
resolution: "resolved"
reason: "c7451c8 为 BLE home 增加 8 ms 发送节流和宿主回归。90bdcad 恢复手机直连，魅族 20 与双模 ESP32 在 ble_rel 下连续 10 次编号 home 返回 ok，前后 ble=ok。"
fix_ref: "90bdcad"
---
# p031 BLE 模式下固件 home 指令快速连发导致通知溢出

- 现象：在 `USE_BLE_HID=1` 固件实机连续调用 `home` 指令时，首次即返回 `err phone ble unavailable`（0/10 成功），随后触发 `releaseAll()` 与 20ms 后重新恢复。
- 影响：仅影响 BLE 构建下的固件 `home` 指令（Mac 端在 `t032` 中改用两次 `move -656 -656 40` 规避）；`move` / `flick` 使用 `STEP_MS=8` 节流未受影响，USB 构建亦不受影响。
- 根因：`src/firmware/hid_bridge/hid_bridge.ino:258-266` 中 `Kind::kHome` 在 `!USE_ABS_MOUSE` 分支用 `delay(2)` 连续发出 50 次 `mouse.move` 通知，远快于 BLE 连接间隔，触发 `notify()` 返回 `false` 并置 `armedEpoch_ = 0`；同文件内其余多报告循环（`movePaced`、`swipe`）分别受 `STEP_MS=8` 与 `SWIPE_REPORT_FLOOR_MS=2`（仅 USB `USE_ABS_MOUSE` 编译）控制，已扫无其他 BLE 多报告连发位点。
- 测试缺口：宿主机 `tests/unit/hid_session/BLE.h` 默认不模拟通知队列速率限制，真机验证此前未在 BLE 构建下调用 `home`；后续需在固件 `kHome` 的 BLE 分支改用 `STEP_MS` 节流或复用 `movePaced`，并在 host 桩中验证连续发送节流与真机连续 10 次 `home` 通过。
- 线索：`t032` spike 阶段在魅族 20 实测连续调用 `bridge.send("home")` 即在第 1 次触发 `err phone ble unavailable`。
- 2026-12-02 修复与验证：`src/firmware/hid_bridge/hid_bridge.ino` 的 BLE `home` 分支改为 `delay(STEP_MS)`（8ms）节流；`tests/unit/hid_session/BLE.h` 增加可配置的 8ms 通知间隔模拟与失败计数，`session_cases.cpp` 新增 `ble_home_burst`（连续 10 次 `home`），`pytest tests/unit/test_hid_session_firmware.py -q` 31 passed（含新用例）。`./src/firmware/build.sh` 双模固件重新编译通过，`arduino-cli upload` 已烧录到 `/dev/cu.usbmodem5D640089571` 并校验哈希。
- 2026-12-02 补充定位：`esptool` 可正常读芯片 MAC（`84:c7:bb:5b:12:48`），板子未死；此前「不广播」根因是 NVS 残留旧 BLE 配对状态卡住 `bleHid.begin()`。`erase_flash` 后重刷完整镜像，已扫描到 `AI Fei Bluetooth HID` 广播（`E60F2750-9519-F93B-9F80-1C15E5FF9EAD`）。
- 2026-12-03T01:05:37+08:00 真机复验：魅族 20 通过手机 App 的 debug 入口直连 N16R8，系统 HID profile 已连接。`DUAL_MODE=1` 固件报告 `mode=ble_rel`、`usb=asleep`、`ble=ok`。连续 10 次编号 `home` 均返回 `ok`，前后 `status` 均为 `ble=ok`。固件会对执行中丢失就绪状态返回错误，因此本次成功回复也覆盖发送后检查。
- 处理：90bdcad；resolution=resolved；reason=c7451c8 为 BLE home 增加 8 ms 发送节流和宿主回归。90bdcad 恢复手机直连，魅族 20 与双模 ESP32 在 ble_rel 下连续 10 次编号 home 返回 ok，前后 ble=ok。
