# Task review t050（reviewer_focus: 代码）

- task：`t050_esp32_ble_pairing_window`
- spec：`docs/tasks/t050_esp32_ble_pairing_window/task.md`
- diff_anchor：`6b57bf9e313c6bd07d61481123e563247c744bf1`
- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：1
- reviewed_at：2026-12-03T21:14:00+08:00

reviewed_scope: df993519fbf69198

## Findings

### t050_code_f001 - `VoiceSession::abort()` 未清零 `heardSpeech_`，导致启用语音的生产固件在任意一次说话后永久锁死实体按键 8 秒解绑重置

- 严重度：important
- 锚点：AC-003；生产固件（`ENABLE_VOICE=1`）在用户任意一次唤醒或 PTT 说话结束后，实体按键长按 8 秒本地解除绑定功能永久失效，即使断开旧手机连接也无法再触发重开配对窗。
- 位置：`src/firmware/hid_bridge/voice_session.h:13,20-28,51,74-79`、`src/firmware/hid_bridge/voice_service.h:256-270`、`src/firmware/hid_bridge/pairing_window.h:117-118`
- 问题：`src/firmware/build.sh:32` 以 `-DENABLE_VOICE=1` 编译生产固件，按键轮询由 `VoiceService::pollButton`（`src/firmware/hid_bridge/voice_service.h:259`）执行，将 `state.stream.recording()` 与 `state.stream.heardSpeech()` 传入 `PairingResetButton::poll()`。`VoiceSession::feed()` 在检测到人声（`rms >= kSpeechThreshold`）后置 `heardSpeech_ = true`（`voice_session.h:51`），但 `stop()` 调用的 `abort()`（`voice_session.h:74-79`）仅调用 `abortAudioSession(ring_, vad_, framer_, recording_)`，从未清零 `heardSpeech_`；`heardSpeech_` 仅在下次 `trigger()` 成功发送 `kStart` 之后才重置（`voice_session.h:28`）。因此一旦发生过一次有效说话，无论是正常结束（`stop`）、静音中止还是蓝牙断开（`syncLink` 调用 `state.stream.abort()`），`heardSpeech_` 均永久保持 `true`。当用户随后在断连态（`ready == false`，不会进入 `voice_service.h:265` 的 `trigger()`）或静音态长按实体按键 8 秒准备重置绑定时，`PairingResetButton::poll()` 在 `pairing_window.h:117-118` 因 `hasSpeech == true` 锁死 `blockedBySpeech_ = true` 并直接返回 `false`。`tests/unit/test_hid_session_firmware.py:61-62` 以 `-DENABLE_VOICE=0` 编译绕开了 `VoiceService`，而 `tests/unit/firmware_wake_probe.cpp:160-168` 在 `voice.stop(send)` 后硬编码传入 `false, false` 而未传 `voice.recording(), voice.heardSpeech()`，掩盖了该缺陷。
- 建议：在 `VoiceSession::abort()`（`src/firmware/hid_bridge/voice_session.h:79`）中显式复位 `heardSpeech_ = false;`（并可同步归零 `speechWaitMs_ = kSpeechWaitMs`），同时让 `tests/unit/firmware_wake_probe.cpp:160-168` 改为传入 `voice.recording(), voice.heardSpeech()` 复验断连/停录后的按键重置。

### t050_code_f002 - `BleHid::service()` 与 `BleHid::onConnect()` 存在跨核 `uint32_t` 时间戳下溢竞态，可瞬间误断新连入设备

- 严重度：important
- 锚点：AC-001 / AC-002；外设在 180 秒配对窗内首次配对或窗口关闭后主人手机回连握手期间，可能在第 0ms 被 `service()` 误判为 10 秒握手超时并立即断开。
- 位置：`src/firmware/hid_bridge/ble_hid.h:51-53,224-241`
- 问题：`hid_bridge.ino:36` 固定主循环运行在 Core 1，而 ESP32 NimBLE GAP 回调 `server_.onConnect` 运行在 Core 0 的 NimBLE host 任务。`BleHid::service()` 在入口读取 `const uint32_t now = millis();`（`ble_hid.h:225`），随后加锁 `stateMux_` 并可能执行涉及 NVS 擦除的 `pruneUnauthorizedBonds()`（耗时可达毫秒级），再于 `ble_hid.h:235-239` 读取 `peer_.load()` 并计算 `static_cast<uint32_t>(now - handshakeStarted_.load()) >= 10000`。若 Core 0 的 `onConnect` 在 Core 1 读完 `now` 之后（跨过至少 1ms 系统 tick）执行 `handshakeStarted_.store(millis()); peer_.store(peer.getHandle());`（`ble_hid.h:51-53`），则 `handshakeStarted_.load() > now`；无符号 32 位减法 `now - handshakeStarted_.load()` 下溢为 `0xFFFFFFFF` 级别大值（`>= 10000`），导致 `service()` 立即调用 `server_.disconnect(handle)` 掐断刚建立的连接。
- 建议：在 `onConnect` 中使用 `memory_order_release` 于写入 `handshakeStarted_` 之后发布 `peer_`，并在 `BleHid::service()` 读取 `peer_.load(std::memory_order_acquire)` 与 `handshakeStarted_.load()` 之后重新取样 `const uint32_t checkNow = millis()`（或以有符号/半程回绕检查排除 `checkNow` 早于 `started` 的情况）再判定 10 秒握手超时。

