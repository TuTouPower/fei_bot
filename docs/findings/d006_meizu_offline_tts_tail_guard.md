# d006 魅族 20 离线中文 TTS 可用且 `onDone` 后扬声器排空约 109–121ms

- 来源：t042 task
- 结论：魅族 20 默认语音引擎 `com.google.android.tts` 内置 9 个本地离线中文音色（`cmn-cn-x-cce-local`、`cmn-cn-x-ssa-local` 等，`LANG_COUNTRY_AVAILABLE = 1`），无需联网即可完成中文播报；但在 `UtteranceProgressListener.onDone` 触发瞬间，`AudioManager.isMusicActive` 仍为 `true`，需继续经过 109–121ms 扬声器音频缓冲才彻底排空。因此提问播报完成后需保留 `220ms` 尾音防回声保护窗（覆盖 121ms 音频缓冲排空 + 室内余响），再向 ESP32-S3 解除静音并开启免唤醒续听。
- 证据：2026-12-03 魅族 20 真机实测 `TextToSpeech` 三组中文短/中/提问句：`init=0, engine=com.google.android.tts, zh=0, zhCN=1, offlineZh=9`；phrase 0（`speakMs=1048`）`activeAtDone=true, tailDrainMs=121ms`；phrase 1（`speakMs=2787`）`activeAtDone=true, tailDrainMs=109ms`；phrase 2（`speakMs=3549`）`activeAtDone=true, tailDrainMs=117ms`。
- 影响：`t042` 端侧 `SpeechCoordinator` 与提问后免唤醒续听统一内置 `220ms`（可注入替换以便单测）播报尾音保护延迟，确保先静默排空扬声器再解除外设静音与触发续听；同步补齐 `p035` 中魅族 20 离线中文 TTS 可用性核验。
- 现状：有效
