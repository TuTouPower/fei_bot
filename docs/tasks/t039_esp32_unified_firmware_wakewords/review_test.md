# Task review t039（reviewer_focus: 测试）

- task：`t039_esp32_unified_firmware_wakewords`
- spec：`docs/tasks/t039_esp32_unified_firmware_wakewords/task.md`
- diff_anchor：`6944adbb74b9ea480157279a7359168b467512a1`
- target：`git diff 6944adbb74b9ea480157279a7359168b467512a1`
- round：1
- reviewed_at：2026-12-03T03:27:19+08:00

reviewed_scope: bdfa281e69555c36

## Findings

### t039_test_f001 - `hid_bridge.ino` 语音控制胶水与手势期断连释放缺少 host 会话用例

- 严重度：minor
- 锚点：AC-002（唤醒词查询与切换控制协议）、AC-003（触控或按键指令期间断连释放全部按下状态）
- 位置：`tests/unit/test_hid_session_firmware.py:21-24`、`tests/unit/hid_session/session_cases.cpp:50-65`（对应生产胶水 `src/firmware/hid_bridge/hid_bridge.ino:469-538`、`src/firmware/hid_bridge/hid_bridge.ino:560-606`）
- 问题：`test_hid_session_firmware.py` 的 `dual` 构型以默认 `ENABLE_VOICE=0` 编译 `hid_bridge.ino`，未覆盖 `#if ENABLE_VOICE` 下的 `kWakeList` 应答拼接、`requestWakeChange()` 未知词/并发忙碌拒绝以及 `replyToWakeChange()` 的会话 `epoch`/链接过滤逻辑；同时 `dual_gatt_disconnect_releases_usb_hid` 仅在 `press` 后断连，未触发新增 `waitWhileControlling()` 在 `tap`/`hold`/`swipe` 阻塞等待期间断连并立即释放 `MOUSE_LEFT` 的路径。核心状态机（`WakeSelection`、`GattControlSession`、`VoiceSession`）与 `press` 断连释放已有真实覆盖，故不阻断。
- 建议：在 `tests/unit/hid_session/session_cases.cpp` 增加一次 `hold` 或 `swipe` 执行中途触发 `BLEServer{}.disconnect(1)` 的用例，验证 `waitWhileControlling()` 返回 `err disconnected` 且 `mouse_buttons == 0`；后续若扩展 host 胶水桩，可补充 `requestWakeChange`/`replyToWakeChange` 跨会话过期回包丢弃用例。

### t039_test_f002 - 模型分区打包与录音中静音中止缺少边界回归用例

- 严重度：minor
- 锚点：AC-001（多唤醒词模型分区打包流程）、AC-002（静音指令中止并屏蔽触发）
- 位置：`tests/unit/test_wake_model_package.py:19-51`（对应 `scripts/pack_wake_models.py:146-160`、`src/firmware/hid_bridge/partitions.csv:7`）；`tests/unit/firmware_wake_probe.cpp:69-105`（对应 `src/firmware/hid_bridge/voice_session.h:26-29`）
- 问题：`test_cached_models_pack_into_the_flash_partition` 直接用 `models.MODEL_OFFSET` 和 `models.MODEL_CAPACITY` 构造临时分区表，未校验 `src/firmware/hid_bridge/partitions.csv` 中的 `model` 分区偏移（`0x9F0000`）与容量（`0x600000`）同打包脚本常量保持一致，也未覆盖 `install()` 对错误分区布局或超容镜像的拒绝路径；另外 `firmware_wake_probe.cpp` 仅在空闲态调用 `voice.mute(true, ...)`，未覆盖录音进行中收到静音指令后经 `VoiceSession::mute()` 发出 `AudioFlags::kEnd` 并中止录音的组合路径。离线构建 `build.sh` 与 `test_firmware_audio.py` 已分别验证实际分区打包与 `Vad` 静音中止，故属可选覆盖增强。
- 建议：在 `tests/unit/test_wake_model_package.py` 增加对 `src/firmware/hid_bridge/partitions.csv` 的偏移/容量一致性断言及 `install()` 错位分区拒绝用例；在 `tests/unit/firmware_wake_probe.cpp` 增加录音期间调用 `voice.mute(true, ...)` 断言发出 `kEnd` 且 `!voice.recording()` 的检查。