### t050_code_f003 - `BleHid::begin()` 注册的 `onSecurityRequest` 在 ESP32-S3 NimBLE 后端不会被调用

- 严重度：minor
- 锚点：代码正确性与安全策略可维护性；已绑定设备断连广播期间，陌生设备发起 Just Works 配对时不会在 SMP 请求阶段被拒，而是完成密钥交换进入 `onIdentity` 后才被断开并清理 bond。
- 位置：`src/firmware/hid_bridge/ble_hid.h:34-38`
- 问题：实查 `esp32:esp32@4.0.0` 平台 BLE 库，`esp32s3` 启用 `CONFIG_BT_NIMBLE_ENABLED=y`，`BLESecurity::onSecurityRequest` 设置的 `securityRequestCb` 仅在 `BLESecurity.bluedroid.cpp` 中调用，NimBLE 后端从不触发该回调。因此虽然 `onIdentity` + `pruneUnauthorizedBonds()`（`ble_hid.h:73-82,403-416`）最终会断开非主人设备并删除其 bond、保证主人记录不被覆盖，但 `onSecurityRequest` 本身在当前目标芯片上是死钩子，且会在宿主测试桩（`tests/unit/hid_session/BLE.h`）中制造「SMP 请求阶段已拦截」的假象。
- 建议：若保留 Bluedroid 兼容注释可注明该回调仅作辅助；同时在注释与宿主桩测试中避免假定 NimBLE 一定在 `onSecurityRequest` 提前拦截（须确保 `onIdentity` + `pruneUnauthorizedBonds` 单独即可阻断非主人链路）。

### t050_code_f004 - `src/firmware/hid_bridge/README.md` 未同步记录配对安全窗与 `unpair` 协议契约

- 严重度：minor
- 锚点：文档与实现一致性；固件协作者或 CLI 使用者查阅协议文档时无法获知 `unpair` 指令、180s 配对窗行为及 `status` 新增字段。
- 位置：`src/firmware/hid_bridge/README.md:70,96-118`
- 问题：本次改动在固件控制协议新增 `unpair` 指令、`status` 新增 `ble_paired` / `pairing_window_open` / `pairing_window_remaining_sec` 字段，并在 GPIO 7 上增加了空闲连续按住 8 秒触发本地解绑的规则，但 `src/firmware/hid_bridge/README.md` 的状态描述（第 70 行）与命令表（第 96–118 行）仍停留在旧版。
- 建议：在 `src/firmware/hid_bridge/README.md` 补充 `unpair` 命令、`status` 新字段说明以及 180 秒配对窗与 GPIO 7 八秒重置说明。

### t050_code_f005 - GATT `unpair` 在执行清除前即回发 `ok` 且忽略 `bleHid.unpair()` 返回值

