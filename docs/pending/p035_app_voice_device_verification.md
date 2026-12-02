---
pid: "p035"
slug: "app_voice_device_verification"
status: "todo"
---
# p035 t037 AC-004 与离线中文 TTS 真机补验

- 来源：t037 遗留（用户硬约束：魅族 20 与 ESP32 板正被其他会话占用，本 task 禁上真机）
- 内容：t037 已离线交付 BLE 音频帧重组与 IMA ADPCM 解码、WAV 封装、OpenAI 兼容 ASR 客户端、系统离线 TTS 与半双工静音协调，并由 JVM 单测覆盖。仍待真机补验：N16R8 + INMP441 + 魅族 20 连续 10 轮唤醒-录音-转写-TTS 播报，核验端到端语音往返、播报期间外放不再次触发误唤醒、微信音视频/音乐外放不受占用；同时核验魅族 20 预装系统 TTS 是否具备可用离线中文语音包，缺失时按 `docs/blueprint/testing.md` 的引导路径处理。与 t034/t036 的 BLE GATT 音频与连接管理接口对齐留待集成阶段核对。
- 处理：未开；待设备空闲后按 `docs/blueprint/testing.md` 补验，结果回填 t037 `progress.md` 并闭环本条。
