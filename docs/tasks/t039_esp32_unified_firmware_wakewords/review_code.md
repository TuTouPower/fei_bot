# Task review t039（reviewer_focus: 代码）

- task：`t039_esp32_unified_firmware_wakewords`
- spec：`docs/tasks/t039_esp32_unified_firmware_wakewords/task.md`
- diff_anchor：`6944adbb74b9ea480157279a7359168b467512a1`
- target：`git diff 6944adbb74b9ea480157279a7359168b467512a1`
- round：1
- reviewed_at：2026-12-03T03:29:44+08:00

reviewed_scope: bdfa281e69555c36

说明：已基于 `git diff 6944adbb74b9ea480157279a7359168b467512a1`、工作区交付文件及独立复验命令完成代码轴全维度审查（安全、正确性、契约·Breaking、性能·资源、架构·可维护性、健壮性·可观测、文档与规格一致性）。独立复验结果：`./src/firmware/build.sh`（无 `secrets.h` 离线构建通过：应用 `1,183,900` B、静态 RAM `80,060` B / 24%、`srmodels.bin` `3,783,697` B 并写入 `hid_bridge.ino.merged.bin` 偏移 `0x9F0000`）；`pytest tests/unit/test_firmware_audio.py tests/unit/test_firmware_wake.py tests/unit/test_wake_model_package.py tests/unit/test_firmware_dual_mode.py tests/unit/test_hid_session_firmware.py -q`（79 passed）；`python3 -m py_compile scripts/pack_wake_models.py` 通过；`git diff --check 6944adbb74b9ea480157279a7359168b467512a1` 无输出；`:app:testDebugUnitTest --tests com.aifei.agent.voice.VoiceCodecTest` 通过。

## Findings

### t039_code_f001 - 文档给出的自定义分区 `arduino-cli upload` 烧录命令不会写入 `srmodels.bin`，新板按文档刷机后无唤醒词模型可用

- 严重度：important
- 锚点：行为缺陷（文档与实现不一致 / 烧录部署失效；关联范围「打包烧录至板载存储分区」）——按文档命令刷写 `PartitionScheme=custom` 构建产物时，`0x9F0000` 模型分区不会被烧录，新板或旧布局板启动后 `wake_list` 返回 `{"active":null,"words":[]}` 且离线语音唤醒完全失效。
- 位置：`src/firmware/hid_bridge/README.md:24-31`、`src/firmware/build.sh:36,53-56`、`src/firmware/hid_bridge/voice_service.h:159-173`
- 问题：`src/firmware/hid_bridge/README.md:24-31` 声称紧随其后的 `arduino-cli upload -p <serial-port> -b esp32:esp32:esp32s3:USBMode=default,CDCOnBoot=cdc,FlashSize=16M,PSRAM=opi,PartitionScheme=custom --input-dir src/firmware/hid_bridge/build/unified src/firmware/hid_bridge` 会分别烧录应用与模型镜像（"uses separate images for the app and models"），且 `README.md:133` 与 `docs/handoff.md:18` 均指引未烧录控制板按该说明部署。但经 `arduino-cli compile --show-properties -b ...PartitionScheme=custom src/firmware/hid_bridge` 实证核对，`esp32:esp32@4.0.0` 下 `PartitionScheme=custom` 的 `upload.extra_flags=` 为空（只有内置 `esp_sr_16` 预设才会自动附加 `0xC10000 {build.path}/srmodels.bin`），该命令实际只会烧录 `0x0 bootloader`、`0x8000 partitions`、`0xe000 boot_app0` 和 `0x10000 hid_bridge.ino.bin`，**完全跳过 `0x9F0000` 的 `srmodels.bin`**。板子上电后 `voice_service.h:162-163` 读取 `model` 分区首 4 字节不等于 `kWakeModelCount`（13），跳过加载并导致全部 13 套唤醒词不可用。
- 建议：修正 `src/firmware/hid_bridge/README.md:24-31` 的烧录命令，显式附加模型分区参数（例如通过 `--upload-property "upload.extra_flags=0x9F0000 src/firmware/hid_bridge/build/unified/srmodels.bin"`，或直接给出含 `0x9F0000 .../srmodels.bin` 的 `esptool write-flash` 命令），并注明空板整片刷写可使用 `0x0 build/unified/hid_bridge.ino.merged.bin`。

### t039_code_f002 - 根 `README.md` 本次新增段落仍宣称支持已移除的品牌唤醒词「嗨，乐鑫」「小爱同学」