- 严重度：minor
- 锚点：健壮性与异常状态一致性；若 NVS 擦除失败，客户端已收到 `ok` 并本地清会话，但固件下次上电仍会从 NVS 读出旧主人绑定。
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:615-617,669-677,780-786`
- 问题：`runGattCommand` 对 `Kind::kUnpair` 直接返回 `"ok"`（第 615–617 行），`loop()` 发送 `id ok` 并延时 60ms 后才调用 `performControlledUnpair()`（第 781–785 行），而 `performControlledUnpair()` 忽略了 `bleHid.unpair()` 返回的 `preferences_.clear()` 布尔结果（第 671 行）。虽然需要先发送通知再断开连接，但持久层擦除（`preferences_.clear()` 与 `pairing_.reopenWindow`）其实可以先于回复执行，失败时直接返回 `err unpair failed` 并保持断开/重播逻辑有序。
- 建议：拆分 `bleHid.unpair()` 中的「NVS 擦除 + 状态重开窗 + 删 bond」或至少检查 `preferences_.clear()` 结果后再向客户端回发 `"ok"`，失败时返回明确错误码，然后再延迟断连并重启广播。

## 结论

- 本轮新发现：5 条（critical 0 条，important 2 条，minor 3 条）
- 未进表的提示：
    - **文件过大阈值命中**（按规则不进 finding 表）：
        - `src/firmware/hid_bridge/hid_bridge.ino`：838 行（本 task 净增 42 行，突破 800 行 important 阈值，建议拆分 Wi-Fi 调试服务、GATT 分发与输入命令执行模块）
        - `src/firmware/hid_bridge/ble_hid.h`：494 行（本 task 净增 134 行，达 400 行 minor 阈值，建议拆分 HID 描述符常量与配对生命周期管理）
        - `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`：486 行（本 task 净增 34 行，达 400 行 minor 阈值）
        - `scripts/hid_client.py`：496 行（本 task 净增 12 行，达 400 行 minor 阈值）
        - `tests/unit/hid_session/session_cases.cpp`：976 行（测试文件，本 task 净增 223 行，达 600 行 minor 阈值）
    - **函数圈复杂度提示**（按规则不进 finding 表）：
        - `PairingResetButton::poll`（`src/firmware/hid_bridge/pairing_window.h:97-122`）：CC 约 12（>= 10）
        - `BleHid::service`（`src/firmware/hid_bridge/ble_hid.h:224-258`）：CC 约 13（>= 10）
        - `parse_hid_status`（`scripts/hid_client.py:35-68`）：CC 约 14（>= 10）
        - `loop()`（`src/firmware/hid_bridge/hid_bridge.ino:729-838`）与 `AgentSettingsActivity::onCreate`（`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:102-312`）：CC 均 >= 15 且本 task 新增分支，建议拆分子函数
    - **范围外 / 局部观察**：`StandaloneAgentHost.unpairPeripheral()`（`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:189-195`）与 `AgentSettingsActivity.renderPeripheral()`（`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:159-160`）在解绑断连后直接固定显示 `180 秒` 快照且不再倒计时，属于轻微 UI 提示，可后续顺手优化；其余 7 视角（安全鉴权校验、`hid_protocol.kt`/`hid_client.py` 边界类型校验、资源与性能开销、既有三路径指针与多唤醒词兼容）经排查未见额外阻塞缺陷。
- 总体判断：存在 2 条阻断级 `important` 缺陷（`t050_code_f001` 导致启用语音的生产固件说话后永久失效实体按键 8 秒解绑，`t050_code_f002` 存在跨核无符号时间下溢误断新连接风险），且 AC-003 在生产语音配置下未真实成立，判定 FAIL。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核实 `PairingWindow` 180 秒倒计时闭窗、`BleHid::onIdentity` 首个 bonded+encrypted 设备落盘 NVS `"phone"`、`BleHid::service()` 超时停播拒连及 `statusJson()` 状态字段，并重跑 `pytest tests/unit -q`（486 passed）与 `./src/firmware/build.sh`（1193700 bytes）通过（另见 `t050_code_f002` 跨核握手竞态须修复）。
- AC-002：TICK-VALID，re_verified。核实 `PairingWindow::allowsConnection`/`shouldAdvertise` 对已绑定主人持久豁免、`BleHid::onIdentity` + `pruneUnauthorizedBonds()` 拒绝非主人且保护 NVS 主人记录不被覆盖，并重跑 `pytest tests/unit -q` 与 `./src/app` 单元测试/lint 验证通过（另见 `t050_code_f002` 跨核竞态）。
- AC-003：TICK-VOID，re_verified。核实未鉴权/已鉴权 `unpair` 命令与断连释放逻辑成立，但查证生产配置 `-DENABLE_VOICE=1` 下 `VoiceSession::abort()`（`src/firmware/hid_bridge/voice_session.h:79`）未清零 `heardSpeech_`，导致任意语音发言后 `VoiceService::pollButton`（`src/firmware/hid_bridge/voice_service.h:259`）永久传入 `hasSpeech=true` 而锁死 8 秒实体按键重置，AC-003 实体按键重置语义在真实语音固件中失效。
- AC-004：TICK-VALID，trust_prior。已完成代码对照、离线固件构建（`./src/firmware/build.sh`）及 Android/Python 离线门禁复验，单板与魅族 20 真机空口配对、180s 后断连重连及 GATT `unpair` 重配闭环依据 `docs/tasks/t050_esp32_ble_pairing_window/progress.md` 实机验收记录（`[deploy]` 项，未独立连板复测）。

coverage = 3 / 4

verdict: FAIL

## Round 2 (2026-12-03T22:07:03+08:00)

- diff_anchor：`6b57bf9e313c6bd07d61481123e563247c744bf1`
- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：2
- reviewed_at：2026-12-03T22:07:03+08:00

reviewed_scope: 8ba552f906cb858f

### Findings

#### t050_code_f006 - GATT `unpair` 在 NVS 清除后若回包前链路断开，漏执行 `finishUnpair()` 导致持久态与内存/bond 分裂

- 严重度：minor
- 锚点：健壮性与异常状态一致性；若客户端发送 `<id> unpair` 且 `runGattCommand` 中的 `bleHid.clearStoredOwner()` 已成功擦除 NVS `"phone"`，但在 `loop()` 判定 `link == bleHid.ownerLink()` 之前蓝牙链路断开，则 RAM 绑定态与旧 bond 未清理、180s 配对窗未重开。
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:615-618,782-796`、`src/firmware/hid_bridge/ble_hid.h:264-298`
- 问题：`runGattCommand()` 处理 `Kind::kUnpair` 时先调用 `bleHid.clearStoredOwner()` 擦除 NVS `"phone"` 并返回 `"ok"`（`hid_bridge.ino:615-617`）；随后 `loop()` 在 `link == bleHid.ownerLink()` 为真时发送回包并调用 `bleHid.finishUnpair()` 与 `resetControlAfterUnpair()`（`hid_bridge.ino:784-792`）。但若 BLE 链路在 `releaseAll()` 通知或 `preferences_.clear()` 写闪存期间恰好断开，Core 0 `onDisconnect` 将 `authorized_` 置为 `NO_PEER` 导致 `bleHid.ownerLink() != link`，`loop()` 走入 `else { releaseAll(); break; }`（`hid_bridge.ino:793-796`），跳过 `finishUnpair()` 与 `resetControlAfterUnpair()`。此时 NVS 已空，但 RAM 中的 `pairing_.owner_` 仍保留旧主人、旧 BLE bond 未删除、`pairingWindowOpen()` 维持 `false`，新手机在板子重启前无法配对。
- 建议：在 `hid_bridge.ino:793` 的 `else` 分支中，当 `out.command.kind == aifei::Kind::kUnpair && reply == "ok"` 时仍调用 `bleHid.finishUnpair()` 与 `resetControlAfterUnpair()`（仅跳过 `notifyReply` 与 `delay(60)`），确保已提交到 NVS 的解绑事务必然完成内存与 bond 清理。

