# Task spec

## 背景

当前 ESP32-S3 固件更新仍依赖接入电脑通过串口烧录，日常随身脱离电脑演进后操作成本过高。板载 16 MiB 分区表（`src/firmware/hid_bridge/partitions.csv`）已预留 `app0`（3 MiB）、`app1`（3 MiB）与 `otadata` 双 OTA 分区。本任务实现手机端通过已鉴权加密 BLE 通道直接向板子推送固件镜像、写入非活跃 OTA 分区、完整校验后自动切换启动槽位，并在新固件异常或未通过自检时自动回滚至上一可用分区，实现脱离电脑的安全无线固件升级。

## 契约区

### 范围

- 固件端：在已鉴权加密 BLE 会话上增加受保护的 OTA 升级通道（起传声明大小与 SHA-256、分块写入非活跃 `app0`/`app1` 分区、支持中止与断链清理、写完校验整包 SHA-256 与合法镜像头后切换启动分区并重启）；新固件首次启动完成 BLE/HID 基础初始化自检后确认当前槽位有效，自检失败或启动崩溃时自动回滚旧分区；升级全程保持 `nvs`（配对与唤醒词）与 `model` 分区不被破坏。
- 手机端：在设置页提供从本地文件选择固件包、升级前本地校验（体积、镜像头、摘要）、发起无线升级、实时进度显示、安全中止与结果反馈（含升级后回连确认新版本生效或回滚提示）。
- 配套测试：固件宿主测试（含断链、摘要错配、越界分块、未鉴权拒收、取消回退、启动自检确认/回滚状态机）与 Android 单测/Robolectric UI 测试。

### 非范围

- 不实现云端自动拉取固件或静默后台强制升级（必须由用户显式选包并确认触发）。
- 本期仅升级 `app0`/`app1` 固件应用分区，不通过 BLE 改写 `bootloader`、`partitions` 或 `model`（6 MiB 唤醒模型仍经有线安全刷写工具更新）。
- 不降低现有 BLE 加密与 `HID_TOKEN` 鉴权门槛，不修改长期规格 `docs/specs/standalone_voice_assistant.md`。

### 验收标准

<!-- 规范（门禁必留，不得删除） -->

只写可观察、可独立验证的行为；每条使用稳定且不复用的 `AC-NNN`。需真实部署或人工环境验证时在编号前加 `[deploy]`。创建时均为未勾选（`- [ ]`）；实施验证通过后由实施 Agent 就地打勾（`- [x]`）；由 Review Agent 独立复核打勾真实性。技术选型不作为行为 AC。review 判 FAIL 且需修改交付内容时，实施 Agent 撤回全部打勾，修复并重验后重新打勾；reviewer 用 `TICK-VALID` / `TICK-VOID` 逐条判定。

<!-- /规范 -->

- [x] AC-001：未鉴权或未加密连接发起 OTA 指令一律拒绝；升级前固件先释放活跃 HID 输入并互斥阻断普通输入指令；传输中发生断链、超界分块、乱序/错块、取消指令或 SHA-256 校验失败时，固件终止升级、保持原启动分区不变并可恢复正常 HID 与下次升级。
- [x] AC-002：固件端仅在完整写入非活跃 OTA 分区且通过镜像头与整包 SHA-256 校验后才切换启动槽位，绝不擦写 `nvs` 与 `model` 分区；新镜像启动后须通过自检才标记有效，否则触发自动回滚至上一可用分区。
- [x] AC-003：手机端提供用户触发的 BLE OTA 固件升级入口，发送前本地校验镜像合法性并计算摘要，传输过程展示进度与明确错误/中断状态，重启后自动回连并汇报新固件版本或回滚状态。
- [x] AC-004：固件宿主单测、Android 单测/UI 测试与真实 ESP32-S3 合一固件编译全部通过。
- [x] [deploy] AC-005：在魅族 20 + ESP32-S3 N16R8 真机（不接电脑串口）完成无线 BLE OTA 实测：从 `app0` 无线升级切换至 `app1` 并自动回连（配对与 13 套板载唤醒词完好保留、HID/语音正常），并至少完成一次故障/坏包拒收与启动回滚演练。

### 可测试性声明

<!-- 规范（门禁必留，不得删除） -->

逐条说明不可自动测试的 AC 及替代验证；全部可测则写“全部 AC 可自动测试”。

<!-- /规范 -->

- AC-001 至 AC-004 可通过宿主固件状态机单测、Android JVM/Robolectric 单测与真实 `arduino-cli` 编译自动验证。
- [deploy] AC-005 依赖真实 ESP32-S3 Bootloader OTA 槽位切换、真实 Flash 擦写及魅族 20 BLE 空中传输吞吐，须在真机实测验证。

## 上下文区

