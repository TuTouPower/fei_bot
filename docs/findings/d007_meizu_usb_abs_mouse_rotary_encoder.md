# d007 魅族 20 将 USB 绝对鼠标描述符误判为旋钮导致有线触控丢弃

- 来源：日常真机验收（2026-12-03 魅族 20 + ESP32-S3 N16R8 `t047` 合一固件物理 USB OTG 联调）
- 结论：ESP32-S3 USB HID 若使用 `Generic Desktop / Mouse`（`0x05, 0x01, 0x09, 0x02`）搭配 16 位绝对 `X/Y` 与相对滚轮，Android `EventHub` 会将其误分类为 `ROTARY_ENCODER | EXTERNAL`；尽管内核收到精确绝对坐标，Android 不会向应用投递任何触摸或点击事件。同板采用 HID Digitizer 多点触控屏描述符（Usage Page `0x0D`）的 BLE 路径则被正确分类为 `TOUCH | TOUCH_MT | EXTERNAL` 并实现亚像素命中。
- 证据：2026-12-03 实机以双头 Type-C 数据线直连 ESP32-S3 原生 USB 口与魅族 20，`dumpsys usb` 确认 `host_connected=true`、`VID=0x303A / PID=0x1001`、`mode="usb_abs", usb="ok", ble="ok", keyboard=false`、`-keyb/v/h`；下发 `exec:tap 500 314` 与 `exec:swipe 350 314 650 314 300` 后 `dumpsys input` 显示 `88: Espressif Systems ESP32S3_DEV Mouse`，`Classes: ROTARY_ENCODER | EXTERNAL`，`AbsState: ABS_X=16384, ABS_Y=10256`，而测试画板 `TestInputProbeActivity` 收到 `0` 个 `MotionEvent`。同机对比蓝牙 `ble_abs` 路径（`92: AI Fei Bluetooth HID`，`Classes: TOUCH | TOUCH_MT | EXTERNAL`）点击 `(540.0, 754.0)` 实测命中 `(540.0, 753.6)`（`source=TOUCHSCREEN`, `tool=FINGER`, `flags=0`）。
- 影响：影响 `src/firmware/hid_bridge/abs_mouse.h` 及 `p033`/`p036` 有线 `usb_abs` 验收；后续由 `t055` 将有线 USB 绝对指针升级为标准 HID Digitizer 触控屏描述符并分离滚轮报告。
- 现状：有效
