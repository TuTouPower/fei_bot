# Task review t034（reviewer_focus: 测试）

- task：`t034_esp32_mic_wake_ble_audio`
- spec：`docs/tasks/t034_esp32_mic_wake_ble_audio/task.md`
- diff_anchor：`3cb68bcc81051086d98daf8307266aaf082d2ac7`
- target：`git diff 3cb68bcc81051086d98daf8307266aaf082d2ac7`
- round：1
- reviewed_at：2026-12-02T22:45:58+08:00

reviewed_scope: 622603165c1ac910

## Findings

### t034_test_f001 - BLE 断链清理缺少对应离线单测

- 严重度：minor
- 锚点：AC-002「BLE 断开时立即中止当前录音并清理缓冲区」；`docs/tasks/t034_esp32_mic_wake_ble_audio/task.md:57` 测试策略明确把「BLE 断链清理」列为离线单测项。
- 位置：`tests/unit/test_firmware_audio.py:46-146`（10 项测试均无断链场景）；生产胶水 `src/firmware/audio_bridge/audio_bridge.ino:63`、`src/firmware/audio_bridge/audio_bridge.ino:109-111`。
- 问题：`test_firmware_audio.py` 覆盖 `ring.clear`、`vad.reset`、`framer.reset` 各原语，但未触达 `audio_bridge.ino:63` 的 `abortRecording()` 组合逻辑，也未触达 `onDisconnect` 回调（`audio_bridge.ino:109-111`）。`abortRecording()` 位于依赖 Arduino/BLE 全局的 `.ino` 胶水层，host 探针无法直接编译，属测试基础设施缺口。AC-002 的其余行为（PTT/唤醒触发、静音与最大时长结束）已由真实测试覆盖，缺的是单个 case，不构成假绿或降低既有覆盖。
- 建议：把 abort 组合逻辑下移到 `src/firmware/hid_bridge/audio.h`（如 `AudioSession::abort()`），在 `tests/unit/firmware_audio_probe.cpp` 增 `abort` 模式并补一条断言（recording 归零且 ring/vad/framer 复位）；最小修复为新增一条覆盖「断链→中止+清理」的单测。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮。
- 改测方向复核：无。全部为新增文件，未修改既有测试；无「迁就实现」的改测，无红灯归因问题。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - `tests/unit/firmware_audio_probe.cpp` 的 `limitsScenario` 只打印 `isReservedPin(kPinI2sSck)`，未正向验证 `isReservedPin(26..32)==true`。`src/firmware/hid_bridge/audio.h` 的 static_assert 已保证所用 4 脚避开保留区，AC-001 仍成立，仅属可选覆盖增强。
    - 静音期抑制唤醒词的门控由 `Vad.trigger`/`Vad.feed` 验证（`tests/unit/test_firmware_audio.py:110`、`:123`）；`WakeWord.feed` 自身的静音门控只在 `src/firmware/audio_bridge/audio_bridge.ino` 的 `!muteRequested &&` 处，未单独测试，可选增强。
- 总体判断：无危险模式、无假绿；探针以 `-I src/firmware/hid_bridge` 编译真实生产 `audio.h`，10 项断言逐条核对通过，离线构建可独立复现；仅 1 条 minor 覆盖缺口，全部 AC 在测试轴 TICK-VALID，判 PASS。AC-004 按用户硬约束不上真机，实机验证挂 `p034`，不视为已实机验证。
- 系统性 follow-up：无。设备补验已由 `docs/pending/p034_t034_device_audio_verify.md`（p034，todo）跟踪，非测试基础设施缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。以 g++ `-I src/firmware/hid_bridge` 重编 `tests/unit/firmware_audio_probe.cpp` 并逐条核对断言：`pins=4,5,6,7`、`reserved=0`、ADPCM `ratio=3.88`/`max_error=1015`、起止帧 `41460101`/`41460102` 与 4→2 字节截断均命中；`pytest tests/unit/test_firmware_audio.py -q` 实测 10 passed；独立重跑 `./src/firmware/build_audio.sh` 复现 Flash 23%/RAM 19%，证实 I2S 采集、压缩编码、VAD 与 BLE GATT 服务编入固件。
- AC-002：TICK-VALID，re_verified。重跑探针并核对 `test_vad_starts_on_ptt_and_ends_after_silence`、`test_vad_ends_at_max_utterance_duration`、`test_wake_template_matches_envelope_and_rejects_silence`，PTT/唤醒触发、持续静音结束、最大时长结束输出与断言一致；断链清理胶水未被单测覆盖见 f001（minor），不构成假绿，打勾仍成立。
- AC-003：TICK-VALID，re_verified。重跑 `test_vad_mute_aborts_recording_and_explicit_unmute_restores_trigger` 与 `test_vad_mute_auto_recovers_without_unmute_command`，静音中止录音、显式恢复触发与 15 秒超时自动恢复的输出与断言一致。
- AC-004：TICK-VALID，trust_prior。[deploy] 实机验证按用户硬约束本轮未执行，打勾仅代表离线实现完成；reviewer 无法独立复验 INMP441 采集信噪比、唤醒率、并发 CPU/RAM、GATT 空中吞吐及手机外放/通话状态，依赖 `./src/firmware/build_audio.sh` 离线编译通过（Flash 23%/RAM 19%）与 `docs/pending/p034_t034_device_audio_verify.md`（p034，todo）待设备空闲补验；本轮不宣称已实机验证。

