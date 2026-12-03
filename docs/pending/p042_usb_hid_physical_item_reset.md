---
pid: "p042"
slug: "usb_hid_physical_item_reset"
status: "todo"
---
# p042 复位 USB HID 滚轮集合 Physical Minimum/Maximum 全局项

- 来源：t055 Round 1 代码评审 minor 发现 `t055_code_f001`（`docs/tasks/t055_usb_hid_touchscreen_descriptor/review_code.md`）
- 内容：在 `src/firmware/hid_bridge/abs_mouse.h:143-173` 的独立 `Consumer Control` / `Mouse` 物理滚轮集合前补充 `0x35, 0x00, 0x45, 0x00`（`Physical Minimum (0)` / `Physical Maximum (0)`）以清除前面 Touch Screen X/Y 段遗留的 `Physical 0..32767` 全局项。Linux/Android `hid-input` 对 `EV_REL` 与 `EV_KEY` 忽略物理极值，不影响魅族 20 真机行为；且代码评审已在无阻断状态下 `PASS`，为保持固件镜像与已完成真机物理 OTG 实测字节完全一致而挂起留待后续固件改动合并重构。
- 处理：未开
