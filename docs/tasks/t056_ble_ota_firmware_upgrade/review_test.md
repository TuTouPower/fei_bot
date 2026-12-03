# Task review t056（reviewer_focus: 测试）

- task：`t056_ble_ota_firmware_upgrade`
- spec：`docs/tasks/t056_ble_ota_firmware_upgrade/task.md`
- diff_anchor：`d28bef4ba8d993f13227d66e071ced818e7bdf7d`
- target：`git diff d28bef4ba8d993f13227d66e071ced818e7bdf7d`
- round：1
- reviewed_at：2026-12-03T20:25:36+08:00
    reviewed_scope: 632691354fea2587

## Findings

### t056_test_f001 - AC-001 未鉴权或未加密连接拒收 OTA 指令完全无测试

- 严重度：important
- 锚点：AC-001（「未鉴权或未加密连接发起 OTA 指令一律拒绝」）
- 位置：`tests/unit/firmware_sketch_probe.cpp:240,302,360`、`tests/unit/test_firmware_sketch.py:220-260`、`tests/unit/test_firmware_ota.py:53-136`、`tests/unit/firmware_stubs/BLE.h:138-140,229-235`
- 问题：
    1. `firmware_sketch_probe.cpp` 中新增的 3 个 OTA 场景（`gatt_ota_happy_and_input_lock`、`gatt_ota_disconnect_and_abort_unlock`、`ota_boot_confirm_and_rollback_report`）均先调用 `pairRelativeOnly()`（强置 `peer.secured = true`）并先发送 `hello <HID_TOKEN>` 才下发 OTA 指令；全仓没有任何测试验证「未发送 `hello` / 错误口令 / 会话超时后发送 `ota_info` / `ota_begin` / `ota_end` / `ota_abort`」或「未加密链路（`peer.isEncrypted() == false`，`ownerLink == 0`）向 `kControlUuid` / `kOtaDataUuid` 写入 OTA 指令与分块」会被拒绝且不打开升级会话（亦无 Wi-Fi TCP 下发 `ota_begin`/`ota_end`/`ota_abort` 返回 `err ota requires ble` 的测试）。
    2. `tests/unit/firmware_stubs/BLE.h:138-140` 的 `createCharacteristic(BLEUUID uuid, int, BLEPermission)` 丢弃了 `BLEProperty` 与 `BLEPermission` 参数，`gattWrite`（`BLE.h:229-235`）也不检查加密权限，`tests/unit/test_ble_gatt_uuid_contract.py:57-73` 仅核对 UUID 未核对 `WriteEncrypted`/`ReadEncrypted`；即使移除 `src/firmware/hid_bridge/ota_service.h:83-88` 的加密权限或 `:93`/`:149` 的 `!link` 校验，现有全部测试仍可通过。
- 建议：在 `tests/unit/firmware_stubs/BLE.h` 中记录并校验特征权限（`WriteEncrypted` 要求 `peer.secured == true`），并在 `tests/unit/firmware_sketch_probe.cpp` 与 `tests/unit/test_firmware_sketch.py` 中补充未鉴权（`hello` 前/超期后）和未加密（`secured=false`）连接发起 `ota_info`/`ota_begin`/`ota_end`/`ota_abort` 及直写 `kOtaDataUuid` 一律被拒、不激活 OTA 的用例；另可补充 `test_ble_gatt_uuid_contract.py` 对 `WriteEncrypted`/`ReadEncrypted` 的契约校验。

### t056_test_f002 - AC-001 升级前释放活跃 HID 输入仅在用例名宣称，实际未断言释放结果