#### t050_code_f007 - `BleHidClient.authenticateSession()` 在无感重鉴权期间提前清零 `authenticated` 且未协调 `needsReset`/`stopEpoch` 并发边界

- 严重度：minor
- 锚点：并发时序与异常状态一致性；多线程并发访问同一 `BleHidClient` 时，10s 空闲超时触发静默重鉴权期间会短暂导致 `connected == false` 误触发上层断连重建或拒发指令，且极窄窗口下可能让 `emergencyStop()` 之前的在途普通指令在急停后重发。
- 位置：`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:59-60,70-103,115-138`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:294-296`
- 问题：(1) `authenticateSession(expectedAuthEpoch)` 在 `expectedAuthEpoch != null`（由 `err auth` 触发的静默重鉴权）路径下仍在发送 `"hello $token"` 前执行 `authenticated = false`（`ble_hid_client.kt:76`）。在 BLE `"hello"` 往返期间，`client.connected`（`ble_hid_client.kt:60`）变为 `false`：并发调用 `send()` 会立即抛出 `"链路不可用，拒绝指令"`（`ble_hid_client.kt:119`）而非排队等待 `commandLock`，若并发撞上 `StandaloneAgentHost.runManagedGoal()` 检查 `activeClient()?.connected != true`（`standalone_agent_host.kt:294`），还会直接调用 `connectPeripheral()` 销毁正在重鉴权的会话；(2) `authEpoch++` 位于 `if (needsReset) send("reset", ...)` 之前（`ble_hid_client.kt:95,99`），若 `"reset"` 因非 `SessionAuthExpiredException`（如回复超时）失败，`resetOnReconnect` 保持 `true` 但 `authEpoch` 已递增，等待 `authLock` 的同批并发调用会误判重鉴权完成并在未完成 `reset` 时发包；(3) `send()` 未捕获 `stopEpoch` 校验重放，若非手势指令（如 `back`/`homescreen`）收到 `"err auth"` 期间另一线程执行完 `emergencyStop()`（`stopping` 已复位为 `false`），`send()` 仍会重鉴权并续发急停前指令。
- 建议：仅在 `expectedAuthEpoch == null` 时清零 `authenticated`（静默重鉴权失败由 `markDisconnected()` 统一复位），若在 `hello` 后检测到 `stopping` 或链路断开则调用 `markDisconnected()`；将 `authEpoch++` 移至 `needsReset` 复位成功之后；在 `send()` 捕获 `stopEpoch`，若重鉴权前检测到 `stopEpoch` 已变化则中止续发。

### 结论

- 前轮 finding 复核：
    - `t050_code_f001`（important）：**已消除**。`src/firmware/hid_bridge/voice_session.h:13,79-83` 在 `VoiceSession::abort()` 显式复位 `heardSpeech_ = false` 与 `speechWaitMs_ = kSpeechWaitMs`，并限定 `heardSpeech()` 仅在 `recording_` 为真时返回真；`src/firmware/hid_bridge/voice_service.h:258-319` 暴露 `pollButton()` 与 `captureStep()`；`tests/unit/firmware_wake_probe.cpp:154-169` 与 `tests/unit/hid_session/session_cases.cpp:859-955`（在 `tests/unit/test_hid_session_firmware.py:71,133-141` 的 `-DENABLE_VOICE=1` `voice_prod` 配置下编译实跑）已直接传入真实 `recording()/heardSpeech()` 验证说话抑制、断连/停录清零及随后 8 秒按键解绑。
    - `t050_code_f002`（important）：**已消除**。`src/firmware/hid_bridge/ble_hid.h:53-56,237-245` 在 `onConnect` 中使用 `std::memory_order_release` 先写 `handshakeStarted_` 后发布 `peer_`，在 `BleHid::service()` 中使用 `std::memory_order_acquire` 读入 `peer_` 与 `handshakeStarted_` 后重新采样 `const uint32_t handshakeNow = millis()`，并以有符号差值 `static_cast<int32_t>(handshakeNow - started) >= 10000` 判定超时；`tests/unit/hid_session/session_cases.cpp:839-857` 覆盖跨核微负差值不误断与满 10s 断连。
    - `t050_code_f003`（minor）：**已消除**。`src/firmware/hid_bridge/ble_hid.h:34-40` 已明确注释 `onSecurityRequest` 仅在 Bluedroid 生效、ESP32-S3 NimBLE（`esp32:esp32@4.0.0`）依赖 `onIdentity` + `pruneUnauthorizedBonds()` 执行主人锁；`tests/unit/hid_session/session_cases.cpp:787-797` 亦显式跳过 `securityRequest` 回调直接验证 `onIdentity` 拒连与删 bond。
    - `t050_code_f004`（minor）：**已消除**。`src/firmware/hid_bridge/README.md:70,104-105` 已同步补充 180 秒配对窗口、NVS `"phone"`、`unpair` 指令、GPIO 7 空闲 8 秒重置规则及 `status` 新增三字段。
    - `t050_code_f005`（minor）：**已消除**（主路径）。`src/firmware/hid_bridge/ble_hid.h:264-304` 与 `src/firmware/hid_bridge/hid_bridge.ino:475-477,615-618,677-682,784-792` 拆分 `clearStoredOwner()` 与 `finishUnpair()`，GATT/TCP `unpair` 均先检查 `preferences_.clear()` 返回值并在失败时回发 `err unpair failed` 且保留绑定（见 `session_cases.cpp:818-838,1160-1183`）；其拆步引入的断连分支遗漏已单列为 `t050_code_f006`（minor）。
- 本轮新发现：2 条（critical 0 条，important 0 条，minor 2 条；均来自修复拆步与新增 `BleHidClient` 10s 空闲超时单次无感重鉴权恢复的极端并发/断链边界）
- 未进表的提示：
    - **文件过大阈值命中**（按规则不进 finding 表）：
        - `src/firmware/hid_bridge/hid_bridge.ino`：844 行（净增 48 行，超 800 行 thresholds，建议后续任务拆出 Wi-Fi 调试服务与 GATT/输入分发）
        - `src/firmware/hid_bridge/ble_hid.h`：506 行（达 400 行 minor 阈值）
        - `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`：486 行（达 400 行 minor 阈值）
        - `scripts/hid_client.py`：496 行（达 400 行 minor 阈值）
        - `tests/unit/hid_session/session_cases.cpp`：1189 行（测试文件，达 600 行 minor 阈值并接近 1200 行）
    - **函数圈复杂度提示**（按规则不进 finding 表）：
        - `BleHidClient::authenticateSession`（`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:70-103`）：CC 约 10（>= 10）
        - `BleHidClient::send`（`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:110-142`）：CC 约 10（>= 10）
        - `PairingResetButton::poll`（`src/firmware/hid_bridge/pairing_window.h:97-122`）：CC 约 12（>= 10）
        - `BleHid::service`（`src/firmware/hid_bridge/ble_hid.h:226-262`）：CC 约 13（>= 10）
        - `parse_hid_status`（`scripts/hid_client.py:35-68`）：CC 约 14（>= 10）
        - `loop()`（`src/firmware/hid_bridge/hid_bridge.ino:734-844`）与 `AgentSettingsActivity::onCreate`（`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:102-312`）：CC 均 >= 15，建议后续拆分
    - **局部观察**：`BleHidClient` 新增的 `err auth` 恢复逻辑核心契约成立——`authLock` + `authEpoch` 防重复握手、`allowReauth = false` 单次上限防死循环、`pending.remove(id)` 先于重鉴权防止 `maxPending = 1` 自锁死、以及 `sendInGesture` 拒绝静默续签并立即标记断连——且 `esp32:esp32@4.0.0` NimBLE 库实查确认 `onIdentity`（`BLE_GAP_EVENT_ENC_CHANGE`/`BLE_GAP_EVENT_IDENTITY_RESOLVED`）与 `getBondedDevices()`/`deleteBond()` 契约一致。
- 总体判断：Round 1 全部 5 条 finding（含 2 条 `important`）均已彻底消除，AC-001..AC-004 在各自视角与实机/离线门禁上成立，本轮新增仅 2 条非阻断级 `minor` 边界观察，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核实 `PairingWindow` 180 秒倒计时与 32 位回绕防护、`BleHid::onIdentity` 首个 bonded+encrypted 设备写入 NVS `"phone"`、`BleHid::service()` 超时停播/拒连及 `statusJson()` 三字段，并独立重跑 `pytest tests/unit -q`（510 passed）与 `./src/firmware/build.sh`（1193940 bytes）通过。
- AC-002：TICK-VALID，re_verified。核实 `PairingWindow::allowsConnection`/`shouldAdvertise` 对已绑定主人持久豁免、`BleHid::onConnect`/`service()` 已消除跨核无符号时间下溢竞态、`BleHid::onIdentity` + `pruneUnauthorizedBonds()` 拒绝陌生设备且不覆盖主人，以及 `BleHidClient` 针对 10s GATT 空闲超时 `err auth` 的单次重鉴权恢复，并重跑 `pytest tests/unit -q`（510 passed）、`:app:testDebugUnitTest --rerun-tasks` 与 `lintDebug` 通过。
- AC-003：TICK-VALID，re_verified。核实 `VoiceSession::abort()` 已清零 `heardSpeech_` 与 `speechWaitMs_`，`-DENABLE_VOICE=1` 生产路径下说话抑制、停录/断连清零及 8 秒空闲按键重置闭环在 `session_cases.cpp` 与 `firmware_wake_probe.cpp` 验证通过；GATT/TCP `unpair` 经鉴权且先确认 `clearStoredOwner()` 成功再回包并执行 `finishUnpair()`，且 Android `BleHidClient.unpair()` 支持空闲超时后无感重鉴权恢复，已重跑 `pytest tests/unit -q`（510 passed）、`:app:testDebugUnitTest --rerun-tasks` 与 `./src/firmware/build.sh` 通过。
- AC-004：TICK-VALID，trust_prior。已完成全量代码对照、离线固件构建（`./src/firmware/build.sh` 1193940 bytes）、`pytest tests/unit -q`（510 passed）与 Android `:app:testDebugUnitTest --rerun-tasks` / `lintDebug` 复验；ESP32-S3 单板与魅族 20 真机保 NVS 重刷回连（`HOGP connection state=2`）、超 10 秒空闲后设置页 `unpair` 经单次重鉴权成功重开 180s 配对窗及重配恢复闭环依据 `docs/tasks/t050_esp32_ble_pairing_window/progress.md` Round 2 实机验收记录（`[deploy]` 项，无硬件连接未独立实测）。

coverage = 3 / 4

verdict: PASS

## Round 3 (2026-12-03T22:36:00+08:00)

- diff_anchor：`6b57bf9e313c6bd07d61481123e563247c744bf1`
- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：3
- reviewed_at：2026-12-03T22:36:00+08:00

reviewed_scope: b24c512d50563ae7

### Findings

无（零 finding；Round 2 全部 2 条 minor 边界缺陷均已彻底消除，复查最新修复与关联路径未引入新问题）。

### 结论

- 前轮 finding 复核：
    - `t050_code_f006`（minor）：**已消除**。`src/firmware/hid_bridge/hid_bridge.ino:784-798` 先计算 `committedUnpair`（`out.command.kind == aifei::Kind::kUnpair && reply == "ok"`）与 `stillConnected`（`link == bleHid.ownerLink()`）；连线保持时回包并 `delay(60)`，断链时执行 `releaseAll()`；随后只要 `committedUnpair` 为真即无条件执行 `bleHid.finishUnpair()` 与 `resetControlAfterUnpair()` 并立即 `break`（`src/firmware/hid_bridge/ble_hid.h:269-298` 亦兼容 `peer_` 已为 `NO_PEER` 的情况：重开 180s 配对窗、删除全部 bond 并重启广播），确保 NVS `"phone"` 擦除与 RAM/bond 清理原子收口；`tests/unit/hid_session/session_cases.cpp:841-870`（`pairing_unpair_disconnect_during_nvs_clear_still_finishes_cleanup`）已通过 `disconnect_on_conn_info` 真实模拟回包前断链完成回归验证。
    - `t050_code_f007`（minor）：**已消除**。`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:68-168` 经三处同步修正：(1) `authenticateSession(expectedAuthEpoch, expectedStopEpoch)` 在 `expectedAuthEpoch != null` 静默重鉴权路径不再于发送 `"hello $token"` 前清零 `authenticated`，握手期间 `connected` 保持 `true` 不触发上层断连重建或并发 `send()` 误拒，异常路径（链断 / `hello` 失败 / 静默续签期间遭取消）统一调用 `markDisconnected()`；(2) `authEpoch++` 后移至 `if (needsReset) send("reset", ...)` 成功完成之后（`ble_hid_client.kt:105-116`），`reset` 失败时由 `markDisconnected()` 复位而不误推进 `authEpoch`；(3) `send()` 捕获 `capturedStopEpoch = stopEpoch`（`ble_hid_client.kt:138`），重鉴权前（`ble_hid_client.kt:151`）、`authenticateSession` 锁内外（`ble_hid_client.kt:73,95`）及单次重试 `send(..., allowReauth = false)`（`ble_hid_client.kt:131,159`）全程校验 `stopEpoch` 与 `!stopping`，且锁序严格为 `authLock -> stateLock` 无死锁，`sendInGesture`（`expectedStopEpoch != null`）仍禁静默重鉴权并立即失效会话。对应双线程并发与急停拦截单测见 `src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:314-401`。
- 本轮新发现：0 条（critical 0 条，important 0 条，minor 0 条）
- 未进表的提示：
    - **文件过大阈值命中**（按规则不进 finding 表）：
        - `src/firmware/hid_bridge/hid_bridge.ino`：846 行（净增 50 行，超 800 行阈值，建议后续拆出 Wi-Fi 调试服务与 GATT/输入分发）
        - `src/firmware/hid_bridge/ble_hid.h`：506 行（达 400 行 minor 阈值）
        - `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`：486 行（达 400 行 minor 阈值）
        - `scripts/hid_client.py`：496 行（达 400 行 minor 阈值）
        - `tests/unit/hid_session/session_cases.cpp`：1222 行（测试文件，本轮已达 1200 行阈值，建议后续将配对窗/解绑用例拆出独立 C++ case 文件）
    - **函数圈复杂度提示**（按规则不进 finding 表）：
        - `BleHidClient::authenticateSession`（`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:70-118`）：Round 3 补齐取消/断链保护后近似 CC 约 19（>= 15，建议后续拆出守卫与复位子函数）
        - `BleHidClient::send`（`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:125-168`）：CC 约 12（>= 10）
        - `PairingResetButton::poll`（`src/firmware/hid_bridge/pairing_window.h:97-122`）：CC 约 12（>= 10）
        - `BleHid::service`（`src/firmware/hid_bridge/ble_hid.h:226-262`）：CC 约 13（>= 10）
        - `parse_hid_status`（`scripts/hid_client.py:35-68`）：CC 约 14（>= 10）
        - `loop()`（`src/firmware/hid_bridge/hid_bridge.ino:734-846`）与 `AgentSettingsActivity::onCreate`（`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:102-312`）：CC 均 >= 15，建议后续拆分
    - **局部观察**：7 视角全量复核（规格 AC、安全边界、并发与异常路径、契约/类型校验、性能资源、架构可维护性、可观测性与文档）均未见残留或新增缺陷；`BleHid::finishUnpair()` 与 `BleHid::onDisconnect()` 在多核异步断连时序下通过 `unpairing_` 与 `peer_.compare_exchange_strong(leaving, NO_PEER)` 保持互斥自洽，既不会触发重复断连重播，也不会因 `peer_` 已置 `NO_PEER` 漏清 bond 或漏重开窗。
- 总体判断：Round 2 全部 2 条 minor finding（`t050_code_f006`、`t050_code_f007`）均已在最新代码与测试中彻底消除且未引入新问题，全部 AC 支撑充分、离线门禁全量复验通过，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。复核 `PairingWindow` 180 秒倒计时与 32 位回绕防护、`BleHid::onIdentity` 首个 bonded+encrypted 设备写入 NVS `"phone"`、`BleHid::service()` 超时停播/拒连及 `statusJson()` 三字段，并独立重跑 `pytest tests/unit -q`（513 passed）与 `./src/firmware/build.sh`（1193952 bytes）通过。
- AC-002：TICK-VALID，re_verified。复核 `PairingWindow::allowsConnection`/`shouldAdvertise` 对已绑定主人持久豁免、`BleHid::onConnect`/`service()` 跨核时间戳安全取样、`BleHid::onIdentity` + `pruneUnauthorizedBonds()` 拒绝陌生设备且不覆盖主人，以及 `BleHidClient` 无抖动单次重鉴权与 `stopEpoch`/`authEpoch` 并发保护，并独立重跑 `pytest tests/unit -q`（513 passed）、`:app:testDebugUnitTest --rerun-tasks`（30 tasks executed）及完整 Gradle 门禁（`BUILD SUCCESSFUL`）通过。
- AC-003：TICK-VALID，re_verified。复核 `VoiceSession::abort()` 已复位 `heardSpeech_` 与 `speechWaitMs_`、`-DENABLE_VOICE=1` 下说话抑制与 8 秒按键重置闭环、`src/firmware/hid_bridge/hid_bridge.ino:784-798` 对 GATT `unpair` 在 NVS 清除后即使回包前断链亦强制执行 `finishUnpair()`/`resetControlAfterUnpair()`，以及 `BleHidClient.unpair()` 支持空闲重鉴权并拦截急停后重发，并独立重跑 `pytest tests/unit -q`（513 passed）、`:app:testDebugUnitTest --rerun-tasks`（30 tasks executed）与 `./src/firmware/build.sh`（1193952 bytes）通过。
- AC-004：TICK-VALID，trust_prior。已完成全量代码对照、离线固件构建（`./src/firmware/build.sh` 1193952 bytes）、`pytest tests/unit -q`（513 passed）、`pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）与 Android `:app:testDebugUnitTest --rerun-tasks` / Gradle 门禁（`:testapp:testDebugUnitTest` / `:testapp:processReleaseMainManifest` / `assembleDebug` / `lintDebug`）复验；ESP32-S3 单板与魅族 20 真机保 NVS 重刷回连（`HOGP connection state=2`）、超 10 秒空闲 `unpair`、重配恢复及黑盒门禁依据 `docs/tasks/t050_esp32_ble_pairing_window/progress.md` Round 2 终版实机验收记录（`[deploy]` 项，未连板独立实测）。

