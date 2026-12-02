# Task review t034（reviewer_focus: 代码）

- task：`t034_esp32_mic_wake_ble_audio`
- spec：`docs/tasks/t034_esp32_mic_wake_ble_audio/task.md`
- diff_anchor：`3cb68bcc81051086d98daf8307266aaf082d2ac7`
- target：`git diff 3cb68bcc81051086d98daf8307266aaf082d2ac7`
- round：1
- reviewed_at：2026-12-02T23:05:00+08:00

reviewed_scope: 622603165c1ac910

说明：实施方已对新增交付文件执行 `git add -N`，本次 `git diff` 已完整包含 `src/firmware/audio_bridge/audio_bridge.ino`、`src/firmware/hid_bridge/audio.h`、`tests/unit/*` 等正文；报告仅使用仓库相对路径。离线复验命令：`pytest tests/unit/test_firmware_audio.py -q`（10 passed）、`./src/firmware/build_audio.sh`（Flash 23%、RAM 19%）。

## Findings

### t034_code_f001 - PTT 触发的录音在无声/低于阈值语音时永不结束，且无 PTT 释放处理

- 严重度：important
- 锚点：AC-002（触发后持续静音应自动发送结束标记并回到待命态）；失败场景：按下并松开 PTT 后不说话或语音 RMS < 200，录音与数据分包无限持续，结束帧永不发出。
- 位置：`src/firmware/audio_bridge/audio_bridge.ino:70-76`、`src/firmware/audio_bridge/audio_bridge.ino:161-163`、`src/firmware/audio_bridge/audio_bridge.ino:176-181`、`src/firmware/hid_bridge/audio.h:215-219`
- 问题：`startRecording` 只置 sketch 级 `recording=true` 并发送开始帧，未调用 `vad.trigger(now)`。Vad 内部 `recording_` 仅在 `feed()` 观测到 `rms >= threshold_` 时才置位（`audio.h:215-219`），在此之前低能量帧返回 `kNone`。sketch 只在收到 `kSilenceEnd` / `kMaxDurationEnd` 时结束录音（`.ino:178-181`），这两个事件都要求 Vad 内部已处于 recording。因此 PTT 触发后若始终无声（或语音低于阈值），Vad 永不启动，既无静音结束也无最大时长结束；`pttDown && !pttPressed` 只处理按下沿、完全没有释放处理，松开 PTT 不会停止录音。结果：开始帧已发、数据帧持续推送、结束帧缺失，App 侧录音状态机悬挂，直到 BLE 断开或收到静音指令才被 `abortRecording` 中止。单测 `test_vad_starts_on_ptt_and_ends_after_silence` 直接调用 `vad.trigger`，但生产代码从不调用它——测试通过掩盖了接线缺口。
- 建议：在 `startRecording` 中调用 `vad.trigger(now)` 使 Vad 进入 recording 并启动 `startedAt_`（同时处理 PTT 释放边沿：松开时按 PTT 语义结束录音，或至少让静音/最大时长从 PTT 按下时刻起算）。

### t034_code_f002 - AudioFramer::build 在 payload 为空但 length>0 时声明长度大于实际拷贝字节

- 严重度：minor
- 锚点：行为缺陷（协议载荷长度与内容不一致）；失败场景：调用方传入 `payload=nullptr, length>0` 且 `cap>8`，帧头声明 copied 字节，但 `out+8` 保留未初始化栈内容并随 Notify 发出。
- 位置：`src/firmware/hid_bridge/audio.h:320-333`
- 问题：`copied = min(length, cap - kHeaderBytes)` 后仅在 `copied && payload` 时执行 memcpy（`audio.h:332`），而 `out[6..7]` 的 length 字段与返回值均按 `copied` 写入（`audio.h:330-333`）。payload 为 nullptr 时声明长度与实际载荷脱节。`audio_bridge.ino:55-61` 的 `sendFrame` 用栈上 `frame` 组帧，若未来出现该调用形态会泄露未初始化栈字节到 App；当前调用者（开始/结束帧传 nullptr 且 length=0）不可达，故定级 minor。
- 建议：`payload==nullptr && length>0` 时返回 0，或把 copied 归零后再写头，保证「声明长度 == 实际拷贝字节」在任意入参下成立。

### t034_code_f003 - 控制特征值按字节松散匹配 'm'/'u'，含两者的写入会相互抵消