- 严重度：important
- 锚点：AC-001（「升级前固件先释放活跃 HID 输入」）
- 位置：`tests/unit/firmware_sketch_probe.cpp:241,256,277-283`、`tests/unit/test_firmware_sketch.py:220-233`
- 问题：`test_sketch_gatt_ota_upgrade_releases_hid_blocks_input_and_commits_slot` 在开始 OTA 前发送了 `"1 press"`（`firmware_sketch_probe.cpp:241`）使能按住态，随后发送 `"2 ota_begin ..."`（`firmware_sketch_probe.cpp:256`）。然而 `firmware_sketch_probe.cpp:277-283` 只输出 `gatt_notifications` 与 `boot_slot/ota_open/written/restarts`，既未输出 `test_mouse_events`（`press:1` / `release:1`）、`firmware_ble_stub::last_mouse_buttons`，也未输出 `consumer_releases`；`test_firmware_sketch.py:227` 仅断言 `"ctrl|1 ok" in gatt`（只证明 `1 press` 本身执行过），从未断言 `ota_begin` 前释放了活跃 HID 输入。若删除 `src/firmware/hid_bridge/hid_bridge.ino:620` 的 `releaseAll()`，该测试仍会全绿通过（测试存在但未验证声称行为）。
- 建议：在 `firmware_sketch_probe.cpp` 的 `gatt_ota_happy_and_input_lock` 场景中打印 `test_mouse_events`、`last_mouse_buttons`（及/或 `consumer_releases`），并在 `test_firmware_sketch.py` 明确断言 `2 ota_begin` 之后按键已归零（出现 `release:1` 且 `last_mouse_buttons=0`）。

### t056_test_f003 - AC-002 启动自检失败自动回滚触发路径无测试，用例仅手动伪造回滚后状态

- 严重度：important
- 锚点：AC-002（「新镜像启动后须通过自检才标记有效，否则触发自动回滚至上一可用分区」）
- 位置：`tests/unit/firmware_sketch_probe.cpp:325-368`、`tests/unit/test_firmware_sketch.py:247-260`、`tests/unit/firmware_stubs/esp_ota_ops.h:54,148-153`
- 问题：
    1. `src/firmware/hid_bridge/ota_service.h:101-125` 的 `pollBootConfirm(bool subsystemsReady, bool voiceReady)` 负责在 `!subsystemsReady`（`:103-106`）或 `!voiceReady` 超时 5000 ms（`:122-124`）时调用 `esp_ota_mark_app_invalid_rollback_and_reboot()` 触发回滚。`tests/unit/firmware_stubs/esp_ota_ops.h:54,148-153` 虽预置了 `mark_invalid_rollback_calls` 计数，但全仓没有任何测试触发过 `esp_ota_mark_app_invalid_rollback_and_reboot()` 或断言 `mark_invalid_rollback_calls`。
    2. `ota_boot_confirm_and_rollback_report`（`firmware_sketch_probe.cpp:347-368`）仅验证了正常路径的延迟确认（且 `test_firmware_sketch.py` 以 `-DENABLE_VOICE=0` 编译使 `hid_bridge.ino:760` 硬编码传入 `voiceReady=true`），随后便通过 `reset()` 手动硬编码 `running_slot = 0` 与 `last_invalid_slot = 1` 来测 `ota_info` 报文格式，完全绕过了自检失败触发回滚的生产逻辑。若删去 `pollBootConfirm` 中调用 `esp_ota_mark_app_invalid_rollback_and_reboot()` 的代码或错误标记 valid，所有单测仍可通过。
- 建议：在 `firmware_ota_probe.cpp`（或独立引入 `ota_service.h` 的宿主探针 / sketch 场景）直接驱动 `BleOtaService::pollBootConfirm` 覆盖 `!subsystemsReady` 立即回滚与 `voiceReady=false` 超过 `kBootSelfTestTimeoutMs`（5000 ms）触发回滚的两条分支，断言 `mark_invalid_rollback_calls` 递增、`boot_slot` 切回旧槽位且未调用 `esp_ota_mark_app_valid_cancel_rollback()`。

### t056_test_f004 - 固件 OTA 宿主单测缺少超界分块、服务层失败与数据/NVS 完整性断言

