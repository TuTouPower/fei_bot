# Task review t047（reviewer_focus: 代码）

- task：`t047_unified_hid_contract`
- spec：`docs/tasks/t047_unified_hid_contract/task.md`
- diff_anchor：`07dc72e11e9aa179f01c239b7088dbe18283117c`
- target：`git diff 07dc72e11e9aa179f01c239b7088dbe18283117c`
- round：1
- reviewed_at：2026-12-03T15:46:36+08:00

reviewed_scope: a82fc41bcdc48561

## Findings

### t047_code_f001 - 固件 `activePath()` 移除 `usbReady()` 远程唤醒后导致 USB 挂起死锁

- 严重度：important
- 锚点：行为缺陷（USB 有线连接挂起后无法再唤醒，命令永久失效或偏离有线优先）及 AC-003 路径切换语义
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:123-139`
- 问题：本次改动将 `activePath()` 从调用 `usbReady()` 改为只检查 `tud_mounted() && !tud_suspended()`，而 `hidReady()` 仅在 `lastActivePath == aifei::ActivePath::kUsbAbs` 时才会调用 `usbReady()` 触发 `tud_remote_wakeup()`。当手机已插入 USB 但总线进入挂起态（`tud_mounted() == true && tud_suspended() == true`）时，`loop()` 或命令入口执行 `refreshActivePath()` 会立刻把 `lastActivePath` 切换为 `kBleAbs`/`kBleRel`；此后只要 USB 仍处于挂起态，`lastActivePath` 就永远回不到 `kUsbAbs`，导致 `usbReady()` 变为不可达路径。随后到来的任意指令（如 `status`、`in_mode usb_abs tap ...`、`homescreen`）无法远程唤醒 USB：纯有线场景持续返回 `err hid unavailable` 或 `err pointer path changed`，USB+BLE 共存场景则破坏有线优先不变量而静默切走 BLE。
- 建议：保留 `loop()` 轮询与 `flushSessionRelease()` 的非阻塞检查以避免空转阻塞和多余唤醒；但在命令入口（`runCommand()`、`runGattCommand()`）调用 `refreshActivePath()` 之前，若 `tud_mounted() && tud_suspended() && !usbReleasePending`，先显式调用 `usbReady()` 尝试远程唤醒，再刷新活跃路径。

### t047_code_f002 - `releaseAll()` 在 USB 端点忙或挂起分支跳过了 BLE 软件按键与触控状态清零

- 严重度：important
- 锚点：行为缺陷（热插拔/急停释放后 BLE 内存按键或触控按下状态残留，导致后续移动/定位触发幽灵按压）及 AC-003 安全释放边界
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:187-199`, `src/firmware/hid_bridge/hid_bridge.ino:463-474`, `src/firmware/hid_bridge/dual_hid.h:64-68`
- 问题：`releaseAll()` 在 `if (tud_mounted() && !tud_hid_n_ready(0))` 成立时仅置 `usbReleasePending = true`，直接跳过了 `else` 分支中的 `mouse.clear()` 和 `consumer.release()`；而 `DualMouse::clear()` 内同时承担了清零 BLE 软件状态（`ble_.clear()` 清 `BleMouse::buttons_`，`bleTouch_.clear()` 清 `BleTouch::pressed_`）。结果当 BLE 正处于按住状态、同时 USB 已挂载但端点暂忙或挂起时触发 `releaseAll()`（例如路径切换、`reset` 或手势中断），虽然 `bleHid.release()` 发出了中性报告，但 `BleMouse::buttons_` 仍保持 `MOUSE_LEFT`、`BleTouch::pressed_` 仍保持 `true`。后续执行 `BleMouse::move()` 会自动重新携带 `MOUSE_LEFT` 产生拖曳误触，`BleTouch::moveTo()` 会因 `pressed_ == true` 自动发送按下触点；同时后续 `flushSessionRelease()` 恢复 USB 时又会顺带调用 `mouse.clear()` 与 `consumer.release()` 干扰 BLE 通道。
- 建议：在 `DualMouse` 与 `DualConsumer` 中拆出独立的 USB 释放与 BLE 本地清零接口（如 `clearUsb()` / `clearBle()`、`releaseUsb()`）；`releaseAll()` 始终无条件先执行 BLE 本地状态清零，仅把 USB 侧释放延迟到 `usbReleasePending` 与 `flushSessionRelease()`。

### t047_code_f003 - Android 与 Mac 状态解析器对 `keyboard` / `ble_abs` 必填规则仍不统一且与文档矛盾