coverage = 3 / 4

verdict: PASS

## Round 2 (2026-12-02T23:20:00+08:00)

reviewed_scope: 6e64727a26a502b3

- 前轮 finding 复核：`t034_test_f001`（minor，BLE 断链清理胶水层缺测试）已消除。以 diff 与代码实证：abort 组合逻辑从 `src/firmware/audio_bridge/audio_bridge.ino` 下移到生产 `src/firmware/hid_bridge/audio.h:345-352` 的 `abortAudioSession()`；sketch 的 `abortRecording()`（`audio_bridge.ino:63`）改为委托该函数，断链回调（`audio_bridge.ino:108`）与订阅守卫（`audio_bridge.ino:155`）沿用同一实现。探针新增 `abort` 模式（`tests/unit/firmware_audio_probe.cpp:162`）调用同一函数，`test_abort_audio_session_clears_recording_buffer_and_framer`（`tests/unit/test_firmware_audio.py:134`）断言 recording/ring/vad/framer 四态全复位。独立运行探针输出 `recording=0 ring=0 vad=0 seq=0`，与断言一致。
- 本轮新发现：0 条。code reviewer f002 的覆盖 `test_audio_framer_null_payload_declares_zero_length`（`tests/unit/test_firmware_audio.py:155`）核对生产 `AudioFramer::build`（`audio.h:329`）：null payload 时 `copied=0`，探针输出 `bytes=8 hex=4146010000000000`，断言成立。无恒真/弱化断言、无 mock 被测逻辑、无 skip/only。
- 改测方向复核：无「迁就实现」的改测。原有 10 项断言原样保留；新增两项覆盖的是生产缺陷修复后的行为与新下移的 `abortAudioSession()`，属新增覆盖而非改预期。
- 未进表的提示：`test_audio_framer_null_payload_declares_zero_length` 仅核对长度字段与返回字节数，未断言 flags/序列号（f002 聚焦长度字段）；可选扩展，不构成 finding。
- 总体判断：Round 1 minor 已消除，本轮 0 条新 finding；4 条 AC 在测试轴全部 TICK-VALID，verdict PASS。AC-004 仍按用户硬约束不上真机，实机验证挂 p034，不宣称已实机验证。
- 系统性 follow-up：无；设备补验仍由 `docs/pending/p034_t034_device_audio_verify.md`（p034，todo）跟踪。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。以 g++ `-I src/firmware/hid_bridge` 重编探针（含新增 `abort`、`framer_null` 模式）并逐条核对断言；`pytest tests/unit/test_firmware_audio.py -q` 实测 12 passed、`pytest tests/unit -q` 374 passed、`pytest .repo_template/tests -q -m contract` 393 passed / 1 skipped；独立重跑 `./src/firmware/build_audio.sh` 复现 Flash 23%/RAM 19%，I2S 采集、ADPCM 编解码、VAD、BLE GATT 与分包长度字段（`audio.h:329` null payload → `copied=0`）均经生产代码验证。
- AC-002：TICK-VALID，re_verified。PTT/唤醒触发、持续静音结束、最大时长结束断言与探针输出一致；Round 1 f001 已修复——`abortAudioSession`（`audio.h:345-352`）由 sketch 与探针共用，`test_abort_audio_session_clears_recording_buffer_and_framer` 独立复验 recording/ring/vad/framer 四态全复位，`abort` 模式输出 `recording=0 ring=0 vad=0 seq=0`；BLE 断链清理不再仅依赖 `.ino` 胶水层编译。
- AC-003：TICK-VALID，re_verified。重跑 `test_vad_mute_aborts_recording_and_explicit_unmute_restores_trigger` 与 `test_vad_mute_auto_recovers_without_unmute_command`，静音中止录音、显式恢复触发与 15 秒超时自动恢复的输出与断言一致（12 passed 含这两项）。
- AC-004：TICK-VALID，trust_prior。[deploy] 实机验证按用户硬约束本轮仍未执行，打勾仅代表离线实现完成；reviewer 无法独立复验 INMP441 采集信噪比、唤醒率、并发 CPU/RAM、GATT 空中吞吐及手机外放/通话状态，依赖 `./src/firmware/build_audio.sh` 离线编译通过（Flash 23%/RAM 19%）与 `docs/pending/p034_t034_device_audio_verify.md`（p034，todo）待设备空闲补验；本轮不宣称已实机验证。

coverage = 3 / 4

verdict: PASS
