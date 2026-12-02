---
tid: "t039"
slug: "esp32_unified_firmware_wakewords"
title: "ESP32-S3 单板合一固件、无 Wi-Fi 启动与多唤醒词烧录切换"
status: "done"
branch: "t039_esp32_unified_firmware_wakewords"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "6944adbb74b9ea480157279a7359168b467512a1"
spec_source_sha: "6944adbb74b9ea480157279a7359168b467512a1"
depends_on: ""
conflicts_with: ""
note: "脱离电脑单板方案：HID+音频单镜像合流与多套预训练唤醒词烧录切换"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

官方模型打包探针生成 873,333 字节镜像。Arduino ESP32 4.0.0 的 ESP-SR 2.6.2、USB HID 与 BLE 离线链接通过，静态 RAM 73,084 字节，模型切换和并发动态内存待实机量测。

- 合一固件用核心 0 采音、唤醒和压缩，核心 1 继续运行 BLE/USB HID 控制。独立语音 sketch 和声学包络测试随其生产路径移除。
- 模型切换先加载候选再写 NVS，成功后应答。切换失败保持旧词。每包包含一个完整 ADPCM 块，手机解码覆盖有符号采样和负差分。
- 主干交接文档两项既有断言失败已复现。t039 更新完整基线提交号与未烧录验收状态，保留原断言。
- 工作区默认解析到 Python 3.9.6，使用本机 Python 3.15.2 执行模板与设备工具，无需改模板。
- 2026-12-03T02:14:28+08:00，保留 attempt 1 实施现场用于后续实机验收。恢复入口为主仓 `task.py recovery t039`。
- 2026-12-03T02:30:20+08:00，attempt 2。用户确认 INMP441 尚未到货，授权烧录测试板。读取并校验 72 KiB 启动及设置区，核对旧应用头与现有烧录备份一致。合一镜像五段写入均通过校验，保留配对 NVS。
- 首次启动发现 NimBLE 拒绝缺少读取属性的加密音频通知特征。补齐属性交集后重新烧录，串口确认语音服务初始化成功，默认模型在约 0.4 秒内完成启动。当前固件关闭 Wi-Fi。
- 实板串口探针调用同一生产语音服务，依次加载三套模型、拒绝无效选择、重启后恢复所选词并恢复默认词。加载耗时 36–41 ms，切换期间内部堆最低约 84 KB。该数据在 BLE 广播状态采集，手机连接并发仍待验。探针结束后回刷修正后的合一固件，重新上电启动时确认默认模型成功加载。
- 魅族系统拦截临时手机 BLE 验收工具安装，未改变手机配置。缺麦克风期间保留 AC-004 待验。
- 2026-12-03T02:54:23+08:00，attempt 3。通过手机端已安装的 `com.aifei.agent` `BleHidDebugReceiver` 跑真机 BLE 直连验收，捕获并定位了致命崩溃：ESP-SR 2.6.2 `wakenet9_quantized::model_clean()` 存在越界缺陷（对 6 项队列数组循环 `0..8` 读取到 `0xbaad5678` 触发 Core 0 `LoadProhibited`，记入 `d001`）。在 `voice_service.h` 移除 `api->clean()` 调用，改为延迟标记并在下次 `detect()` 前干净重建实例。
- 重新编译烧录至 N16R8 后，魅族 20 经真实 BLE GATT 直连通过：`ping`、`status`（`mode=ble_rel`、`ble=ok`）、`wake_list`（3 套模型）、`wake_set invalid-verify` 拒绝且不改当前词、在线切 `hilexin`（40 ms，内部堆剩余 86,308 B，PSRAM 7,742,236 B）与 `xiaoaitongxue`（40 ms，内部堆剩余 86,416 B，PSRAM 7,743,596 B）、同连接 BLE HID `move 15 0`/`move -15 0`/`reset` 均返回 `ok`；硬 RTS 重启后经真实 BLE 复查 `wake_list` 仍保持 `xiaoaitongxue`，随后切回默认 `nihaoxiaozhi`。
- 修复后完整重跑全部自动化门禁：无 Wi-Fi 凭据离线构建通过（应用 1,183,544 B / 37%，静态 RAM 80,060 B / 24%，三模型打包一致）；Python 单测 412 通过；Android JVM、Debug 构建、lint、release 清单合并通过；模板契约 393 通过 / 1 跳过；魅族 20 设备回归 11/11 通过。仅余 INMP441 到货后的真实声学唤醒与按键录音验收。
- 2026-12-03T03:15:00+08:00，按用户明确决策更新两项范围：(1) 增补 12 个无品牌名现成唤醒词并移除「嗨，乐鑫」「小爱同学」，改为打包 13 套无品牌名 WakeNet9 模型（`3,783,697` B），通过自定义 `src/firmware/hid_bridge/partitions.csv` 将 `model` 分区扩至 6 MiB（偏移 `0x9F0000`，保留 NVS `0x9000`）；实板刷入后经魅族 20 真实 BLE 实测 13 词清单、已移除词拒绝、切 `sophia`/`himiaomiao`（41 ms，内部堆 83.6 KB，PSRAM 7.74 MB）、硬重启保留 `himiaomiao`、恢复默认 `nihaoxiaozhi` 与同连接 `move`/`reset` 全通过；(2) 因 INMP441 尚未到货，经用户确认将 AC-004 剩余接麦声学/按键录音实测挂账 `p034`，勾选 AC-004（供 review 按 `[deploy]` `trust_prior` 披露，绝不宣称已完成接麦声学实测）并进入双路独立复审收尾以解除 `t043`–`t042` 阻塞。
- 13 词最终门禁全绿：无 Wi-Fi 离线构建通过（应用 1,183,900 B，静态 RAM 80,060 B，13 模型 3,783,697 B）；Python 单测 412 通过；Android JVM、Debug 构建、lint、release 清单合并通过；模板契约 393 通过 / 1 跳过；魅族 20 设备回归 11/11 通过。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T03:30:50+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t039_code_f001|important|已修|将固件烧录说明由 `arduino-cli upload` 改为显式包含 `0x9F0000` `srmodels.bin` 与全量 `merged.bin` 的 `esptool` 命令，并注明 `PartitionScheme=custom` 不会经 `arduino-cli upload` 刷模型分区|src/firmware/hid_bridge/README.md:25-44|
|t039_code_f002|minor|已修|同步更新根 `README.md` 唤醒词列表为当前 13 套无品牌名模型并修正真机验证状态说明|README.md:124-133|
|t039_code_f003|minor|已修|`Model::ensureClean()` 重载失败时保留 `name` 与 `needsReset=true` 并以 1000 ms 退避重试，避免偶发创建失败导致唤醒检测永久失活|src/firmware/hid_bridge/voice_service.h:60-128|
|t039_code_f004|minor|已修|PTT 按键触发录音前清零 `state.used` 并调用 `state.current.reset()`，避免录音结束后拼接按键前残留采样|src/firmware/hid_bridge/voice_service.h:221-235|
|t039_code_f005|minor|已修|将 `VoiceService::capture()` 拆分为 `initMic`/`loadCandidate`/`initModels`/`syncLink`/`applyControls`/`pollButton`/`processFrame` 独立辅助函数，降低单函数圈复杂度|src/firmware/hid_bridge/voice_service.h:145-281|
|t039_test_f001|minor|已修|在 `tests/unit/hid_session/` 新增 `dual_gatt_hold_disconnect_releases_usb_hid` 用例覆盖 `waitWhileControlling()` 手势期间断连返回 `err disconnected` 并释放按键|tests/unit/hid_session/arduino_stubs.h:50-56;tests/unit/hid_session/session_cases.cpp:66-84;tests/unit/test_hid_session_firmware.py:79|
|t039_test_f002|minor|已修|新增 `test_partitions_csv_matches_model_layout` 与 `install()` 错位分区表拒绝断言，并在 `firmware_wake_probe.cpp` 新增录音期 `mute(true)` 发 `kEnd` 中止录音断言|tests/unit/test_wake_model_package.py:19-30,65-67;tests/unit/firmware_wake_probe.cpp:114-121|