- 严重度：important
- 锚点：AC-001（固件与客户端共享唯一三路径状态契约，移除旧状态兼容）及文档与实现不一致
- 位置：`src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt:34-49`, `scripts/hid_client.py:33-54`, `docs/blueprint/architecture.md:42`, `src/firmware/hid_bridge/README.md:130`
- 问题：固件 `statusJson()` 固定输出 `mode`、`ble_abs`、`path_guard`、`keyboard` 四项；`docs/blueprint/architecture.md:42` 明确写明 `BleHidClient.statusInfo()` 要求显式布尔 `ble_abs`/`path_guard`/`keyboard`，`src/firmware/hid_bridge/README.md:130` 也声称 Android 与 Mac 均拒绝缺失 `path_guard`/`keyboard` 字段的状态。但实现中 Android `HidProtocol.parseStatus` 第 42 行对缺失 `keyboard` 静默回退为 `false`（`if (json.has("keyboard")) requireBoolean(json, "keyboard") else false`），而 Mac `parse_hid_status` 第 46-51 行对缺失 `ble_abs` 静默回退为 `False`。两客户端对同一固件状态契约仍执行不同的字段校验集合，残留了部分缺失字段兼容回退，且与已更新文档不一致。
- 建议：将 Android `HidProtocol.parseStatus` 与 Mac `parse_hid_status` 统一为强制校验全部 4 个字段（`mode` 为 `usb_abs`/`ble_abs`/`ble_rel`，`ble_abs`/`path_guard`/`keyboard` 均为显式布尔值），缺任一字段或类型不符均拒绝，并同步更新对应单测夹具。

### t047_code_f004 - `AndroidBleAbsProbe` 对复合 BLE HID 单板双子节点及 Android SHA-1 `descriptor` 存在误拒缺陷

- 严重度：important
- 锚点：AC-002（手机仅使用当前已连接外设的触控能力）及行为缺陷（单块合法外设在 `identity.name` 为空或双子节点共享同名/同 MAC 时误判不支持并持久化降级）
- 位置：`src/app/src/main/java/com/aifei/agent/executor/ble_pointer_preference.kt:114-146`
- 问题：依据真机发现 `docs/findings/d003_meizu_ble_mt_touch_and_rel_mouse_coexist.md`，单块合一 BLE 外设在 Android 中会同时枚举为两个外接 `InputDevice`（直驱触控 `AI Fei Bluetooth HID` 与相对鼠标/功能键 `AI Fei Bluetooth HID Consumer Control`）。`AndroidBleAbsProbe.verifyBleAbs` 存在两处根因漏洞：(1) 当 `BluetoothDevice.getName()` 返回 `null`/空时退回 `startsWith("AI Fei")`，单板立即命中上述两个子节点（`candidates.size == 2`），进入 `else` 分支后尝试用 `dev.descriptor.lowercase().contains(normalizedAddress)` 消歧；然而在 Android（AOSP `EventHub`）中 `InputDevice.getDescriptor()` 是 40 位 SHA-1 摘要，不含明文 MAC 地址，必然匹配 0 项而返回 `false`，并被 `PointerExecutor` 持久化缓存为 `UNSUPPORTED`；(2) 即便 `descriptor` 包含设备地址（或内核将同一复合板的两个子节点命名为相同名称并共用同一标识），第 142 行 `if (matchedByAddress.size != 1) return false` 也会把同一块板的鼠标子节点与触控子节点当作「多台冲突设备」拒绝。
- 建议：避免将同一物理复合外设的 `Consumer Control`/鼠标子节点与触控子节点互相判冲突（例如优先按准确触控子节点特征/同一物理标识归组，对命中同一外设的多个子节点检查是否存在 `hasDirectTouchscreen`）；同时修正依赖 `descriptor` 含明文 MAC 的无效假设，明确按真实 Android 输入子系统可验证信号（或安全 fail-closed 规则）处理多外设同名场景。

### t047_code_f005 - `executeRelativeMove` / `executeRelativeFlick` 在路径切换或 GATT `reset` 中断时误报 `"err disconnected"`

