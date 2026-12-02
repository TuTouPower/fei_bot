---
pid: "p030"
slug: "ble_hid_executor"
status: "closed"
resolution: "transferred"
reason: "已核实当前固件仅支持 USB HID，BLE 执行端与目标手机验证转交 t031。"
fix_ref: "t031"
---
# p030 蓝牙 HID 执行端

- 来源：用户提出（希望去掉 ESP32 到手机的连线，改用蓝牙）
- 内容：当前执行端只实现 USB HID。ESP32-S3 仅支持 BLE，需要新增 BLE HID（HID over GATT）执行端：设备能力描述、首次配对与自动重连、按键与鼠标状态上报、坐标模式选择。改蓝牙后板子不再由手机 USB 供电，需独立电源；Mac 到板子的 Wi-Fi 指令通道与 Mac 侧协议保持不变。风险：Android 对 BLE 绝对鼠标支持弱，定位精度与延迟明显不如 USB，部分 ROM 配对兼容性差。建议 USB 链路真机验收通过后，再按实测体验决定是否实施。
- 处理：t031；resolution=transferred；reason=已核实当前固件仅支持 USB HID，BLE 执行端与目标手机验证转交 t031。