- 严重度：minor
- 锚点：AC-001（「超界分块」「恢复正常 HID 与下次升级」）、AC-002（「完整写入非活跃 OTA 分区」「绝不擦写 `nvs` 与 `model` 分区」）
- 位置：`tests/unit/test_firmware_ota.py:98-136`、`tests/unit/test_firmware_sketch.py:220-260`、`tests/unit/firmware_stubs/esp_ota_ops.h:52`
- 问题：
    1. `test_firmware_ota.py` 未测试 `OtaSession::feedChunk`（`src/firmware/hid_bridge/ota_session.h:237-251`）单块长度超限（`len > 496` 或 `len == 0` 返回 `err ota invalid chunk size`）与尾块溢出预期总长（`len > expectedSize - received` 返回 `err ota size overflow`）；也未在 `BleOtaService`（`src/firmware/hid_bridge/ota_service.h:200-224,261-268,329-338`）层覆盖畸形分包（`malformedPacket_`）、环形缓冲溢出（`ringOverflow_`）、`ota_end` SHA-256 不匹配/不完整与 `esp_ota_end` 失败（`esp_ota_ops.h:52` 已定义 `force_end_fail` 但未使用）时 `boot_slot` 保持不变。
    2. `test_sketch_gatt_ota_upgrade_releases_hid_blocks_input_and_commits_slot`（`test_firmware_sketch.py:233`）仅断言 `written=512`（长度），未比对 `firmware_ota_stub::written_image` 与上传镜像的逐字节一致性，也未断言 `ble_hid:phone` 等非 `ota` 命名空间 NVS 键在升级后完整保留；`gatt_ota_disconnect_and_abort_unlock` 未断言第 4 条 `ota_begin` 的 `ctrl|4 ok` 回复及断链清理后再连入的 HID/下次 OTA 恢复。
- 建议：补充上述边界分支用例与 `written_image` 字节核对、`Preferences` 保留断言及断链后重连 HID/再次 OTA 恢复验证。

### t056_test_f005 - Android 端缺少 UI 中止/失败/回滚结果反馈、`ota_info` 快照解析及 `BleOtaTest` 已声明错误分支测试