- 严重度：minor
- 锚点：行为缺陷（在线急停或热插拔中断相对移动/拖动时返回错误码与同文件其他手势不一致）
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:283-307`
- 问题：`movePacedInternal()` 在控制断连、路径热切换（`activePath() != lastActivePath`）与 GATT 急停（`handleControlDuringGesture()`）三种情况均返回 `MOVE_ABORTED`。`executeRelativeHome()`（第 277 行）与 `tap`/`hold`/`swipe` 均通过 `gestureError()` 区分在线中断（`"err gesture interrupted"`）和真实断连（`"err disconnected"`），而 `executeRelativeMove()`（第 289 行）与 `executeRelativeFlick()`（第 303 行）仍硬编码返回 `"err disconnected"`，在链路保持在线但被急停或热插拔中止时错误语义失真。
- 建议：将两处 `MOVE_ABORTED` 分支的 `"err disconnected"` 替换为 `gestureError()`（真实断连时 `controlConnected()` 为 `false`，仍返回 `"err disconnected"`）。

### t047_code_f006 - `scripts/firmware_flash.py` 的 `preserve-nvs` 刷写前未校验目标 `hid_bridge.ino.partitions.bin` 分区布局

- 严重度：minor
- 锚点：AC-004（可测试的刷写备份与回滚保护条件）边界加固
- 位置：`scripts/firmware_flash.py:197-224`
- 问题：`run_flash(..., mode="preserve-nvs")` 核验了旧板备份镜像在 `0x8000` 的分区表包含 `nvs`（`0x9000/0x5000`），但未在写入前校验待刷写构建目录中的 `hid_bridge.ino.partitions.bin` 自身也满足相同的 `nvs`（`0x9000/0x5000`）与 `model`（`0x9F0000`）布局。若构建产物误用了非定制分区表，`preserve-nvs` 仍会覆盖 `0x8000`，导致板上既有 NVS 分区错位或 `srmodels.bin` 越界覆盖。
- 建议：在 `preserve-nvs` 执行 `esptool` 写盘前调用 `parse_partition_table()` 校验 `build_dir / "hid_bridge.ino.partitions.bin"` 具备有效 MD5、匹配 `nvs`（`0x9000/0x5000`）及 `model`（`0x9F0000`）分区。

## 结论

- 本轮新发现：6 条（important 4 条，minor 2 条）
- 未进表的提示：
    - 文件过大（本 task 仍净增行数且超阈值，按降级规则不进 finding 表）：`scripts/hid_client.py`（494 行，净增 +41）、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`（452 行，净增 +30）、`tests/e2e/e2e_agent.py`（786 行，净增 +13）、`tests/unit/test_e2e_agent.py`（1103 行，净增 +42）、`tests/unit/test_hid_client.py`（800 行，净增 +26）、`src/app/src/test/java/com/aifei/agent/agent/StandaloneRuntimeWiringTest.kt`（688 行，净增 +24）。（`src/firmware/hid_bridge/hid_bridge.ino` 784 行净减 -345，`tests/unit/hid_session/session_cases.cpp` 672 行净减 -1，不命中。）
    - 圈复杂度提示（CC ≥ 10 且 < 15）：`AndroidBleAbsProbe.verifyBleAbs`（约 14）、`PointerExecutor.withMode`（约 11）、`scripts/firmware_flash.py::run_flash`（约 11），建议后续适当拆分辅助函数。
    - 正交体检确认：安全（无注入/凭证泄漏/越权，Wi-Fi TCP 调试仍默认关闭）、性能与资源（无新增循环 IO/连接泄漏）、长期规格兼容（未违反 `docs/specs/standalone_voice_assistant.md` 的 Android 11+ 与禁无障碍手势边界）均已逐项核查。
- 总体判断：存在 4 条未解决的 important 级阻塞缺陷（固件 USB 挂起唤醒死锁、USB 忙/挂起时 `releaseAll()` 漏清 BLE 软件状态、两端状态契约字段必填不统一且与文档矛盾、`AndroidBleAbsProbe` 对复合外设双子节点与 SHA-1 descriptor 误拒），本轮判定 FAIL。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VOID，re_verified。固件已统一为单一纯指针三路径构建并移除全部旧宏、TCP 与 GATT 共享 `parseGuardedCommand` 保护与键盘拒绝，但 Android `HidProtocol.parseStatus` 允许缺 `keyboard`、Mac `parse_hid_status` 允许缺 `ble_abs`，未实现两端唯一必填契约且与文档冲突（见 `t047_code_f003`）。
- AC-002：TICK-VOID，re_verified。结构化 JSON 状态/词表解析、实时 `screenSizeProvider` 与空词表/读取失败显式上报均已落地，但 `AndroidBleAbsProbe.verifyBleAbs` 对单板双子节点复合外设及 Android SHA-1 `descriptor` 存在误拒降级漏洞（见 `t047_code_f004`）。
- AC-003：TICK-VOID，re_verified。主机已统一改用固件 `in_mode ble_rel home` 与路径保护且固件相对归零/移动/拖动共用 `movePacedInternal`，但 `activePath()` 删去 `usbReady()` 唤醒引发 USB 挂起死锁、且 `releaseAll()` 在 USB 忙/挂起分支跳过 BLE 本地按键/触控清零（见 `t047_code_f001`、`t047_code_f002`）。
- AC-004：TICK-VALID，re_verified。已查证 `scripts/firmware_flash.py` 实现全盘 16 MiB 备份校验、`preserve-nvs`/`fresh`（需已校验备份或 `--blank-board`）前置拦截与回滚 `verify-flash` 核验，`README.md`、`src/firmware/hid_bridge/README.md`、`docs/blueprint/testing.md` 与 `docs/blueprint/architecture.md` 均准确描述单一合一镜像与恢复前置条件。

