---
pid: "p034"
slug: "t034_device_audio_verify"
status: "todo"
---
# p034 t034 设备补验：N16R8 + INMP441 语音唤醒与 BLE 音频流

- 来源：t034 AC-004 [deploy] 与未知契约清单的硬件吞吐项；魅族 20 与 ESP32 板被其它会话占用，按用户硬约束本轮仅做离线部分。
- 内容：N16R8 接 INMP441 实测唤醒与 PTT 触发率、VAD 自动断句、ADPCM 解码 WAV 回放清晰度、单句结束无丢包与看门狗复位、手机媒体外放与微信通话保持正常；观察与 BLE HID 并发时的 PSRAM/CPU 占用及 GATT 空中吞吐，核对分包在协商 MTU 下的表现。
- 处理：未开始（设备空闲后补验，回填 t034 的 AC-004 勾选与 task.md 未知契约结论）