- 严重度：minor
- 锚点：AC-003（「传输过程展示进度与明确错误/中断状态，重启后自动回连并汇报新固件版本或回滚状态」）
- 位置：`src/app/src/test/java/com/aifei/agent/ui/OtaSettingsUiTest.kt:78-299`、`src/app/src/test/java/com/aifei/agent/bridge/BleOtaTest.kt:57-61,175`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:709-725`
- 问题：
    1. `OtaSettingsUiTest.kt` 未覆盖点击 `btnAbortOta`（`StandaloneAgentHost.abortOtaUpgrade()`）触发 `OtaPhase.CANCELLED` 的 UI 中止交互与状态显示，也未覆盖 `OtaUpgradeOutcome.Failed` 与 `OtaUpgradeOutcome.RolledBack` 经 `StandaloneAgentHost.applyOtaOutcome` 渲染到 `tvOtaProgress`（`"错误：..."`）及 `tvOtaFirmwareInfo` 更新的用例；测试 1 通过 `installTestPeripheral` 直接注入硬编码的 `PeripheralStatusSnapshot`，而 `StandaloneAgentHost.buildConnectedPeripheralSnapshot`（`standalone_agent_host.kt:709-725`）对 `ota_info` JSON 的解析与回滚告警构造未被任何单测覆盖（`StandaloneRuntimeWiringTest.kt:666` 仅测了 `wake_list`）。
    2. `BleOtaTest.kt:57-61` 在 `FakeOtaTransport` 中声明了 `failChunkAtOffset`、`rejectBeginReply`、`rejectEndReply`、`reconnectSucceeds`，但在全部 4 个 `@Test` 中均未使用，导致 `BleOtaClient` 的分块传输断连、`ota_begin`/`ota_end` 拒收、重启回连超时、`before.state == "pending_verify"` 与 `image.sizeBytes > before.maxBytes` 分支未测；另 `BleOtaTest.kt:175` 仅校验分块总字节数，未校验顺序偏移与逐字节内容一致。
    3. `OtaSettingsUiTest.kt:267` 对未实际传入 `StandaloneAgentHost` 的局部 `image` 变量执行 `assertTrue(image.sizeBytes == 1024)`，属冗余无效断言（该用例核心互斥断言在 `:257-258,266`）。
- 建议：在 `OtaSettingsUiTest` 补齐 `btnAbortOta` 点击、`Failed`/`RolledBack` 结果渲染与 `buildConnectedPeripheralSnapshot` 的 `ota_info` 解析测试，移除 `:267` 冗余断言；在 `BleOtaTest` 启用 `FakeOtaTransport` 既有的错误注入字段并补齐分块偏移与载荷字节断言。

## 结论

- 改测方向复核：无。相对基准 `d28bef4ba8d993f13227d66e071ced818e7bdf7d` 未删除、跳过或弱化任何既有测试与断言，所有针对既有测试/桩文件的改动均为向后兼容的桩能力扩展及新增用例。
- 本轮新发现：5 条（`important` 3 条：`t056_test_f001`、`t056_test_f002`、`t056_test_f003`；`minor` 2 条：`t056_test_f004`、`t056_test_f005`）。
- 未进表的提示：
    1. `test_firmware_sketch.py`、`test_firmware_ble_touch.py` 与 `test_hid_session_firmware.py` 均以 `-DENABLE_VOICE=0` 编译，导致 `hid_bridge.ino` 中与 `voice.setOtaBusy(...)`、`voiceReady && voice.initialized()` 相关的 OTA 联动路径未在宿主测试中编译执行，仅在 `./src/firmware/build.sh`（`-DENABLE_VOICE=1`）编译与真机演练中覆盖。
    2. `BleGattTransport` 新增的 OTA GATT 方法（`otaMaxPayloadBytes`、`writeOtaChunk`、`pollOtaNotify`、`subscribeOtaIfPresent`）及 `StandaloneAgentHost.createLiveOtaTransport` 受限于 Android `BluetoothGatt` 框架边界无离线单测，当前依赖真机实测（AC-005）覆盖。
- 总体判断：存在 3 条未解决的 `important` 测试覆盖/可信度阻塞项（AC-001 鉴权/加密拒绝缺测与 HID 释放未断言、AC-002 启动自检失败触发回滚分支缺测且测试伪造回滚后状态），AC-001 与 AC-002 判 `TICK-VOID`，本轮判 FAIL。
- 系统性 follow-up：无（`BLE.h` 桩权限校验缺失、OTA 宿主边界补全与 Android UI/快照补充均属于当前 task `t056` 本身的可验证范围）。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。复核 `tests/unit/test_firmware_ota.py`、`tests/unit/test_firmware_sketch.py`、`tests/unit/firmware_sketch_probe.cpp` 与 `tests/unit/firmware_stubs/BLE.h` 并重跑 `pytest tests/unit -q`，发现完全未测未鉴权/未加密连接发起 OTA 指令被拒（且 `BLE.h` 桩丢弃权限参数），且 `test_sketch_gatt_ota_upgrade_releases_hid_blocks_input_and_commits_slot` 虽构造 `1 press` 却未断言 HID 释放（`t056_test_f001`、`t056_test_f002`）。
- AC-002：TICK-VOID，re_verified。复核 `tests/unit/firmware_sketch_probe.cpp:325-368`、`tests/unit/test_firmware_sketch.py:247-260` 与 `tests/unit/firmware_stubs/esp_ota_ops.h` 并重跑验证，发现 `ota_boot_confirm_and_rollback_report` 未触发或断言 `BleOtaService::pollBootConfirm` 的自检失败自动回滚调用（`mark_invalid_rollback_calls` 零使用），仅手动设置 `running_slot=0` 与 `last_invalid_slot=1` 伪造回滚后状态（`t056_test_f003`）。
- AC-003：TICK-VALID，re_verified。查证 `src/app/src/test/java/com/aifei/agent/bridge/BleOtaTest.kt` 与 `src/app/src/test/java/com/aifei/agent/ui/OtaSettingsUiTest.kt` 并以 `--rerun-tasks` 重跑通过（`BleOtaTest` 4/4、`OtaSettingsUiTest` 3/3），真实覆盖本地镜像头/芯片/体积/摘要校验、窗口分块升级、取消/错误/二次回滚状态机及设置页选包/启动/互斥门禁（UI 中止与失败回滚渲染补充见 `t056_test_f005`）。
- AC-004：TICK-VALID，re_verified。独立重跑全量 `pytest tests/unit -q`（476 passed）、`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest --rerun-tasks`（BUILD SUCCESSFUL）、`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug`（BUILD SUCCESSFUL）、`python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）及 `./src/firmware/build.sh`（ESP32-S3 合一固件编译通过，1,202,824 B + ESP-SR 模型镜像打包成功），全部通过。
- AC-005：TICK-VALID，trust_prior。真实魅族 20 + ESP32-S3 N16R8 硬件无线升级与回滚演练依赖物理真机，离线评审无法独立复验，依据 `docs/tasks/t056_ble_ota_firmware_upgrade/progress.md` 记录的 `app0 -> app1` 1.2 MB 吞吐对照、坏包拒收、中途 `ota_abort`、自检失败 `0.4.2-bad` 自动回滚上报 `last_invalid=app0` 及 13 套唤醒词与配对保留实测结论认可。