- 严重度：minor
- 锚点：文档与实现不一致（关联范围「13 套无第三方品牌名的现成词，移除『嗨，乐鑫』『小爱同学』」）——用户查阅根 `README.md` 后发送或喊出「嗨，乐鑫」「小爱同学」均会被拒绝或无法触发。
- 位置：`README.md:124`、`src/firmware/hid_bridge/wake_selection.h:14-28`、`scripts/pack_wake_models.py:16-82`
- 问题：`README.md:124` 在本 diff 中新增描述「板载模型支持『你好小智』『嗨，乐鑫』『小爱同学』，通过蓝牙控制指令切换并掉电保留」。但代码实际打包的是 13 套无品牌名 WakeNet9 模型（`wake_selection.h:14-28` 与 `pack_wake_models.py:16-82`），且明确移除了 `hilexin` 与 `xiaoaitongxue`（`tests/unit/firmware_wake_probe.cpp:58` 断言二者返回 `-1`），与 `src/firmware/hid_bridge/README.md:34`、`docs/blueprint/architecture.md:41` 冲突。
- 建议：将 `README.md:124` 更新为当前 13 套无品牌名唤醒词（默认「你好小智」等，完整清单见 `src/firmware/hid_bridge/README.md`），消除与实现和规格的矛盾。

### t039_code_f003 - `VoiceService::Model::ensureClean()` 重建失败后清除 `needsReset`，导致语音唤醒永久失活且与 `wake_list` 状态不一致

- 严重度：minor
- 锚点：行为缺陷（异常路径状态不一致）——若 `ensureClean()` 在短暂堆碎片下触发一次 `api->create()` 失败，唤醒词检测将永久停摆，但 `wake_list` 仍报告该词为 `active`，且重发同名 `wake_set` 因命中 `index == active()` 成为空操作而无法自愈。
- 位置：`src/firmware/hid_bridge/voice_service.h:69-89,107-121,244`、`src/firmware/hid_bridge/wake_selection.h:67-75`
- 问题：`ensureClean()` 在 `needsReset == true` 时调用 `load(target)`；`load()` 首行调用 `clear()` 销毁旧实例并将 `needsReset` 置 `false`、`data` 置 `nullptr`。一旦 `api->create(modelName, DET_MODE_95)` 返回 `nullptr`，`load()` 返回 `false` 且保留 `data == nullptr`、`needsReset == false`。后续循环每次进入 `ensureClean()` 均因 `!needsReset` 直接返回 `false`（`voice_service.h:108`），不再重试重建；同时 `selection_.active()` 仍保持原索引，调用方即使重发当前词的 `wake_set` 也会在 `wake_selection.h:69` 短路返回 `kOk` 而不触发重新加载。实机当前剩余 ~83 KB 内部堆和 ~7.74 MB PSRAM，正常路径触发概率低，故定级 `minor`。
- 建议：在 `ensureClean()` 检测到 `load(target)` 失败时保留 `needsReset = true` 并增加退避重试间隔（如 1 秒），或在 `WakeSelection::change()` / `VoiceService` 中允许在 `current.data == nullptr` 时强制重载。

### t039_code_f004 - PTT 按键触发录音前未重置 `used` 样本缓冲与 `current` 检测器状态，录音结束后会拼接按键前残留音频片段

- 严重度：minor
- 锚点：行为缺陷（状态机边界不一致）——唤醒监听期间 `wakeSamples_` 已累积部分样本且 `current.dirty == true`，用户按 PTT 录音结束后，新采音频会接在数秒前的 `wakeSamples_[0..used-1]` 之后送入未复位的 WakeNet9 实例。
- 位置：`src/firmware/hid_bridge/voice_service.h:229-232,244-254`
- 问题：在 `VoiceService::capture()` 中，断连/重订（195-204 行）、静音/恢复（206-211 行）与唤醒词命中（248-252 行）均会清零 `used = 0` 并标记 `current.reset()`；唯独 PTT 按下触发录音分支（229-232 行）直接调用 `stream.trigger(buttonNow, send)`，未清零 `used` 且未调用 `current.reset()`。结果是 PTT 录音结束后首帧会与按键前残留的跨秒音频拼块喂给未复位的 WakeNet9。
- 建议：在 `voice_service.h:231` PTT 触发进入录音（或 `stream.recording()` 为真）时同步执行 `used = 0; current.reset();`，与其余退出唤醒监听的路径保持一致。

### t039_code_f005 - 新建函数 `VoiceService::capture()` 圈复杂度超过 15，单函数承载过多并发状态机分支

