# Test Review — t037 Android App 语音识别接入、本地离线 TTS 与半双工防自激

reviewed_scope: e0fcd4c34a5a8a34

## 范围

新增 `VoiceCodecTest`（5）、`AsrClientTest`（7）、`SpeechCoordinatorTest`（4），共 16 条 JVM 单测；离线门禁 `pytest tests/unit -q` 362 passed、`:app:testDebugUnitTest` 全通过、`assembleDebug` / `lintDebug` 通过、模板契约 393 passed / 1 skipped。

## Findings

本轮零 finding。

## 结论

verdict: PASS

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`VoiceCodecTest` 断言 IMA ADPCM 已知向量、WAV 头几何、连续帧重组、乱序/空段/溢出丢弃及超时复位后可开新会话。
- AC-002：TICK-VALID，re_verified。`AsrClientTest` 用注入的 OkHttp 拦截器核对 POST 端点、Bearer、multipart 载荷中的模型/语言/WAV，并逐项断言配置缺失、非 2xx、超时、传输错误、空文本与坏 JSON 的错误码。
- AC-003：TICK-VALID，re_verified。`SpeechCoordinatorTest` 断言播报前静音、完成/失败/取消/异常四条路径均恰好一次恢复静音，且离线语音包缺失时不静音并提示用户。
- AC-004：TICK-VALID，trust_prior。按用户硬约束未上真机，无设备侧证据；依赖 `p035` 登记待设备空闲后按 `docs/blueprint/testing.md` 补验。

coverage = 3 / 4