coverage = 4 / 5

verdict: FAIL

## Round 2 (2026-12-03T21:44:53+08:00)

- round：2
- reviewed_at：2026-12-03T21:44:53+08:00

reviewed_scope: 124293847707e1b5

### 前轮 Finding 复核

- `t056_test_f001`：**已消除**。核查 `tests/unit/firmware_stubs/BLE.h:54-55,142-145,234-240`、`tests/unit/test_ble_gatt_uuid_contract.py:74-75`、`tests/unit/firmware_sketch_probe.cpp:378-439`、`tests/unit/firmware_ota_probe.cpp:203`、`tests/unit/test_firmware_ota.py:172` 与 `tests/unit/test_firmware_sketch.py:254-268`：`BLE.h` 桩已记录特征权限并拦截 `WriteEncrypted` 未加密写入；合同单测校验 `ota_service.h` 数据/通知特征权限；sketch 单测实测未加密链路写入（`rejected_unenc=3`、`unenc_open=0`）、已加密但未 `hello` / 错口令 / 10 秒会话超期后的 `ota_info` / `ota_begin` / `ota_end` / `ota_abort`（`gatt.count("ctrl|err auth") == 6`、`unauth_open=0`）以及 Wi-Fi TCP 拒绝（`1/2/3 err ota requires ble`），另有 `service_edges` 覆盖 `link=0` 返回 `err auth`。
- `t056_test_f002`：**已消除**。核查 `tests/unit/firmware_sketch_probe.cpp:246,261,294-307` 与 `tests/unit/test_firmware_sketch.py:220-236`：`gatt_ota_happy_and_input_lock` 先发 `1 press` 再发 `2 ota_begin`，经真实 `hid_bridge.ino` `releaseAll()` 与 `BLECharacteristic::notify` 输出并明确断言 `mouse_events=press:1,release:1 last_buttons=0`。
- `t056_test_f003`：**已消除**。核查 `tests/unit/firmware_ota_probe.cpp:122-182` 与 `tests/unit/test_firmware_ota.py:163-167`：新增 `boot_confirm_and_rollback` 直接驱动生产 `BleOtaService::pollBootConfirm` 覆盖 `!subsystemsReady` 立即回滚（`c1_inv=1 c1_val=0 c1_slot=0`）、`voiceReady=false` 在 1200 ms 未过早回滚（`c2_mid=0/0`）并在 5100 ms 越过 `kBootSelfTestTimeoutMs` 后回滚（`c2_inv=1 c2_val=0 c2_slot=0`），以及健康自检满 1000 ms 后才确认（`c3_early=0 c3_val=1 pending=0`）；配合 `tests/unit/firmware_sketch_probe.cpp:473-514` 与 `tests/unit/test_firmware_sketch.py:271-284` 经真实 `setup()/loop()` 验证延迟确认与回滚报告。
- `t056_test_f004`：**已基本消除**。核查 `tests/unit/firmware_ota_probe.cpp:184-256`、`tests/unit/test_firmware_ota.py:144-181`、`tests/unit/firmware_sketch_probe.cpp:234-238,282-307,343-377` 与 `tests/unit/test_firmware_sketch.py:233-251`：已补齐 497 B 超长分块、0 B 空分块、尾块溢出、`malformedPacket_`、环形缓冲溢出、`esp_ota_end` 失败保持 `fail_slot=0`、`kRebooting` 宽限期保护、`written_image` 全包 SHA-256 逐字节一致性核对（`sha_match=1`）、`ble_hid:phone` NVS 保留（`nvs_phone=aa:bb:cc:dd:ee:01`）、`ctrl|4 ok` 及断链清理后重连 HID 与下次 OTA 恢复；剩余 3 个服务层/重复起始/未完成结束边缘分支续编为本轮 `minor`（`t056_test_f006`）。
- `t056_test_f005`：**已消除**。核查 `src/app/src/test/java/com/aifei/agent/ui/OtaSettingsUiTest.kt:265-450` 与 `src/app/src/test/java/com/aifei/agent/bridge/BleOtaTest.kt:175-183,232-328`：`OtaSettingsUiTest` 已补齐点击 `btnAbortOta` 取消、`Failed`/`RolledBack` 结果渲染至 `tvOtaProgress`/`tvOtaFirmwareInfo`、`reportOtaSelectionError`、`buildConnectedPeripheralSnapshot` 的 `ota_info` 回滚字段解析与空 Token 错误提示，并移除原 `:267` 冗余局部断言；`BleOtaTest` 已启用全部 `FakeOtaTransport` 错误/断连/回连注入字段，补齐分块偏移与逐字节重装 SHA-256 校验，并覆盖 `pending_verify` 轮询与二次回滚重启捕捉。