- 关联 spec：docs/specs/standalone_voice_assistant.md
- 来源：用户需求（2026-12-03 确认），承接既有 `partitions.csv` 双 OTA 分区设计与 `t047` 安全刷写基线。

### 有意不测

- 无线升级期间物理断电的破坏性重复测试：依赖 ESP-IDF `otadata` 双副本原子切换与校验机制保证原分区完整，真机侧做单次正常切换与坏包/主动回滚演练即可。

### 测试策略

- 先验证未知契约（Arduino-ESP32 4.0.0 预编译 Bootloader 是否开启 `CONFIG_BOOTLOADER_APP_ROLLBACK_ENABLE` 及 BLE GATT 分块流控上限），明确回滚机制后再按 TDD 实现固件 OTA 状态机与手机端升级器。
- 固件端与手机端覆盖完整异常矩阵（未鉴权、坏包、超限、断链、取消、重复起始、校验失败、回滚状态上报）。

### 未知契约清单

<!-- 规范（门禁必留，不得删除） -->

未核实的外部契约标为 `UNVERIFIED-BLOCKING` 或 `UNVERIFIED-SPIKE`；核实后改写为结论和验证方式。无则写“无”。

<!-- /规范 -->

- `esp32:esp32@4.0.0` 默认预编译 Bootloader 是否启用 `CONFIG_BOOTLOADER_APP_ROLLBACK_ENABLE`（决定 `esp_ota_mark_app_valid_cancel_rollback()` 在崩溃时是否自动硬件回滚）：已核实（2026-12-03 核查本机 `esp32s3-libs/4.0.0/sdkconfig`、`opi_opi/include/sdkconfig.h`、`bootloader_qio_80m.elf` 与 `cores/esp32/esp32-hal-misc.c`）。结论：`CONFIG_BOOTLOADER_APP_ROLLBACK_ENABLE=y` 与 `CONFIG_APP_ROLLBACK_ENABLE=y` 均已启用，Bootloader 支持 `ESP_OTA_IMG_PENDING_VERIFY` 自动回滚；且 Arduino 核心的 `initArduino()` 会在 `setup()` 前默认调用 `verifyOta()`（返回 `true`）自动确认镜像有效，因此固件必须覆盖 `verifyRollbackLater()` 返回 `true`，延迟至 BLE/HID 自检完成后再显式调用 `esp_ota_mark_app_valid_cancel_rollback()`。
- 魅族 20 BLE GATT 持续写分块流控与速率上限（带响应 Write vs 窗口确认 Write Without Response 在不断链且不触发看门狗下的吞吐）：已核实（2026-12-03 在魅族 20 + ESP32-S3 N16R8 真机对 1,203,008 字节固件进行 517 MTU / 496 B 载荷对照实测）。结论：`WRITE_TYPE_DEFAULT`（带响应逐块写入）传输加写入耗时 147,453 ms（约 7.97 KiB/s，端到端含重启回连 150,304 ms）；而 `WRITE_TYPE_NO_RESPONSE` 结合 `onCharacteristicWrite` 流控与 4096 B 窗口确认（`ack <offset>`）及固件 20 槽位环形队列仅耗时 29,391–29,534 ms（约 39.8–40.0 KiB/s，端到端含重启回连自检 28,178–32,357 ms），速度提升约 5 倍且全程不断链、不溢出、不触发看门狗；正式方案选用 `WRITE_TYPE_NO_RESPONSE` + 496 B 分块 + 4096 B 窗口确认。

### 风险与回退

- 风险：OTA 写入期间占用过多内存或阻塞 BLE 任务导致断链/看门狗复位；若 Bootloader 未开启自动回滚，坏镜像可能无法自动切回旧槽位。
- 回退：真机演练前须以 `scripts/firmware_flash.py backup` + `verify-backup` 保留已校验 16 MiB 完整备份；若 OTA 切换异常，可随时经串口执行 `scripts/firmware_flash.py rollback` 字节级恢复。

### 依赖与约束

- 复用 `src/firmware/hid_bridge/partitions.csv` 既有 `app0`（`0x10000`, 3 MiB）、`app1`（`0x310000`, 3 MiB）、`otadata`（`0xE000`）布局，不破坏 `nvs`（`0x9000`）与 `model`（`0x9F0000`）。
- 必须复用既有加密 BLE 连接与 `HID_TOKEN` 鉴权，不开放未鉴权升级入口。

### Finalization 时更新的 blueprint

- `docs/blueprint/architecture.md`：补充 BLE OTA 无线升级与双分区回滚架构边界。
- `src/firmware/hid_bridge/README.md`：补充 BLE OTA 协议与无线升级操作说明。
- `docs/blueprint/testing.md`：补充 BLE OTA 验收与回滚演练步骤。