## 结论

- 改测方向复核：无「迁就实现」的改测。`tests/unit/hid_session/session_cases.cpp:85` 仅随 `runGattCommand` 签名新增 `link` 参数补传 `bleHid.ownerLink()`，未修改或弱化既有断言；`tests/unit/test_firmware_audio.py` 删除 `test_wake_template_matches_envelope_and_rejects_silence` 及 `tests/unit/firmware_audio_probe.cpp` 删除 `wakeScenario`，属随生产 `audio.h` 移除旧声学包络 `WakeWord` 并由 WakeNet9 多模型测试（`tests/unit/test_firmware_wake.py`、`tests/unit/test_wake_model_package.py`）替代的合法删除。
- 本轮新发现：2 条（均为 minor，无 critical / important）。
- 未进表的提示：
    - 危险模式全量扫描未命中：无恒真断言、无弱化/注释/反转断言、无 `.skip`/`.only`、无静默错误标注、无 mock 被测逻辑本身。`tests/unit/test_wake_model_package.py:28` 仅替换外部权重校验表 `DIGESTS` 夹具以测试真实 `pack()`/`install()` 逻辑；`tests/unit/firmware_wake_probe.cpp` 仅以 lambda 注入硬件边界（模型加载、NVS 读写、BLE 通知）以驱动真实生产头文件。
    - 契约区 drift 核对：范围段中 13 套无品牌名唤醒词调整已注明按 2026-12-03 用户确认更新，与 `wake_selection.h`、`scripts/pack_wake_models.py` 及 `tests/unit/firmware_wake_probe.cpp` 断言一致；另观察到 `README.md:124` 仍写旧词「嗨，乐鑫」「小爱同学」（属文档范围，非测试文件问题，供 code review 关注）。
    - `tests/unit/firmware_wake_probe.cpp:17` 可顺手补充 `command.kind == aifei::Kind::kWakeSet` 显式断言，以及 `wake_list` 空分区输出 `active:null` 与 `wake_set` 缺参拒绝的细粒度用例。
