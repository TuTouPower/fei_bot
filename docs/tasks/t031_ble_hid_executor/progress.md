---
tid: "t031"
slug: "ble_hid_executor"
title: "ESP32-S3 新增 BLE HID 执行端"
status: "done"
branch: "t031_ble_hid_executor"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "d75cf2bd384e185714da44d2aa0f81e930c8bcc8"
spec_source_sha: "d75cf2bd384e185714da44d2aa0f81e930c8bcc8"
depends_on: ""
conflicts_with: ""
note: "来源 p030"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-02T19:47:54+08:00，attempt 1。魅族 20 通过无线 ADB 在线，蓝牙已开启，测试 App 已安装。Mac 的 USB 枚举和 `arduino-cli board list` 均未发现 ESP32-S3 烧录接口。BLE 配对、绝对坐标映射与重连待真机验证，`UNVERIFIED-SPIKE` 保留。
- 已在 `.scratch/ble_abs_probe/` 准备 BLE 绝对指针探针。报告描述符与现有 USB 绝对指针逐字节一致（72 字节），ESP32 core 4.0.0 下用 N16R8 构建配置编译通过，产物位于 `.scratch/ble_abs_probe_bin/`。探针仅通过串口触发报告，`0` 是中心，`1` 至 `4` 是四个近角点。
- 现有 USB 滚轮、固件会话和 Mac 客户端回归共 55 项通过。worktree 的默认 `python3` 解析到系统 3.9.6，显式使用 mise 配置的 Python 3.15.2 后 preflight 仅提示外部契约待验证。
- 恢复入口为主仓 `task.py recovery t031`。需要将 N16R8 原生 USB 数据口接到 Mac，使板子可烧录和接收串口命令。烧录探针后在魅族 20 配对 `AI Fei Abs Probe`，核对中心与四个近角点，再断开并恢复蓝牙连接验证首个报告，回填实验结论后继续。
- 2026-12-02T19:59:27+08:00，attempt 2。确认板子为 ESP32-S3，16 MB flash、8 MB PSRAM。烧录前备份并校验了覆盖写入范围的原始内容，位于主仓 `.scratch/t031_board_backup/probe_range_original.bin`。探针已烧录并逐段校验，魅族 20 的可用设备列表显示 `AI Fei Abs Probe`。当前 USB 连接经过板上 USB 转 UART，探针已另行构建 UART 控制版本，待更新应用后采样。
- 2026-12-02T20:03:42+08:00，魅族 20 成功配对 BLE 鼠标探针，测试 App 输入检测页在前台。发送中心与四个近角点，Android 内核输入节点收到 `ABS_X` / `ABS_Y`，范围 `0..32767`、坐标值与探针发送值相同。Flyme 只将此设备映射为 `ROTARY_ENCODER`，应用层未收到指针事件，当前鼠标描述符无法驱动绝对定位。继续验证采用直接触屏报告能否保留指定位置点击能力。
- 2026-12-02T20:09:51+08:00，单触点触屏描述符被识别为 `MOUSE`，触控映射为 `POINTER`，测试区域没有收到指定位置的触屏事件。声明触点 ID 的探针被识别为 `TOUCHSCREEN`，触控映射为 `DIRECT`。测试 App 在 5 个预定位置均记录 `DOWN` / `UP`，各轴误差均小于 1 像素；板子重启后无需重新配对，恢复连接后的首个中心点按同样通过。两次构建均已实机烧录并校验。
- 探针验证范围为配对、指定位置点按和板子重启恢复。正式固件实现及长按、滑动、滚动、键盘、手机端蓝牙开关恢复等交付验收待执行。是否接受无鼠标光标的直接触屏交互需要产品确认。
- 2026-12-02T20:26:05+08:00，attempt 3。用户确认交付普通蓝牙鼠标和键盘，BLE 使用相对光标移动，绝对跳转和直接触屏只保留实验记录。复用 ESP32 core 4.0.0 的 BLE HID 与 TinyUSB 报告描述；ESP32 的 Wi-Fi 指令通道传输和鉴权不变。扩展并校验了原始固件备份，后段位于主仓 `.scratch/t031_board_backup/ble_firmware_tail_original.bin`。
- 2026-12-02T20:47:34+08:00，魅族 20 识别 `AI Fei Bluetooth HID` 的键盘和鼠标。移动后截图显示鼠标光标；测试 App 记录来自该设备的 `MOUSE` 点按及按键拖动，滚轮令列表首项从 01 变为 05。BLE Android Back 返回测试 App 首页，Home 打开 Flyme 桌面。手机关闭蓝牙后输入明确失败，重新开启后恢复鼠标命令，无需再配对。板子由 Mac 供电，手机与板子无电缆。
- 键盘快输入时，Sogou 输入法下测试 App 曾漏字或重排，原始按键事件顺序正确。按字符拉开发送间隔后 `Ctrl+A` 和 `Fei 42!` 成功。增加固件字间隔，待对最终构建复测整条 `type` 命令和重连。
- 2026-12-02T20:49:04+08:00，最终 BLE 构建烧录并校验。板子重启后无需人工配对即可通过 Wi-Fi 查询到 BLE 就绪。`Ctrl+A` 后整条 `type` 命令分别在表单中输入 `Fei 42!`、`A1b2C3!?`、`AI Fei Bluetooth 2026`，三次文本逐字匹配。旧 Mac 会话按住按钮，认证后的新会话接管并点击，测试 App 依次记录 `DOWN, UP, DOWN, UP`。绝对点击返回 `err unknown command`。
- 2026-12-02T21:19:00+08:00，新会话（`owner_id`: `2bfea1551b994d7899686b2df77fec98`）确认原会话停止并完成接管与 preflight。核对 Round 1 修复改动后，将最新 BLE 固件（已补齐 NVS 单主绑定/超时清理与逐通道中性释放）烧录到 ESP32-S3 并二次重启验证：板子从 NVS 加载绑定设备后自动回连魅族 20（`mode: rel`、`ble: ok`），`tap 500 500` 返回 `err unknown command`。在魅族 20 实测蓝牙关闭拒收输入、重开蓝牙自动回连、会话接管释放（`DOWN, UP, DOWN, UP`）、`inputPad` 按住拖动（`DOWN -> MOVE -> UP`）、高级列表滚轮翻页（`条目 01` 至 `条目 06`）、表单页 `Ctrl+A` 与连续输入（`Fei 42!`、`A1b2C3!?`）以及 `back` / `homescreen` 切换均通过。随后全量通过 `test_cmd`（Python 语法、352 项单测含生产 `ble_hid.h` 会话探针、Android JVM 单测与 Debug 构建/lint、模板契约 393 通过 / 1 跳过）、三种模式固件编译与 `blackbox_verify`（`test_testapp.py` 11/11 通过）。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T20:53:16+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t031_code_f001|important|已修|用 NVS 持久化首台绑定手机地址，握手未授权连接 10 秒超时断开，交付输入与认证前校验加密及绑定身份|src/firmware/hid_bridge/ble_hid.h:15-45,82-89,142-149|
|t031_code_f002|important|已修|各报告通道分别执行 `neutralize()` 避免短路阻断，全部必需通道完成中性释放后再重设 `armedEpoch_`，`reset` 未完成释放返回待同步错误|src/firmware/hid_bridge/ble_hid.h:96-110,157-159;src/firmware/hid_bridge/hid_bridge.ino:401-407|
|t031_code_f003|minor|已修|移除已过时的“尚未烧录 N16R8”描述，保留 FQBN 与首启串口核对指引|src/firmware/hid_bridge/README.md:25|
|t031_test_f001|important|已修|删除测试替身 `ble_hid.h`，改为编译生产 `src/firmware/hid_bridge/ble_hid.h` 并用 `BLE.h` 桩覆盖部分取消订阅、单路发送失败、非主设备拒绝与握手超时|tests/unit/test_hid_session_firmware.py:22-26;tests/unit/hid_session/BLE.h:1-130;tests/unit/hid_session/session_cases.cpp:129-195|