coverage = 3 / 4

verdict: PASS

## Round 4 (2026-12-03T22:47:10+08:00)

- diff_anchor：`6b57bf9e313c6bd07d61481123e563247c744bf1`
- target：`git diff 6b57bf9e313c6bd07d61481123e563247c744bf1`
- round：4
- reviewed_at：2026-12-03T22:47:10+08:00

reviewed_scope: 81bdac79a06a4747

### Findings

无（零 finding；核对自 Round 3（`reviewed_scope: b24c512d50563ae7`）以来，交付范围内仅变更了测试文件 `src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt`，所有固件源码（`src/firmware/hid_bridge/*`）、Android 生产源码（`src/app/src/main/*`）、客户端脚本（`scripts/hid_client.py`）与规格/蓝图文档均无任何未审改动；复查 `BleHidClientTest.kt` 变更亦无内联测试 anti-pattern 或代码级缺陷）。

### 结论

- 前轮 finding 复核：Round 3 零 finding；Round 1–2 全部 `t050_code_f001`–`t050_code_f007` 均保持已消除状态，自 Round 3 以来生产代码与固件源码无任何未审变更。
- 本轮新发现：0 条（critical 0 条，important 0 条，minor 0 条）
- 未进表的提示：
    - **文件过大阈值命中**（按规则不进 finding 表，生产代码与 Round 3 一致）：
        - `src/firmware/hid_bridge/hid_bridge.ino`：846 行（超 800 行阈值）
        - `src/firmware/hid_bridge/ble_hid.h`：506 行（达 400 行 minor 阈值）
        - `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`：486 行（达 400 行 minor 阈值）
        - `scripts/hid_client.py`：496 行（达 400 行 minor 阈值）
        - `tests/unit/hid_session/session_cases.cpp`：1222 行（测试文件，达 1200 行阈值）
        - 注：本轮新增/更新的 `src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt` 为 428 行，未达 600 行测试文件阈值。
    - **函数圈复杂度提示**（按规则不进 finding 表，与 Round 3 一致）：`BleHidClient::authenticateSession`（`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:70-118`，约 19）、`BleHidClient::send`（`ble_hid_client.kt:125-168`，约 12）、`PairingResetButton::poll`（`src/firmware/hid_bridge/pairing_window.h:97-122`，约 12）、`BleHid::service`（`src/firmware/hid_bridge/ble_hid.h:226-262`，约 13）、`parse_hid_status`（`scripts/hid_client.py:35-68`，约 14）、`loop()`（`src/firmware/hid_bridge/hid_bridge.ino:734-846`，>= 15）与 `AgentSettingsActivity::onCreate`（`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:102-312`，>= 15）。
    - **局部观察**：核实 `src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:357-427` 的变更仅包括：将 `concurrent err auth performs single re-hello and retries cleanly` 的并发等待由 `Thread.sleep(50)` 改为 `bothHitErrAuth = CountDownLatch(2)` 确定性屏障，以及新增 `failed reset during reconnect preserves resetOnReconnect for next connect` 校验重连期间 `"1 reset"` 失败后保留 `resetOnReconnect` 并在下次 `connect()` 补发 `"2 reset"`；两项均真实穿透 `BleHidClient` 生产状态机，未引入 mock 误用或断言弱化，全量 7 视角复核无阻塞缺陷。