- 严重度：minor
- 锚点：AC-003（静音/恢复指令可靠性）；失败场景：App 或任意已连接客户端写入 `"mute"` / `"unmute"` 或任何同时含 `m`、`u` 的字节串，`muteRequested` 与 `unmuteRequested` 同置位，`applyControl` 先静音后恢复，最终为未静音。
- 位置：`src/firmware/audio_bridge/audio_bridge.ino:119-126`、`src/firmware/audio_bridge/audio_bridge.ino:85-95`
- 问题：`onWrite` 对载荷每个字节做 `if (value[i]=='m') ... if (value[i]=='u') ...`（`.ino:123-124`），无命令帧校验、长度限制或身份鉴权。`applyControl` 固定先处理 mute 再处理 unmute（`.ino:86-94`），同一写入内两者并存时静音被立即撤销。README 约定单字符 `m`/`u`，按协议使用时不受影响，属输入校验缺口而非当前必现故障，定级 minor。
- 建议：只解析首字节且要求 length==1，或非单字节写入直接忽略；在 `applyControl` 中对互斥标志做冲突决策（如 unmute 优先时显式注释契约）。

## 结论

- 前轮 finding 复核：无（Round 1）。
- 本轮新发现：3 条（1 important / 2 minor）。
- 未进表的提示：审查范围内文件行数均低于阈值（`audio.h` 344 < 400，最大测试 `firmware_audio_probe.cpp` 185 < 600），无文件过大/圈复杂度 finding；`Vad::muted` / `feed` 用 `uint32_t` 差值判超时（`audio.h:200,222,229`），`millis()` 约 49.7 天回绕时会误判静音/最大时长结束，极端边缘且无当前可观测危害，仅提示；控制特征值 `BLEPermission::WriteOpen`（`.ino:118`）无鉴权，按用户授权 t033 连接鉴权留待集成阶段核对，非本轮范围；`startRecording` 中 `unmuteRequested` 判据为死代码（`applyControl` 已先清除）。
- 总体判断：AC-002 存在阻断级实现缺口（important finding），AC-004 打勾无实机证据（TICK-VOID），FAIL。
- 系统性 follow-up：已有 `p034`（设备补验）；无跨 task 基础设施缺口需新增 follow-up。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`audio_bridge.ino:134-142` 配置 ESP_I2S 采集，`audio.h` 含 ADPCM 编解码、VAD 状态机、GATT 分帧与 GPIO 4/5/6/7 静态断言避开 26~32；本地重跑 `pytest tests/unit/test_firmware_audio.py -q`（10 passed）与 `./src/firmware/build_audio.sh`（Flash 23%、RAM 19%）通过。
- AC-002：TICK-VOID，re_verified。`audio_bridge.ino:70-76,161-163,176-181` 的 PTT 路径不调用 `vad.trigger`，Vad 仅在 `rms >= threshold_` 才置内部 recording（`audio.h:215-219`），PTT 后持续静音不产生结束事件，结束帧永不发出（见 f001）。
- AC-003：TICK-VALID，re_verified。`audio.h:188-202` 静音置位并在 15 秒后自动解除，`audio_bridge.ino:85-95` 处理恢复指令；本地重跑 mute / unmute / auto-recover 三项单测通过。
- AC-004：TICK-VOID，trust_prior。[deploy] 项按用户硬约束不上真机，挂 `docs/pending/p034_t034_device_audio_verify.md`，无实机语音清晰度、手机外放/通话并发与空中吞吐证据，打勾仅代表离线实现完成。

coverage = 3/4

verdict: FAIL

## Round 2 (2026-12-02T23:20:00+08:00)

reviewed_scope: 6e64727a26a502b3

本轮基于 `git diff 3cb68bcc81051086d98daf8307266aaf082d2ac7`（新增文件已 `git add -N`）与交付文件正文复核，不采信实施方自述。两版 prompt 的评审规则区唯一差异为本轮指纹，规则不变。离线证据本地重跑：`pytest tests/unit/test_firmware_audio.py -q` → 12 passed；`pytest tests/unit -q` → 374 passed；`./src/firmware/build_audio.sh` → 通过（Flash 23%、RAM 19%）。

### 前轮 finding 复核