- 严重度：minor
- 锚点：圈复杂度标准（新建函数 CC ≥ 15）——单函数 129 行内混合 I2S 初始化、模型分区扫描、BLE 链路/订阅切换、静音状态、跨核模型切换、PTT 防抖与采音唤醒主循环，已造成 PTT 分支遗漏 `used`/`current.reset()` 清理（见 f004）。
- 位置：`src/firmware/hid_bridge/voice_service.h:129-257`
- 问题：`VoiceService::capture()` 为本 task 新建函数，按结构化分支（`if`/`else if`/`for`/`?:` 及复合条件）估算圈复杂度超过 20（含短路条件 > 35），远超 15 的阈值。
- 建议：按职责拆分为独立私有辅助方法（如 `initModels()`、`syncLinkState()`、`handlePendingControl()`、`pollPtt()`、`processAudioFrame()`），降低单函数分支密度并统一录音切入/切出清理逻辑。

## 结论

- 前轮 finding 复核：无（Round 1）。
- 本轮新发现：5 条（1 important / 4 minor）。
- 契约 drift 核对：已核对相对 `6944adbb74b9` 的契约区变更——仅将「范围」第 3 条更新为 2026-12-03 用户确认的 13 套无品牌名唤醒词并移除「嗨，乐鑫」「小爱同学」，4 条 AC 原文未改动（仅勾选 `[x]`）；注入的上下文区亦一致确认该需求变更，不计未授权 drift。
- 未进表的提示：
    - 文件过大（按降级规则不进 finding 表）：`src/firmware/hid_bridge/hid_bridge.ino` 由 `803` 行增至 `951` 行（净增 `148` 行，超过实现源码 `800` 行阈值），建议后续任务将 Wi-Fi 调试通道或 GATT 控制分发拆出独立头文件。其余改动文件均在阈值内（`protocol.h` 334、`audio.h` 312、`voice_service.h` 269、`ble_hid.h` 262、`pack_wake_models.py` 167、`voice_codec.kt` 143）。
    - 圈复杂度提示（不进 finding 表）：`src/firmware/hid_bridge/hid_bridge.ino:843-951` 的 `loop()` 既有分支较多（CC > 20）且本 task 新增了 `ownerLink`/`wake_set` 分支，建议随文件拆分一并抽出 `serviceGattFrames()`；`src/firmware/hid_bridge/voice_session.h:34-62` 的 `VoiceSession::feed()` CC ≈ 10，保持观察。
    - 范围外观察：`docs/specs/standalone_voice_assistant.md:18` 仍含旧举例「嗨，乐鑫」「小爱同学」（不在本 diff 改动行内，仅提示后续统一词表时顺带同步）；`hid_bridge.ino:461-498` 与 `dual_hid.h:24-30` 的 `kMove`/`kFlick` 在 `DUAL_MODE=1` 时走 `USB_ABS_ENABLED` 单步分支并强转 `int8_t` 为 `t033` 既有实现，非本 task 引入。
- 总体判断：核心双核合一架构、无 Wi-Fi 构建、13 模型校验打包、ESP-SR 2.6.2 `clean()` 越界崩溃规避（`d001`）、ADPCM 编解码兼容修复及跨核/断连同步整体扎实，但存在 1 条未解决 `important` 阻断项（`t039_code_f001`：`src/firmware/hid_bridge/README.md` 的自定义分区 `arduino-cli upload` 命令不会写入 `srmodels.bin`，导致按文档刷机后无可用唤醒词），本轮判 FAIL。
- 系统性 follow-up：已有 `p033`（双模热插拔实机补验）与 `p034`（INMP441 到货后声学唤醒、PTT 录音清晰度与空中吞吐实机补验），无需重复新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。无 `secrets.h` 条件下独立重跑 `./src/firmware/build.sh` 编译打包成功（应用 `1,183,900` B、静态 RAM `80,060` B、`srmodels.bin` `3,783,697` B 已写入 `hid_bridge.ino.merged.bin` 偏移 `0x9F0000`）；`hid_bridge.ino` 默认 `DUAL_MODE=1`、`ENABLE_VOICE=1`、`ENABLE_WIFI_DEBUG=0` 同时包含双模 HID 与 Core 0 `VoiceService`，`audio.h:25-32` 静态断言避开 GPIO 26..32（f001 为 README 烧录命令漏传 `srmodels.bin`，不影响构建与打包流程本身成立）。
- AC-002：TICK-VALID，re_verified。核查 `protocol.h:233-239`、`hid_bridge.ino:724-727,745-775`、`wake_selection.h:67-90` 与 `voice_service.h:30-37,174-175,206-221` 确认 `wake_list`/`wake_set` 校验、先加载再 NVS 持久化后原子替换、非法词拒绝保持原词、重启恢复以及 `'m'`/`'u'` 静音与 15 秒超时自动恢复，并独立重跑 `tests/unit/test_firmware_wake.py` 与 `tests/unit/test_firmware_audio.py` 通过。
- AC-003：TICK-VALID，re_verified。核查 `voice_session.h:15-70`、`voice_service.h:195-255`、`audio.h:54-130`、`voice_codec.kt:29-52` 与 `hid_bridge.ino:358-459,847-895` 确认唤醒与 PTT 均经 `VoiceSession::trigger()` 发送统一 `kStart`/`kData`(单帧完整 ADPCM 块)/`kEnd`、长触控/打字使用 `waitWhileControlling()`/`controlConnected()` 不卡死、断连时 Core 0 `stream.abort()` 且 Core 1 `releaseAll()`，并独立重跑 79 项固件 host 单测与 `VoiceCodecTest` 通过。
- AC-004：TICK-VALID，trust_prior。[deploy] 项依赖实体 N16R8 与魅族 20 真机环境，reviewer 无法独立复验硬件烧录与实机 BLE 行为；依赖注入上下文记录的 N16R8 + 魅族 20 真机 BLE 实测结果（13 模型烧录启动、`wake_list`/`wake_set` 切换 38–44 ms、重启保留、同连接 HID 控制）以及经用户批准挂账 `docs/pending/p034_t034_device_audio_verify.md` 的 INMP441 接麦声学唤醒与按键录音补验（不宣称已完成接麦声学实测）。

