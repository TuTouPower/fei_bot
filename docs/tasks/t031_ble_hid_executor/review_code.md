# Task review t031（reviewer_focus: 代码）

- task：`t031_ble_hid_executor`
- spec：`docs/tasks/t031_ble_hid_executor/task.md`
- diff_anchor：`d75cf2bd384e185714da44d2aa0f81e930c8bcc8`
- target：`git diff d75cf2bd384e185714da44d2aa0f81e930c8bcc8`
- round：1
- reviewed_at：2026-12-02T20:52:39+08:00

reviewed_scope: fb72adbec59f5b5b

## Findings

### t031_code_f001 - BLE 链路未绑定到获准接收输入的手机

- 严重度：important
- 锚点：行为缺陷。Mac 已通过鉴权的鼠标及键盘报告可能投递给非预期手机，未配对完成的连接也能妨碍已配对手机重连。
- 位置：`src/firmware/hid_bridge/ble_hid.h:15`、`src/firmware/hid_bridge/ble_hid.h:20`、`src/firmware/hid_bridge/ble_hid.h:28`、`src/firmware/hid_bridge/ble_hid.h:85`、`src/firmware/hid_bridge/ble_hid.h:109`
- 问题：`setAuthenticationMode(true, false, true)` 使用带绑定的 Just Works。`onConnect` 在加密与确认绑定身份前就把唯一的 `peer_` 分配给首个连接。该连接若一直未完成配对，固件没有清理期限，已绑定手机无法恢复。若另一设备完成加密并订阅全部报告，`linkReady` 立即认可其输入接收权限，已有 Mac TCP 会话无需确认目标变化即可恢复投递键盘内容。
- 建议：分开临时配对连接与可接收输入的已授权绑定。给未完成配对的连接设置期限，并在输入投递前校验当前对端是获准的手机。新手机登记或更换应有明确授权入口。

### t031_code_f002 - 一路报告失效可阻断其他仍可用通道的释放

- 严重度：important
- 锚点：AC-004 / Wi-Fi 或 TCP 断开时应清除已按住状态。
- 位置：`src/firmware/hid_bridge/ble_hid.h:68`、`src/firmware/hid_bridge/ble_hid.h:72`、`src/firmware/hid_bridge/ble_hid.h:74`、`src/firmware/hid_bridge/hid_bridge.ino:139`、`src/firmware/hid_bridge/hid_bridge.ino:397`
- 问题：`release()` 在发送前需要 `linkReady()` 中三个订阅全部有效。鼠标按住后，若同一加密连接只取消 Consumer 订阅，鼠标通道仍可发送，但 Wi-Fi / TCP 断开触发的释放会提前返回，`mouse.clear()` 只清板端状态，手机仍保留按住状态。三个 `notify` 用 `||` 相连，前一路发送失败也会阻断后两路的释放尝试。`reset` 在这一状态仍返回 `ok`，调用方无法判断远端释放尚未完成。
- 建议：分别尝试向当前仍可用的各报告通道发送中性值，并记录发送结果。全部必需通道完成中性对齐后再开放新输入。`reset` 如约定包含远端释放，应区分已完成与待同步。

### t031_code_f003 - 固件指南仍称 N16R8 尚未烧录

- 严重度：minor
- 锚点：文档与交付验证一致性。
- 位置：`src/firmware/hid_bridge/README.md:25`
- 问题：指南新增了蓝牙固件和真机接线说明，仍把当前固件描述为尚未烧录 N16R8。BLE 固件已烧录并使用目标手机测试，该句无法准确区分默认 USB 构建和已实测的 BLE 构建。
- 建议：去掉无时效保障的尚未烧录声明，保留首次启动核对 FQBN 和日志的指引。

## 结论

- 本轮新发现：3 条。
- 未进表的提示：`src/firmware/hid_bridge/hid_bridge.ino` 为 609 行，`runInputCommand` 仍是高复杂度命令分发。未观察到 USB 预处理分支改变现有鉴权、命令执行或状态字段语义。已核对安全、正确性、公开契约、性能与资源、可维护性、健壮性及文档七个视角。用户已确认普通鼠标键盘，当前相对模式与获准范围一致。
- 总体判断：真机证据支持普通键鼠成功路径，BLE 输入接收端约束和部分通道失效时的释放仍阻断交付。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。成功路径有配对快照，`onConnect` 仍在加密前占用唯一连接，现有状态机无法保障已绑定手机在未完成配对连接占用时恢复。
- AC-002：TICK-VALID，trust_prior。依赖真机截图、鼠标事件 JSONL、共享会话中的滚轮列表变化、表单逐字比对及 Home / Back 前台切换记录。本轮未操作手机或板子。
- AC-003：TICK-VALID，re_verified。BLE 构建静态限定相对模式，手势分支只编入绝对构建，现有 Mac 测试 `test_hid_gestures_relative_mode_fails_before_any_gesture` 覆盖启动拒绝。
- AC-004：TICK-VOID，re_verified。检查 `release()` 的全订阅门槛和短路后确认，单路失效时仍可用的鼠标/键盘报告可能得不到中性释放。
- AC-005：TICK-VALID，re_verified。逐项对照 USB 预处理分支、TCP 鉴权及状态实现，核对既有 USB 绝对和相对探针仍覆盖断开、挂起、鉴权和交接，未见现有协议不兼容。

coverage = 4 / 5

verdict: FAIL

## Round 2 (2026-12-02T21:26:45+08:00)

- round：2
- reviewed_at：2026-12-02T21:26:45+08:00

reviewed_scope: ff92004b58617ffb

### Findings

无新发现。

### 结论