- 总体判断：AC-001 至 AC-003 均有直接编译并执行生产代码的真实 host 单测与无 Wi-Fi 凭据离线构建独立复验支撑，AC-004 按 `[deploy]` 规则与已批准上下文透明披露为 `trust_prior`；无未解决 critical / important，全部 AC 为 `TICK-VALID`，判 PASS。
- 系统性 follow-up：无（设备接麦实测已由 `docs/pending/p034_t034_device_audio_verify.md` 跟踪，USB/BLE 插拔共存由 `docs/pending/p033_t033_dual_mode_device_verify.md` 跟踪）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立确认 `src/firmware/hid_bridge/secrets.h` 不存在后执行 `./src/firmware/build.sh` 离线构建通过（应用 1,183,900 B、全局 RAM 80,060 B、13 模型 `srmodels.bin` 3,783,697 B 写入 16 MiB 合并镜像）；`tests/unit/test_wake_model_package.py` 2 项、`tests/unit/test_firmware_audio.py::test_wiring_uses_offline_compatible_pins`（`pins=4,5,6,7`、`reserved=0`）与 `tests/unit/test_firmware_dual_mode.py` 全通过。
- AC-002：TICK-VALID，re_verified。独立重跑 `tests/unit/test_firmware_wake.py`（编译运行生产 `control_session.h`、`protocol.h`、`wake_selection.h`、`voice_session.h`）与 `tests/unit/test_firmware_audio.py`，验证空 token 拒绝、`wake_list`/`wake_set` 解析与鉴权、13 词索引与 512B 帧预算、非法词及加载/存储失败不破坏原设置、模拟重启恢复所选词、以及静音屏蔽/显式恢复/15 秒超时自动恢复监听全部通过。
- AC-003：TICK-VALID，re_verified。独立重跑 `pytest tests/unit -q`（412 passed，含 `test_firmware_wake.py`、`test_firmware_audio.py`、`test_hid_session_firmware.py` 新增 `dual_gatt_disconnect_releases_usb_hid`）与 Android `VoiceCodecTest`（`:app:testDebugUnitTest` 通过），验证统一 `kStart`/`kData`/`kEnd` 帧序列、固件与手机双向匹配的 IMA ADPCM 编解码（`{11, -19}` ↔ `0x7f` 及有符号 predictor）、无语音等待与静音断句结束、断连 `VoiceSession::abort()` 中止录音以及 BLE GATT 断连释放全部 USB/BLE 按下状态。
- AC-004：TICK-VALID，trust_prior。`[deploy]` 实机部署项无法由 reviewer 在离线环境独立复验；非麦克风部分依赖已独立复现的离线合一镜像构建产物（13 模型 3,783,697 B）及实施侧在 `docs/findings/d001_esp_sr_wakenet9_clean_oob_crash.md`、`docs/pending/p034_t034_device_audio_verify.md` 记录的 N16R8 + 魅族 20 真实 BLE 切换、重启持久化与同连接 HID 控制结果；INMP441 尚未到货，接麦后的声学唤醒、切词后再喊、实体按键录音清晰度与录音期 BLE HID 并发吞吐按已批准上下文挂账 `p034`（`todo`）补验，本轮不宣称已完成接麦声学实测。

coverage = 3 / 4

verdict: PASS

## Round 2 (2026-12-03T03:45:30+08:00)

reviewed_scope: 0396350381871531

### Findings

本轮零新 finding。

### 结论

- 前轮 finding 复核：
    - `t039_test_f001`（minor）：已消除。`tests/unit/hid_session/arduino_stubs.h:50-56` 新增 `on_delay` 钩子，`tests/unit/hid_session/session_cases.cpp:66-85` 与 `tests/unit/test_hid_session_firmware.py:79` 新增 `dual_gatt_hold_disconnect_releases_usb_hid`，在真实 `runGattCommand("hold 100 100 100")` 按下 `MOUSE_LEFT` 后的 `waitWhileControlling()` 等待期间注入 `BLEServer{}.disconnect(1)`，验证返回 `err disconnected` 并执行 `checkReleased()`，独立重跑通过。
    - `t039_test_f002`（minor）：已消除。`tests/unit/test_wake_model_package.py:19-28` 新增 `test_partitions_csv_matches_model_layout` 校验 `src/firmware/hid_bridge/partitions.csv` 的 `nvs` 与 `model` 偏移/容量与打包脚本一致，同文件 `:65-67` 新增错位分区表触发 `models.install()` 拒绝校验；`tests/unit/firmware_wake_probe.cpp:114-120` 新增录音进行中调用 `voice.mute(true, 18050, send)` 断言 `!voice.recording()` 且发出 `AudioFlags::kEnd`，独立重跑全部通过。
- 改测方向复核：无「迁就实现」的改测。本轮新增用例均验证既定 AC 行为与边界约束；既有测试变动仍仅限于随 `runGattCommand` 签名补传 `link` 及随生产移除旧包络 `WakeWord` 合法删除对应旧用例。
- 本轮新发现：0 条。
- 未进表的提示：
    - 危险模式全量复扫未命中：无恒真断言、无弱化/注释/反转断言、无 `.skip`/`.only`、无静默错误标注、无 mock 被测逻辑本身；`on_delay` 仅用于在时钟与 BLE 边界触发真实断连回调。
    - `hid_bridge.ino` 中 `#if ENABLE_VOICE` 下的 `requestWakeChange`/`replyToWakeChange` 跨会话过期回包及 `voice_service.h` 的 `Model::ensureClean()` 重载失败退避与按键前复位属板级/胶水层细节，当前由离线编译与实板 BLE 验证支撑，后续如扩展 host 胶水桩可按需补充。
