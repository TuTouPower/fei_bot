---
pid: "p035"
slug: "app_voice_device_verification"
status: "todo"
---
# p035 t037 AC-004 与离线中文 TTS 真机补验

- 来源：t037 遗留（用户硬约束：魅族 20 与 ESP32 板正被其他会话占用，本 task 禁上真机）
- 内容：t037 已离线交付 BLE 音频帧重组与 IMA ADPCM 解码、WAV 封装、OpenAI 兼容 ASR 客户端、系统离线 TTS 与半双工静音协调，并由 JVM 单测覆盖。仍待真机补验：N16R8 + INMP441 + 魅族 20 连续 10 轮唤醒-录音-转写-TTS 播报，核验端到端语音往返、播报期间外放不再次触发误唤醒、微信音视频/音乐外放不受占用；同时核验魅族 20 预装系统 TTS 是否具备可用离线中文语音包，缺失时按 `docs/blueprint/testing.md` 的引导路径处理。与 t034/t036 的 BLE GATT 音频与连接管理接口对齐留待集成阶段核对。
- 2026-12-02 真机记录：已安装最新 App/测试 App 并确认系统媒体回归通过；魅族 20 与 `AI Fei Bluetooth HID` 存在历史配对记录。
- 2026-12-03T01:10:31+08:00 真机复查：系统枚举到 Google 与 Qualcomm 两个 TTS 服务，`tts_default_synth` 未显式设置。当前只确认引擎存在，离线中文语音包和实际播报仍未验证。
- 2026-12-03T10:07:17+08:00 t042 真机复验与接口对齐：`BleVoiceGatt`/`BleGattTransport`/`StandaloneVoiceRuntime` 已完成与固件 `e6e2f001`/`e6e2f002`/`e6e2f003` 的同连接集成；魅族 20 实测确认默认 `com.google.android.tts` 内置 9 个本地离线中文音色（`zhCN=1`）并真实完成三组中文离线播报（`d006`，`onDone` 后扬声器排空 109–121ms，已内置 220ms 尾音保护窗），实测离线播报提问后按序写出加密 BLE `'m'`→`'u'`→`'l'` 全成功（`events=[m=true, u=true, l=true]`）。同步登记 `t042` Round 2 两项 minor 细化（`t042_code_f008` ASR 在途代际校验、`t042_test_f006` 续听取消/8s 超时/FIFO 补测）。
- 2026-12-03T10:41:00+08:00 纯代码细化闭环：已落地 `t042_code_f008`（`VoiceDialogCoordinator` 在 `FLAG_END`、阻塞 ASR 返回与 `taskExecutor` 完成前核验 `followUpToken` 代际，`cancelAll()` 在途触发后丢弃过期转写且不再派发 `runGoal`；`StandaloneVoiceRuntime.shutdown()` 改用 `shutdown()` 让末次 `'u'` 排空）与 `t042_test_f006`（补齐 `AWAITING_FOLLOW_UP` 语音取消、8000ms 无包续听超时与真实 `StandaloneVoiceRuntime` 严格 `'m'`→`'u'`→`'l'` FIFO 单测），全量单测、构建、lint、契约测试与魅族 20 回归全绿。
- 未完成：10 轮真实 INMP441 唤醒-录音-ASR-TTS-续听往返、播报误唤醒、微信音视频并发需物理硅麦与外部 ASR Key 就绪后实测。保持 todo。
- 处理：未开；待物理麦克风与账号配置就绪后补验。
