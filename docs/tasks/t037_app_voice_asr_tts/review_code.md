# Code Review — t037 Android App 语音识别接入、本地离线 TTS 与半双工防自激

reviewed_scope: e0fcd4c34a5a8a34

## 范围

相对 `diff_anchor` 的完整交付：`src/app/.../voice/` 下 `voice_codec.kt`、`asr_client.kt`、`tts_controller.kt`、`voice_bridge.kt`，以及 blueprint 文档与 task spec。

## Findings

本轮零 finding。

实施阶段自查发现并已修复一处：Base URL 已含 `/v1` 时端点会拼成 `/v1/v1/...`，已归一化为不重复，并补回归用例。该修复已进入当前被审内容。

## 结论

verdict: PASS

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`VoiceStreamAssembler` 校验序号连续性、空段/乱序/溢出丢弃与 `discard()` 复位；`AdpcmDecoder` 按 IMA ADPCM 解码，`WavEncoder` 生成 44 字节标准头且采样率/声道/位深正确。
- AC-002：TICK-VALID，re_verified。`AsrClient` 以 multipart 提交 WAV/模型/语言并带 Bearer；配置缺失、非 2xx、超时、传输失败、空文本与坏 JSON 均映射为可区分 `AsrError`，`VoiceSession` 通过 `VoiceFeedback` 提示重试。
- AC-003：TICK-VALID，re_verified。`SpeechCoordinator` 在播报前 `setMuted(true)`，`onDone`/`onError`/`cancel()`/`speak` 抛异常路径均经 `finish()` 恰好一次 `setMuted(false)`；离线语音包缺失时不静音并提示下载。
- AC-004：TICK-VALID，trust_prior。`[deploy]` 真机 BLE 收音→ASR→TTS 往返与声学隔离按用户硬约束未上真机；依赖实现侧离线交付与 `p035` 登记，待设备空闲后补验。

coverage = 3 / 4

说明：`MuteControl` / `TtsEngine` 为授权移除 t034/t036 硬依赖后保留的集成接缝，BLE GATT 音频与连接管理的具体绑定留待集成阶段核对。
