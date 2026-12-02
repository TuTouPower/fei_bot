# d002 魅族 20 在纯鼠标 + 媒体返回键 BLE HID 下不压制搜狗软键盘

- 来源：t043 task
- 结论：ESP32-S3 移除 BLE HID 键盘报告描述符（`TUD_HID_REPORT_DESC_KEYBOARD`）与键盘输入/输出报告，仅保留 `Mouse` 与 `Consumer Control`（`AC_HOME`/`AC_BACK`）并将广播外观设为 `BLE_APPEARANCE_HID_MOUSE`（`0x03C2`）后，魅族 20（Android 16 / Flyme）清除旧配对重连并保持「输入设备」开关开启时，将外设识别为非字母类鼠标（蓝牙类 `0x000580`、`KeyboardType: 1`、全局配置 `-keyb/v/h`），系统搜索框聚焦时搜狗完整软键盘正常弹出，无「Shift + 空格」外接实体键盘提示条。
- 证据：2026-12-03 真机实验（ESP32-S3 N16R8 + 魅族 20）：取消旧配对并重配后 `dumpsys bluetooth_manager` 显示 `XX:XX:XX:XX:12:49 [ LE ][ 0x000580 ] AI Fei Bluetooth HID`、`HOGP connection state=2`；`dumpsys input` 显示 `AI Fei Bluetooth HID Mouse` + `Consumer Control` 且 `KeyboardType: 1`；`dumpsys activity` 显示 `mGlobalConfiguration` 为 `-keyb/v/h`；系统设置搜索框聚焦后 `dumpsys input_method` 显示 `mCurId=com.sohu.inputmethod.sogou.meizu/.SogouIME`、`mInputShown=true`、`mImeWindowVis=3`，实机截屏确认搜狗九键完整弹出且无外接键盘提示条。
- 影响：`t043` 默认纯鼠标固件无需剥离 `Consumer Control` 返回/回桌面功能键；后续 `t040` / `t044` / `t041` 可继续复用 `homescreen` 与 `back` 硬件功能键。
- 现状：有效