- t034_code_f001（important，AC-002）：已真修。`audio_bridge.ino:70` 的 `startRecording` 调用 `vad.trigger(now)`，`audio.h:243-247` 的 `start()` 置 `recording_=true` 并启动 `startedAt_` / `silenceAt_`，因此 PTT 触发后的静音帧可经 `feed()` 走到 `kSilenceEnd`（`audio.h:226-232`）或最大时长 `kMaxDurationEnd`（`audio.h:222-225`）；`audio_bridge.ino:159` 新增 PTT 释放边沿 `finishRecording()`；`audio_bridge.ino:79` 的 `finishRecording` 调用 `vad.reset()`。原失败场景（PTT 后无声或低能量语音导致结束帧永不发出、App 状态机悬挂）不再成立，无残留。
- t034_code_f002（minor）：已真修。`audio.h:329` 改为 `payload ? std::min(length, cap - kHeaderBytes) : 0`，payload 为空时 copied=0，头长度字段为 0、返回 8（`audio.h:330-333`）；新增 `framer_null` 探针（`firmware_audio_probe.cpp:178-184`）与 `test_audio_framer_null_payload_declares_zero_length`（`test_firmware_audio.py:155-159`），本地重跑通过。
- t034_code_f003（minor）：已真修。`audio_bridge.ino:119` 增加 `if (!value || length != 1) return;`，仅解析 `value[0]`（`.ino:120-121`），原「写入含 m/u 的字符串相互抵消」场景不再成立。
- t034_test_f001（minor，测试轴）：代码侧配合到位。`audio.h:343-352` 新增 `abortAudioSession` 模板，`audio_bridge.ino:63` 的 `abortRecording` 复用该函数，断链清理由 `firmware_audio_probe.cpp:162-176` 与 `test_firmware_audio.py:134-137` 覆盖（recording / ring / vad / seq 全部归零），本地重跑通过。测试层结论属测试 reviewer 职责，此处仅核对共用函数与可达性。

### 本轮新发现

无。本轴三个 finding 均已消除，修复过程未引入新的 blocker。

### 未进表的提示

- `audio_bridge.ino:22` 的 `kWakeAutoMs = 15` 自 Round 1 起未被引用，属既有死常量，非本轮引入。
- `startRecording` → `vad.trigger` 的 sketch 级接线由代码审阅确认；host 探针直接驱动 `Vad` 而非 `startRecording`，该接线本身无 host 自动覆盖，建议并入 p034 实机/集成回归，非阻断。

### 总体判断

Round 1 blocker（f001）及两项 minor 已真实消除，无新的 critical / important。AC-001 / AC-002 / AC-003 为 TICK-VALID；AC-004 按已批准披露判 TICK-VALID + trust_prior（仅确认离线实现完成，不宣称实机验证，设备验证挂 p034）。本轮 PASS。

### 系统性 follow-up

已有 `p034`（设备补验）；无跨 task 基础设施缺口需新增 follow-up。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`audio_bridge.ino:130-138` 配置 ESP_I2S 采集，`audio.h` 含 ADPCM 编解码、VAD 状态机、GATT 分帧与 GPIO 4/5/6/7 静态断言避开 26~32；本地重跑 `pytest tests/unit/test_firmware_audio.py -q`（12 passed）与 `./src/firmware/build_audio.sh`（Flash 23%、RAM 19%）通过。
- AC-002：TICK-VALID，re_verified。`audio_bridge.ino:65-72` 的 `startRecording` 调用 `vad.trigger(now)` 启动 VAD 计时，`:159` 处理 PTT 释放，`:74-80` 的 `finishRecording` 复位 Vad，`:173-179` 按 `kSilenceEnd` / `kMaxDurationEnd` 发结束帧，`:106-110` 断链经 `abortAudioSession` 清理；VAD 起始/静音/最大时长/断链单测本地重跑通过（见 f001 复核）。
- AC-003：TICK-VALID，re_verified。`audio.h:188-202` 静音置位并在 15 秒后自动解除，`audio_bridge.ino:82-92` 处理恢复指令，`:119-122` 仅接受单字节 `m`/`u`；本地重跑 mute / unmute / auto-recover 单测通过。
- AC-004：TICK-VALID，trust_prior。[deploy] 项按用户硬约束不上真机，设备验证挂 `docs/pending/p034_t034_device_audio_verify.md`，spec 上下文区已批准实机唤醒率/并发 CPU-RAM/空中吞吐由 p034 补验；离线证据为 `build_audio.sh` 编译通过（Flash 23%/RAM 19%）与 12 项 audio 单测。此判定仅确认离线实现完成，不宣称已实机验证。

coverage = 4/4

verdict: PASS