### Findings

#### t056_test_f006 - 固件端重复 ota_begin、未传满 ota_end 与 BleOtaService::endOta 校验失败清理分支尚无直接单测

- 严重度：minor
- 锚点：`测试策略`（「重复起始」「校验失败」异常矩阵）及 AC-001/AC-002 扩展边界覆盖
- 位置：`tests/unit/firmware_ota_probe.cpp:78-120,184-256`、`tests/unit/test_firmware_ota.py:120-181`、`src/firmware/hid_bridge/ota_session.h:195-198,247-251`、`src/firmware/hid_bridge/ota_service.h:190-200`
- 问题：`test_firmware_ota.py` 已在 `OtaSession` 层验证 `ota_end` SHA-256 错配及在 `BleOtaService` 层验证 `esp_ota_end` 失败，但固件宿主单测尚未直接触发 `OtaSession::begin` 活跃态重复起始（`err ota already active`）、未传满预期字节直接 `ota_end`（`err ota incomplete`），以及 `BleOtaService::endOta` 因 `session_.verifyEnd` 失败直接执行 `closeHardwareHandle(true); freeRing();` 的服务层资源清理分支。
- 建议：在 `firmware_ota_probe.cpp` 与 `test_firmware_ota.py` 的 `session` 与 `service_edges` 场景补充上述 3 个边界用例断言。

### 结论

- 前轮 finding 复核：Round 1 全部 3 条 `important` 阻塞项（`t056_test_f001`、`t056_test_f002`、`t056_test_f003`）及 `t056_test_f005`（`minor`）均已彻底消除，`t056_test_f004`（`minor`）核心阻塞与数据/NVS/断链恢复断言均已补齐。
- 改测方向复核：无。本轮新增与修改的测试均围绕 Round 1 缺口补充断言与分支，未删弱、跳过或迁就实现改写任何既有断言。
- 本轮新发现：1 条（`minor`：`t056_test_f006`；0 条 `critical`/`important`）。
- 未进表的提示：
    1. `test_firmware_sketch.py` 仍以 `-DENABLE_VOICE=0` 编译宿主二进制，`hid_bridge.ino` 中 `voice.setOtaBusy(...)` 及 `voiceReady && voice.initialized()` 联动仅在 `./src/firmware/build.sh`（`-DENABLE_VOICE=1`）编译与真机实测（AC-005）覆盖；`OtaSettingsUiTest.kt:388` 直接调用 `reportOtaSelectionError` 而未注入失败的 `ContentResolver.openInputStream`，属可选补充。
    2. `BleGattTransport` OTA GATT 底层回调与 `refreshGattCache()` 依赖 Android `BluetoothGatt` 边界，经真机实测（AC-005）验证。
