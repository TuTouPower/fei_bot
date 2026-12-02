---
pid: "p033"
slug: "t033_dual_mode_device_verify"
status: "todo"
---
# p033 t033 双模固件真机插拔与 USB/BLE 共存验收

- 来源：t033 AC-004 与「未知契约清单」中 USB HID + BLE HID 同机共存枚举的实机部分；执行期真机（魅族 20 与 ESP32 N16R8 板）被其它会话占用，按用户约束本 task 只做离线部分。
- 内容：设备空闲后烧录 `DUAL_MODE=1` 单份固件至独立供电的 ESP32-S3 N16R8，接魅族 20 实测：(1) OTG 插上时手机枚举 USB 绝对 HID 并由 `tap`/`swipe` 直接命中目标，`status.mode=usb_abs`；(2) 拔掉 OTG 线后板子由供电口保持供电、BLE 保持或快速恢复，`status.mode=ble_rel`，相对 `move`/`click` 继续响应；(3) BLE 断开/会话超时/控制端切换后鼠标、键盘与媒体键全部释放；(4) BLE GATT 私有控制服务在手机侧完成鉴权与编号指令闭环；(5) 手机侧连续快速写入多条 GATT 编号指令（跨核 SPSC 队列临界区在真实双核时序下的并发压测），确认无丢帧、错帧或解析错误。须记录每步实测结果与是否串扰。
- 2026-12-02 真机记录：`DUAL_MODE=1` 双模固件重新编译并通过 `arduino-cli upload` 烧录至 N16R8（14 段写入全部 Hash verified）。安装最新 App 与测试 App 后，`python3 tests/e2e/test_testapp.py` 真机 11/11 通过。手机已与 `AI Fei Bluetooth HID` 保持配对记录。
- 未完成：(1) OTG 插拔需物理线缆，远程无法执行，USB 绝对 HID 枚举与 `usb_abs` 模式未验；(2) 已定位并修复「不广播」——NVS 旧配对状态导致，擦除重刷后 `AI Fei Bluetooth HID` 实测已广播，但 Mac `BleakClient.connect()` 卡在需人工确认的配对弹窗，App 侧 GATT 客户端无 shell 触发入口，鉴权/编号指令/断链释放未验；(3) 跨核并发压测须建立在 GATT 连接之上，未执行。按「通过才销账」保持 todo。
- 处理：未开；仅完成构建/烧录与真机回归基线，五项验收均未通过。