### Round 2 (2026-12-03T03:47:44+08:00)

Round 2 零 finding。

### Round N (YYYY-MM-DDThh:mm:ss+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t000_code_f001|critical/important/minor|已修/遗留/撤回|一句话|文件:行 / pNNN / tid|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：AC-001 至 AC-003 与 AC-004 非麦克风实板 BLE 部分全部通过；AC-004 接麦声学与按键录音实测经用户确认挂账 `p034`。
- 测试：断网且无 Wi-Fi 凭据构建通过（应用 1,184,124 字节，静态 RAM 80,060 字节，13 套无品牌名 WakeNet9 模型 3,783,697 字节，自定义 6 MiB `model` 分区）。Python 语法与 414 项单测通过；Android JVM、Debug 构建、lint、release 清单合并通过；模板契约 393 通过、1 跳过。
- 黑盒：魅族 20 测试 App 回归 11/11 通过。N16R8 实板烧录 13 模型与修复后的合一固件、无 Wi-Fi 启动、魅族 20 真实 BLE GATT 直连（`ping`/`status`/`wake_list`/拒绝已移除词 `hilexin` 与 `xiaoaitongxue`/在线切换耗时 38–44 ms、内部堆约 83 KB、PSRAM 约 7.74 MB）、硬件重启保留与同连接 BLE HID 控制（`move`/`reset`）均通过；并定位修复 ESP-SR 2.6.2 `model_clean()` 越界崩溃（`d001`）。INMP441 尚未到货，接麦后的声学唤醒与按键录音挂 `p034`。
- review：code 与 test 双路 Round 2 均 PASS（Round 1 共 7 条 finding 全部实证修复，Round 2 零新 finding，`reviewed_scope=0396350381871531`，4/4 AC 均为 `TICK-VALID`，AC-001~003 `re_verified`，`[deploy]` AC-004 按已批准挂账 `p034` 以 `trust_prior` 披露）。
- AC 判定：见 `task.md` 行内打勾；AC-004 非麦实板 BLE 部分已真机验证，接麦声学与按键录音按用户授权挂 `p034` 并以 `trust_prior` 披露。

### 结果摘要

- 合一镜像与 13 套无品牌名唤醒词模型已离线打包并通过 N16R8 + 魅族 20 真机 BLE 切换/重启持久化/同连接 HID 验收，生产固件默认关停 Wi-Fi；发现并修复 ESP-SR 2.6.2 越界崩溃（`d001`）；接麦声学实测挂 `p034`，USB/BLE 插拔共存仍由 `p033` 跟踪。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。