coverage = 4/4

verdict: FAIL

## Round 2 (2026-12-03T16:03:50+08:00)

- task：`t047_unified_hid_contract`
- spec：`docs/tasks/t047_unified_hid_contract/task.md`
- diff_anchor：`07dc72e11e9aa179f01c239b7088dbe18283117c`
- target：`git diff 07dc72e11e9aa179f01c239b7088dbe18283117c`
- round：2
- reviewed_at：2026-12-03T16:03:50+08:00

reviewed_scope: f8995f5a2da64c06

### Findings

无（本轮未发现新的代码实现、规格合规、文档一致性或安全缺陷）。

### 结论

- 前轮 finding 复核：
    - `t047_code_f001`（important）：**已消除**。`src/firmware/hid_bridge/hid_bridge.ino:133-138` 新增 `wakeUsbIfMounted()`，在 `runCommand()`（第 462 行）与 `runGattCommand()`（第 593 行）刷新路径前先对已挂载但挂起的 USB 调用 `usbReady()` 与 `flushSessionRelease()`，再执行 `refreshActivePath()`；同时 `loop()` 轮询保持非阻塞 `activePath()` 检查，既避免空转唤醒又消除 USB 挂起死锁与有线优先偏离。
    - `t047_code_f002`（important）：**已消除**。`src/firmware/hid_bridge/dual_hid.h:63-71,99-101` 将 USB 与 BLE 释放解耦为 `DualMouse::clearUsb()` / `clearBleState()` 与 `DualConsumer::releaseUsb()`；`src/firmware/hid_bridge/hid_bridge.ino:196-209` 的 `releaseAll()` 始终先无条件执行 `mouse.clearBleState()` 再按 USB 端点就绪态决定立即清理或延迟 `usbReleasePending`，且 `flushSessionRelease()`（第 474-485 行）仅补做 USB 侧清理，不再干扰 BLE 软件状态。
    - `t047_code_f003`（important）：**已消除**。`src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt:34-49` 与 `scripts/hid_client.py:33-54` 均已统一为强制校验三路径 `mode`（`usb_abs`/`ble_abs`/`ble_rel`）及显式布尔字段 `ble_abs`、`path_guard`、`keyboard`，缺任一字段或类型错误均拒绝，与固件 `statusJson()`、`docs/blueprint/architecture.md:42,44-45` 及 `src/firmware/hid_bridge/README.md:70,130` 完全一致。
    - `t047_code_f004`（important）：**已消除**。`src/app/src/main/java/com/aifei/agent/executor/ble_pointer_preference.kt:114-142` 的 `AndroidBleAbsProbe.verifyBleAbs()` 先筛选 `!isVirtual && isExternal && hasDirectTouchscreen` 排除同一复合外设的 `Consumer Control`/鼠标子节点，再按外设名称（或前缀兜底）匹配，并改用去重后的 `InputDevice.descriptor`（适配 Android 40 位 SHA-1 摘要而非明文 MAC 假设）校验唯一性，单板双子节点合法通过、多台同名外设保守拒绝。
    - `t047_code_f005`（minor）：**已消除**。`src/firmware/hid_bridge/hid_bridge.ino:297-300,311-314` 的 `executeRelativeMove()` 与 `executeRelativeFlick()` 在 `MOVE_ABORTED` 分支均已统一改为返回 `gestureError()`，在线急停/热切换中断正确返回 `"err gesture interrupted"`，真实断连仍返回 `"err disconnected"`。
    - `t047_code_f006`（minor）：**已消除**。`scripts/firmware_flash.py:97-108,239-247` 在 `preserve-nvs` 写入前新增 `parse_partition_table()` 校验待刷写构建产物 `hid_bridge.ino.partitions.bin` 的 MD5、`nvs`（`0x9000/0x5000`）与 `model`（`0x9F0000`）布局，与 `src/firmware/hid_bridge/partitions.csv` 完全一致。