coverage = 3/4

verdict: FAIL

## Round 2 (2026-12-03T03:46:12+08:00)

- diff_anchor：`6944adbb74b9ea480157279a7359168b467512a1`
- target：`git diff 6944adbb74b9ea480157279a7359168b467512a1`
- round：2
- reviewed_at：2026-12-03T03:46:12+08:00

reviewed_scope: 0396350381871531

说明：基于当前 `git diff 6944adbb74b9ea480157279a7359168b467512a1` 与工作区文件完成 Round 2 独立复审，逐条核验 Round 1 全部 5 条代码轴 finding 的修复实证，并针对本轮新增改动重扫安全、正确性、契约·Breaking、性能·资源、架构·可维护性、健壮性·可观测与文档规格一致性。独立复验结果：无 `secrets.h` 离线执行 `./src/firmware/build.sh` 通过（应用 `1,184,124` B、静态 RAM `80,060` B / 24%、`srmodels.bin` `3,783,697` B 精确写入 `hid_bridge.ino.merged.bin` 偏移 `0x9F0000`）；`python3 -m py_compile scripts/pack_wake_models.py` 通过；`pytest tests/unit/test_firmware_audio.py tests/unit/test_firmware_wake.py tests/unit/test_wake_model_package.py tests/unit/test_firmware_dual_mode.py tests/unit/test_hid_session_firmware.py -q`（81 passed）；`:app:testDebugUnitTest --tests com.aifei.agent.voice.VoiceCodecTest` 通过；`git diff --check 6944adbb74b9ea480157279a7359168b467512a1` 无输出。

### Findings

无（Round 2 零新 finding）。

### 结论

- 前轮 finding 复核：
    - `t039_code_f001`（important）：**已消除**。`src/firmware/hid_bridge/README.md:25-46` 已移除误导性的 `arduino-cli upload` 说明，改为给出 `esptool write-flash` 空板整片烧录命令（`0x0 hid_bridge.ino.merged.bin`）与保留 `0x9000` NVS 的分段烧录命令（显式含 `0x9F0000 srmodels.bin`），并注明 `PartitionScheme=custom` 下 `arduino-cli upload` 不会刷写 `srmodels.bin`。
    - `t039_code_f002`（minor）：**已消除**。`README.md:124-133` 已同步更新为当前 13 套无品牌名唤醒词（与 `wake_selection.h:14-28`、`pack_wake_models.py:16-82`、`src/firmware/hid_bridge/README.md:53` 一致），并准确披露已验证项与 `p034` 接麦补验范围。
    - `t039_code_f003`（minor）：**已消除**。`src/firmware/hid_bridge/voice_service.h:60,107-131` 中 `Model::ensureClean()` 在 `load(target)` 失败时保留 `name = target` 与 `needsReset = true`，并以 `kReloadRetryMs = 1000` ms 退避重试，且 `reset()` 在 `name && !data` 时维持待重载标记，避免偶发创建失败导致唤醒检测永久失活。
    - `t039_code_f004`（minor）：**已消除**。`src/firmware/hid_bridge/voice_service.h:256-260` 在 `pollButton()` 触发 PTT 录音前同步执行 `state.used = 0` 与 `state.current.reset()`，与静音、断连及唤醒命中路径保持一致，避免录音结束后拼接按键前残留样本。
    - `t039_code_f005`（minor）：**已消除**。`src/firmware/hid_bridge/voice_service.h:151-314` 已将原 `capture()` 拆分为 `initMic()`、`loadCandidate()`、`initModels()`、`syncLink()`、`applyControls()`、`pollButton()`、`processFrame()` 7 个独立私有辅助函数，各辅助函数圈复杂度均 ≤ 9、`capture()` 主循环圈复杂度 < 15，且缓冲边界与跨核同步逻辑未引入新缺陷。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大（按降级规则不进 finding 表）：`src/firmware/hid_bridge/hid_bridge.ino` 为 `951` 行（相对基线 `803` 行净增 `148` 行，高于 `800` 行阈值，与 Round 1 一致，建议后续任务拆分 Wi-Fi 调试通道或 GATT 分发）；`src/firmware/hid_bridge/voice_service.h` 为 `326` 行（低于 `400` 行阈值），其余改动文件均在阈值内。
    - 圈复杂度提示（不进 finding 表）：`src/firmware/hid_bridge/hid_bridge.ino:843-951` 的 `loop()` 与 `src/firmware/hid_bridge/voice_session.h:34-62` 的 `VoiceSession::feed()` 同 Round 1 保持观察。
    - 范围外观察：`docs/specs/standalone_voice_assistant.md:18` 仍含旧举例「嗨，乐鑫」「小爱同学」（不在本 diff 改动行内，仅提示后续同步）。