### Round 2 (2026-12-02T21:26:45+08:00)

Round 2 零 finding

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足，Round 2 独立 review 双 PASS
- 测试：Python 语法、352 项单测（含 USB 双模式与生产 `ble_hid.h` BLE 会话探针共 30 项）、Android JVM 单测与 Debug 构建/lint、模板契约 393 通过 / 1 跳过。ESP32 core 4.0.0 三种固件均编译通过（USB 绝对、USB 相对、BLE 相对）。
- 黑盒：魅族 20 确定性黑盒回归 `test_testapp.py` 11/11 通过；最新 BLE 固件烧录后在魅族 20 实测 NVS 绑定重启自动回连、蓝牙开关恢复、光标拖动、列表滚轮、`Ctrl+A` 与连续输入、Home / Back、会话接管释放及绝对点击拒绝均通过。
- review：code（2026-12-02T21:26:45+08:00）与 test（2026-12-02T21:22:47+08:00）双路 Round 2 均 PASS，Round 1 的 4 条 finding 已全部验证修复，Round 2 零新 finding，5 条 AC 均为 TICK-VALID。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- ESP32 可作为普通蓝牙鼠标及键盘。手机首次配对后可恢复连接。现有 USB 固件仍提供两种坐标模式。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec；已更新架构、测试与固件指南，P030 已转办至本 task。