- 总体判断：Round 1 全部阻塞测试缺陷已真实消除并经独立重跑全部通过，无未解决的 `critical`/`important` finding，所有 AC 测试与验证支撑成立，本轮判 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `tests/unit/firmware_stubs/BLE.h`、`tests/unit/test_ble_gatt_uuid_contract.py`、`tests/unit/firmware_ota_probe.cpp`、`tests/unit/test_firmware_ota.py`、`tests/unit/firmware_sketch_probe.cpp` 与 `tests/unit/test_firmware_sketch.py` 并重跑全绿，实证覆盖未加密写入拦截、未鉴权/错口令/超期/TCP 拒绝、`1 press` 后 `2 ota_begin` 释放活跃 HID（`mouse_events=press:1,release:1 last_buttons=0`）、输入指令阻断、断链/取消/越界/乱序/错块/SHA-256 错配终止升级并恢复 HID 与下次升级。
- AC-002：TICK-VALID，re_verified。核查并重跑 `test_sketch_gatt_ota_upgrade_releases_hid_blocks_input_and_commits_slot`（验证 `written=512`、`sha_match=1`、`nvs_phone=aa:bb:cc:dd:ee:01`、`boot_slot=1`）、`test_ota_service_edges_permissions_ring_and_rebooting_guard`（验证 `esp_ota_end` 失败保留 `fail_slot=0`）、`test_ota_service_boot_confirm_and_rollback_triggers`（直接驱动 `BleOtaService::pollBootConfirm` 覆盖 `!subsystemsReady` 立即回滚与 5000 ms `!voiceReady` 超时回滚及 1000 ms 延迟确认）及 `test_sketch_boot_selftest_defers_confirmation_and_reports_rollback`。
- AC-003：TICK-VALID，re_verified。核查并重跑 `BleOtaTest`（5/5 passed：镜像头/芯片/体积/摘要校验、分块偏移与逐字节重装 SHA-256、`pending_verify` 轮询与二次回滚重启、前置拒收/传输断连/小 MTU/回连超时）与 `OtaSettingsUiTest`（5/5 passed：选包校验/启用门禁、AI 任务互斥、`btnAbortOta` 点击取消、`Failed`/`RolledBack` 文案与 `tvOtaFirmwareInfo` 渲染、`buildConnectedPeripheralSnapshot` 解析 `ota_info` 及空 Token 提示）。
- AC-004：TICK-VALID，re_verified。独立重跑 `./src/firmware/build.sh`（ESP32-S3 合一固件编译成功 1,202,628 B 并打包 ESP-SR 模型）、`python3 -m py_compile scripts/*.py tests/e2e/*.py`（exit 0）、`pytest tests/unit -v`（480 passed）、`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest --rerun-tasks :testapp:processReleaseMainManifest assembleDebug lintDebug --console=plain`（BUILD SUCCESSFUL，`app` 225 tests、`testapp` 19 tests，0 failed / 0 errors / 0 skipped）及 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped），全部通过。
- AC-005：TICK-VALID，trust_prior。真实魅族 20 + ESP32-S3 N16R8 硬件无线 OTA 切换与回滚演练依赖物理真机，离线评审无法独立复验，依据 `docs/tasks/t056_ble_ota_firmware_upgrade/progress.md` 记录的 `app0 <-> app1 <-> app0` 双向升级（含 GATT 缓存刷新与 1.2 MB 吞吐对照）、坏包拒收、`ota_abort` 中止、`0.4.2-bad` 自检失败自动回滚（`last_invalid=app0`）及 13 套唤醒词与配对保留实测记录认可。

coverage = 4 / 5

verdict: PASS