- 本轮新发现：0 条
- 未进表的提示：
    - 文件过大（本 task 仍净增行数且超阈值，按降级规则不进 finding 表）：`scripts/hid_client.py`（494 行）、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`（452 行）、`tests/e2e/e2e_agent.py`（786 行）、`tests/unit/test_e2e_agent.py`（1105 行）、`tests/unit/test_hid_client.py`（802 行）、`tests/unit/hid_session/session_cases.cpp`（753 行）、`src/app/src/test/java/com/aifei/agent/agent/StandaloneRuntimeWiringTest.kt`（688 行）。（`src/firmware/hid_bridge/hid_bridge.ino` 796 行相对锚点仍大幅净减，不命中。）
    - 圈复杂度提示（CC ≥ 10 且 < 15）：`PointerExecutor.withMode`（约 11）、`scripts/firmware_flash.py::run_flash`（约 12）；`AndroidBleAbsProbe.verifyBleAbs` 重构后已降至 10 以下。
    - 正交体检确认：安全（无命令/路径注入、无凭据泄漏、Wi-Fi TCP 调试默认关闭且仍强制 `HID_TOKEN` 与 512 字节帧上限）、性能与资源（无新增循环 IO 或句柄泄漏）、架构与长期规格兼容（零旧宏/旧模式残留，完全守住 `docs/specs/standalone_voice_assistant.md` 的 Android 11+ 与禁无障碍手势边界）均已复核通过。
- 总体判断：Round 1 全部 6 条 finding（含 4 条 important 与 2 条 minor）均已在根因层面彻底修复，未引入新的行为缺陷、安全边界问题或文档不一致，4 条 AC 实现层全部成立，本轮判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`src/firmware/build.sh` 与 `src/firmware/hid_bridge/` 已收口为单一纯指针三路径镜像且零旧编译宏残留；`protocol.h:346-379` 与 `hid_bridge.ino:443-472,560-614` 使 BLE GATT 与 `ENABLE_WIFI_DEBUG=1` TCP 共用 `parseGuardedCommand`、`in_mode` 校验与 `type`/`key` 拒绝；Android `hid_protocol.kt:34-49` 与 Mac `scripts/hid_client.py:33-54`、`tests/e2e/e2e_agent.py:389-396` 统一强制校验三路径 `mode` 及 `ble_abs`/`path_guard`/`keyboard` 布尔契约。
- AC-002：TICK-VALID，re_verified。`ble_gatt_transport.kt:265,278` 与 `ble_pointer_preference.kt:114-142` 绑定当前已连接外设身份并按外接直驱触控子节点与去重 SHA-1 `descriptor` 核验触控能力；`standalone_agent_host.kt:378-381,391-420`、`BleHidDebugReceiver.kt:112-115` 与 `pointer_executor.kt:107-115,130-136` 实时读取显示几何并在尺寸/旋转变化时清空相对光标记忆；`hid_protocol.kt:34-73` 使用 `JSONObject` 结构化解析状态与词表，`standalone_agent_host.kt:394-419` 与 `AgentSettingsActivity.kt:151-173` 显式上报空词表与读取失败且不回退内置列表。
- AC-003：TICK-VALID，re_verified。`pointer_executor.kt:106-118,210-213,261-264`、`scripts/hid_client.py:254-274,443-460` 与 `tests/e2e/e2e_agent.py:408-460` 在每次动作前校验 `path_guard=true` 并以 `in_mode` 下发指针与固件 `home` 归零，USB/BLE 模式切换立即清空相对状态；`hid_bridge.ino:133-138,172-218,281-317,460-485` 与 `dual_hid.h:63-71,99-101` 使相对归零/移动/拖动共用 `movePacedInternal`，并保证 USB 挂起唤醒、路径切换及 USB 忙时的独立安全释放。
- AC-004：TICK-VALID，re_verified。`scripts/firmware_flash.py:43-319` 实现 16 MiB 全盘备份与 SHA-256/分区表 MD5 核验、`preserve-nvs` 原板与目标分区表 `nvs`/`model` 双校验、`fresh` 必须提供已校验备份或 `--blank-board` 前置拦截及 `rollback` 全盘回写与 `verify-flash` 校验；`README.md`、`src/firmware/hid_bridge/README.md`、`docs/blueprint/architecture.md` 与 `docs/blueprint/testing.md` 均准确描述单一合一镜像及明确恢复前置条件。

coverage = 4/4

verdict: PASS