- 总体判断：Round 1 全部 5 条 finding（含 1 条 important 阻断项与 4 条 minor 项）均已在代码与文档中实证消除，重构后的 `VoiceService` 状态机与离线构建、单元测试均通过独立复验，未发现新问题，本轮判 PASS。
- 系统性 follow-up：已有 `p033`（双模热插拔实机补验）与 `p034`（INMP441 到货后声学唤醒、PTT 录音清晰度与空中吞吐实机补验），无需重复新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。无 `secrets.h` 条件下独立重跑 `./src/firmware/build.sh` 离线编译与打包通过（应用 `1,184,124` B、静态 RAM `80,060` B、`srmodels.bin` `3,783,697` B 精确写入 `hid_bridge.ino.merged.bin` 偏移 `0x9F0000`）；`hid_bridge.ino` 默认 `DUAL_MODE=1`、`ENABLE_VOICE=1`、`ENABLE_WIFI_DEBUG=0` 同时包含双模 HID 与 Core 0 `VoiceService`，`audio.h:25-32` 静态断言避开 GPIO 26..32，`src/firmware/hid_bridge/README.md:25-46` 已修正 `esptool` 烧录流程。
- AC-002：TICK-VALID，re_verified。核查 `protocol.h:233-239`、`hid_bridge.ino:724-727,745-775`、`wake_selection.h:67-90` 与重构后的 `voice_service.h:30-37,176-202,221-244` 确认 `wake_list`/`wake_set` 校验、先加载再 NVS 持久化后原子替换、非法词拒绝保持原词、重启恢复以及 `'m'`/`'u'` 静音与 15 秒保护超时自动恢复，并独立重跑 `tests/unit/test_firmware_wake.py` 与 `tests/unit/test_firmware_audio.py` 通过。
- AC-003：TICK-VALID，re_verified。核查 `voice_session.h:15-70`、`voice_service.h:204-280`、`audio.h:54-130`、`voice_codec.kt:29-52` 与 `hid_bridge.ino:358-459,847-895` 确认唤醒与 PTT（触发前已清零 `state.used` 并标记 `current.reset()`）均经 `VoiceSession::trigger()` 发送统一 `kStart`/`kData`(单帧完整 ADPCM 块)/`kEnd`、长触控/打字经 `waitWhileControlling()`/`controlConnected()` 防卡死、断连时 Core 0 `stream.abort()` 且 Core 1 `releaseAll()`，并独立重跑 81 项固件 host 单测与 `VoiceCodecTest` 通过。
- AC-004：TICK-VALID，trust_prior。[deploy] 项依赖实体 N16R8 与魅族 20 真机环境，reviewer 无法独立复验硬件烧录与实机 BLE 行为；依赖注入上下文记录的 N16R8 + 魅族 20 真机 BLE 实测结果（13 模型烧录启动、`wake_list`/`wake_set` 切换 38–44 ms、重启保留、同连接 HID 控制）以及经用户批准挂账 `docs/pending/p034_t034_device_audio_verify.md` 的 INMP441 接麦声学唤醒与按键录音补验（不宣称已完成接麦声学实测）。

coverage = 3/4

verdict: PASS