- 总体判断：自 Round 3 以来仅 `BleHidClientTest.kt` 发生测试并发同步加固与边界用例补充，生产代码与固件源码零未审改动，全部离线门禁与固件构建在本轮重新复验通过，无未解决 finding，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核对自 Round 3 后固件与协议代码无未审变更，`PairingWindow` 180 秒配对窗与 32 位回绕保护（`src/firmware/hid_bridge/pairing_window.h:17-93`）、`BleHid::onIdentity` 首个 bonded+encrypted 写入 NVS `"phone"` 及 `BleHid::service()` 超时停播拒连（`src/firmware/hid_bridge/ble_hid.h:58-86,226-262`）和 `statusJson()` 三字段（`src/firmware/hid_bridge/hid_bridge.ino:251-270`）实现完整，本轮独立重跑 `pytest tests/unit -q`（513 passed）与 `./src/firmware/build.sh`（Sketch 1193952 bytes，输出 `hid_bridge.ino.bin` 1194112 bytes）通过。
- AC-002：TICK-VALID，re_verified。核对自 Round 3 后生产源码无未审变更，`PairingWindow::allowsConnection`/`shouldAdvertise` 主人豁免、`BleHid::onConnect`/`service()` release-acquire 与后置采样防下溢（`src/firmware/hid_bridge/ble_hid.h:43-57,237-245`）、`onIdentity` + `pruneUnauthorizedBonds()` 拒绝非主人且防覆盖（`ble_hid.h:58-86,415-428`）及 `BleHidClient` 静默重鉴权与 `stopEpoch`/`authEpoch` 并发保护（`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:70-168`）完整成立，本轮独立重跑 `pytest tests/unit -q`（513 passed）与 Android `--rerun-tasks` Gradle 全门禁（`BUILD SUCCESSFUL`，117 tasks，`BleHidClientTest` 16/16、`HidProtocolTest` 6/6、`StandaloneStandbyUiTest` 7/7 通过）验证通过。
- AC-003：TICK-VALID，re_verified。核对自 Round 3 后固件与 App 生产源码无未审变更，`VoiceSession::abort()` 复位 `heardSpeech_`（`src/firmware/hid_bridge/voice_session.h:13,79-83`）、`-DENABLE_VOICE=1` 下 `VoiceService::pollButton`/`captureStep`（`src/firmware/hid_bridge/voice_service.h:259-319`）与 `hid_bridge.ino:784-798` 对 GATT `unpair` NVS 清除后断链强制完成 `finishUnpair()`/`resetControlAfterUnpair()`、TCP `unpair`（`hid_bridge.ino:475-477`）及 `BleHidClient.unpair()`/`StandaloneAgentHost.unpairPeripheral()`/`AgentSettingsActivity` 解绑闭环实现完整，本轮独立重跑 `pytest tests/unit -q`（513 passed）、Android `--rerun-tasks` Gradle 全门禁（`BUILD SUCCESSFUL`）与 `./src/firmware/build.sh` 通过。
- AC-004：TICK-VALID，trust_prior。本轮已完成全仓交付差异核对、离线固件构建（`./src/firmware/build.sh`，Sketch 1193952 bytes / `hid_bridge.ino.bin` 1194112 bytes）、`python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -q`（513 passed）、`pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）及 Android `:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug --rerun-tasks`（`BUILD SUCCESSFUL`，117 tasks）独立复验；ESP32-S3 单板与魅族 20 真机保 NVS 重刷回连（`HOGP connection state=2`）、超 10 秒空闲设置页 `unpair`、重配恢复控制及 `test_testapp.py` 11/11 黑盒回归依据 `docs/tasks/t050_esp32_ble_pairing_window/progress.md` Round 2 终版实机验收记录（`[deploy]` 项，未连板独立实测）。

coverage = 3 / 4

verdict: PASS