- 总体判断：Round 1 全部 finding 均已实证消除，无新发现，AC-001 至 AC-003 经离线构建、414 项 Python/native 单测与 Android `VoiceCodecTest` 独立复验成立，AC-004 按 `[deploy]` 规则与已批准上下文透明披露为 `trust_prior`，全部 AC 为 `TICK-VALID`，判 PASS。
- 系统性 follow-up：无（设备接麦实测已由 `docs/pending/p034_t034_device_audio_verify.md` 跟踪，USB/BLE 插拔共存由 `docs/pending/p033_t033_dual_mode_device_verify.md` 跟踪）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立确认 `src/firmware/hid_bridge/secrets.h` 不存在后执行 `./src/firmware/build.sh` 离线构建通过（应用 1,184,124 B、全局 RAM 80,060 B、13 模型 `srmodels.bin` 3,783,697 B 写入 16,777,216 B 合并镜像）；`tests/unit/test_wake_model_package.py` 3 项（含 `test_partitions_csv_matches_model_layout` 与错位分区拒绝）、`tests/unit/test_firmware_audio.py::test_wiring_uses_offline_compatible_pins`（`pins=4,5,6,7`、`reserved=0`）与 `tests/unit/test_firmware_dual_mode.py` 全通过。
- AC-002：TICK-VALID，re_verified。独立重跑 `tests/unit/test_firmware_wake.py`（编译运行生产 `control_session.h`、`protocol.h`、`wake_selection.h`、`voice_session.h`，含录音期 `voice.mute(true)` 发 `kEnd` 中止用例）与 `tests/unit/test_firmware_audio.py`，验证空 token 拒绝、`wake_list`/`wake_set` 解析与鉴权、13 词清单及 512 B 帧预算、非法词与加载/保存失败保持原设置、重启恢复所选词、以及静音屏蔽/录音期静音中止/显式恢复/15 秒超时自动恢复监听全部通过。
- AC-003：TICK-VALID，re_verified。独立重跑 `pytest tests/unit -q`（414 passed，含 `test_firmware_wake.py`、`test_firmware_audio.py`、`test_hid_session_firmware.py` 的 `dual_gatt_disconnect_releases_usb_hid` 与 `dual_gatt_hold_disconnect_releases_usb_hid`）及 Android `./src/gradlew -p src :app:testDebugUnitTest --rerun --tests com.aifei.agent.voice.VoiceCodecTest`（通过），验证统一 `kStart`/`kData`/`kEnd` 帧序列、双向匹配的 IMA ADPCM 编解码、无语音等待与静音断句结束、断连 `VoiceSession::abort()` 中止录音，以及空闲与手势阻塞（`hold`）期间 BLE GATT 断连均立即返回 `err disconnected` 并释放全部按下状态。
- AC-004：TICK-VALID，trust_prior。`[deploy]` 实机部署项无法由 reviewer 在离线环境独立复验；非麦克风部分依赖已独立复现的离线合一镜像构建产物（13 模型 3,783,697 B）及实施侧在 `docs/findings/d001_esp_sr_wakenet9_clean_oob_crash.md`、`docs/pending/p034_t034_device_audio_verify.md` 记录的 N16R8 + 魅族 20 真实 BLE 切换、重启持久化与同连接 HID 控制结果；INMP441 尚未到货，接麦后的声学唤醒、切词后再喊、实体按键录音清晰度与录音期 BLE HID 并发吞吐按已批准上下文挂账 `p034`（`todo`）补验，本轮不宣称已完成接麦声学实测。

coverage = 3 / 4

verdict: PASS