- 前轮 finding 复核：
    - `t031_code_f001`（important）：已消除。`src/firmware/hid_bridge/ble_hid.h:15-45,82-89,142-149` 改为用 `Preferences` 持久化首台已完成绑定与加密手机的 `idAddress`（`owner_`），仅在 `onIdentity` 校验加密、绑定并匹配 `owner_` 后才授予 `authorized_`；`service()` 对未授权握手的连接在 10 秒后调用 `server_.disconnect(handle)` 回收独占槽位，`encryptedOwner()` 与 `send()` / `release()` 均校验 `authorized_.load() == handle` 及 `isEncrypted()`。另核对 ESP32 core 4.0.0（ESP32-S3 使用 NimBLE 后端）源码：`BLESecurity::onSecurityRequest` 仅在 Bluedroid 分支触发、NimBLE 不回调，但因 `onIdentity` 在 `BLE_GAP_EVENT_ENC_CHANGE` / `BLE_GAP_EVENT_IDENTITY_RESOLVED` 后仍通过 `matchesOwner()` 拦截未绑定或非主设备并立即断开且不置位 `authorized_`，未授权设备无法占用槽位或接收 HID 报告。
    - `t031_code_f002`（important）：已消除。`src/firmware/hid_bridge/ble_hid.h:96-110,157-159` 与 `src/firmware/hid_bridge/hid_bridge.ino:100-103,142-154,401-407,422-426` 改为逐一执行 `neutralize(Mouse/Keyboard/Consumer, ...)`（不再短路），任意通道未订阅或发送失败时保持 `armedEpoch_ = 0` 且不放行 `hidReady()`，同时向其余仍可用通道发出中性释放；`releasePending` 由 `flushSessionRelease()` 每 20 ms 复试直至三路全部中性对齐后才重设 `armedEpoch_` 恢复输入，`reset` 在 `releasePending` 为真时返回 `err phone ble release pending`。
    - `t031_code_f003`（minor）：已消除。`src/firmware/hid_bridge/README.md:25` 已删除“尚未烧录 N16R8”的过时表述，保留 FQBN 与首次启动串口输出核对说明，并在第 31 行补充了首台绑定持久化与未完成配对超时行为说明。
- 本轮新发现：0 条。
- 未进表的提示：`src/firmware/hid_bridge/hid_bridge.ino` 为 621 行（未达 800 行 blocking 阈值；本轮净增仅 `releasePending` 与 BLE 状态/释放收口逻辑）；`runInputCommand` 含条件分发分支且复杂度高于 15，但本轮仅由原 `runCommand` 拆出非输入前缀，未新增嵌套语义；`src/firmware/hid_bridge/ble_hid.h` 为 234 行、`src/firmware/build.sh` 为 26 行，均未超阈值。已按安全、正确性、契约·Breaking、性能·资源、架构·可维护性、健壮性·可观测、文档·规格 7 个视角复扫 `git diff d75cf2bd384e185714da44d2aa0f81e930c8bcc8` 全量改动，未见新问题。
- 总体判断：Round 1 全部 finding 已真实修复，`USE_BLE_HID=1 ./src/firmware/build.sh` 编译及主机侧双模式/BLE 会话单测均通过，无未解决阻断项。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，trust_prior。依赖 `progress.md` 记载的最新 BLE 固件烧录后魅族 20 二次重启 NVS 自动回连、蓝牙开关恢复与非主设备拒绝实测结果；代码侧独立核实 `src/firmware/hid_bridge/ble_hid.h:15-53,82-89,142-149` 及 `ble_owner_and_timeout` 探针。
- AC-002：TICK-VALID，trust_prior。依赖 `progress.md` 记载的最新固件魅族 20 真机实测（光标移动、点击、`inputPad` 按住拖动、列表滚轮翻页、`Ctrl+A` 与连续 `type`、Home / Back 切换）；代码侧独立核实 `src/firmware/hid_bridge/ble_hid.h:55-73,162-234` 与 `src/firmware/hid_bridge/hid_bridge.ino:247-394`。
- AC-003：TICK-VALID，re_verified。核实 `src/firmware/hid_bridge/hid_bridge.ino:237,268-312,391-392` 与 `src/firmware/build.sh:18-21` 在 BLE 构建返回 `mode: rel` 并拒绝 `abs`/`tap`/`hold`/`swipe`，且重跑 `pytest tests/unit/test_e2e_agent.py -k relative_mode -q`（1 passed）与 `USE_BLE_HID=1 ./src/firmware/build.sh` 编译通过。
- AC-004：TICK-VALID，re_verified。核实 `src/firmware/hid_bridge/ble_hid.h:91-159` 与 `src/firmware/hid_bridge/hid_bridge.ino:100-154,396-451,579-603` 逐通道中性释放及 `releasePending` 门槛，且重跑 `pytest tests/unit/test_hid_session_firmware.py tests/unit/test_hid_client.py -q`（58 passed）通过。
- AC-005：TICK-VALID，re_verified。核实 `src/firmware/hid_bridge/hid_bridge.ino` `#if USE_BLE_HID` 隔离未改变 USB 鉴权与双模式协议语义，且重跑 `pytest tests/unit/test_hid_session_firmware.py tests/unit/test_hid_client.py tests/unit/test_firmware_protocol.py tests/unit/test_firmware_relative_move.py tests/unit/test_firmware_scroll.py tests/unit/test_firmware_sketch.py tests/unit/test_firmware_swipe.py tests/unit/test_docs_consistency.py -q`（58 + 125 passed）通过。

建议合并前人工抽查 trust_prior 项

coverage = 3 / 5

verdict: PASS
