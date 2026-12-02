# Task review t032（reviewer_focus: 代码）

- task：`t032_rel_mouse_auto_move`
- spec：`docs/tasks/t032_rel_mouse_auto_move/task.md`
- diff_anchor：`ae6e8a3fe4494763f8884de770d8b8cdf85009dd`
- target：`git diff ae6e8a3fe4494763f8884de770d8b8cdf85009dd`
- round：1
- reviewed_at：2026-12-02T22:14:21+08:00

reviewed_scope: c4240616c43826fd

## Findings

### t032_code_f001 - CLI `main` 手势分支嵌套导致圈复杂度升高

- 严重度：minor
- 锚点：圈复杂度标准（`CC >= 15` 且本 task 增加分支/嵌套）
- 位置：`scripts/hid_client.py:398-454`（`main`）
- 问题：`main` 原为单层子命令分发，本 task 在 `elif args.command in ("tap", "swipe", "hold"):` 内新增 `abs` / `rel` / 未知模式与手势三分支嵌套（近似 McCabe 复杂度约 25），超出 15 阈值，降低 CLI 入口可读性与可测性。
- 建议：将 `tap`/`swipe`/`hold` 的模式判断与分发抽取为独立辅助函数（如 `_dispatch_gesture(bridge, args)`）。

### t032_code_f002 - `hold`/`swipe` 发送 `press` 失败时未重置 `_cursor_counts`

- 严重度：minor
- 锚点：行为缺陷（`RelativePointer` 复用时游标状态不一致）
- 位置：`scripts/hid_client.py:313-346`（`RelativePointer.hold`、`RelativePointer.swipe`）
- 问题：`tap` 将 `self.bridge.send("click")` 置于 `try...except (BridgeError, OSError)` 内并在异常时重置 `self._cursor_counts = None`；而 `hold`（319 行）与 `swipe`（336 行）将 `self.bridge.send("press")` 放在 `try` 之外。若 `press` 返回 `BridgeError` 或断连超时后调用方捕获异常并复用同一 `RelativePointer` 实例，`_cursor_counts` 仍保留旧坐标而跳过重新 `home()`；且 `press` 若在发出字节后读回执超时，未尝试清理按住状态。
- 建议：将 `press` 纳入 `try` 块或单独捕获 `(BridgeError, OSError)`，失败时重置 `self._cursor_counts = None`（并在可能发出按住指令时触发 `_cleanup_held_on_error`）。

### t032_code_f003 - `_calibrate` 零步长提前 `return` 可能绕过自定义严格容差校验

- 严重度：minor
- 锚点：边界条件（自定义 `tolerance_px` 较小时提前返回）
- 位置：`scripts/hid_client.py:277-278`（`RelativePointer._calibrate`）
- 问题：当 `round(err_x / self.gain) == 0 and round(err_y / self.gain) == 0` 时直接 `return`。默认 `tolerance_px=6.0` 下该分支误差 `<= 1.45 px` 不触发问题，但若调用方传入更小 `tolerance_px`（如 `< 1.4 px`），会跳过第 280-284 行的最终超限判断而静默成功。
- 建议：将第 278 行的 `return` 改为 `break`，统一落入循环后的 `err > self.tolerance_px` 校验。

### t032_code_f004 - CLI `main` 未校验 `bridge.status()` 返回对象类型

- 严重度：minor
- 锚点：错误处理一致性
- 位置：`scripts/hid_client.py:422`（`main`）
- 问题：`tests/e2e/e2e_agent.py:388` 已检查 `isinstance(status, dict)`，而 `scripts/hid_client.py:422` 直接执行 `bridge.status().get("mode")`。若对端异常返回非字典 JSON（如 `null` 或数组），将抛出 `AttributeError` 越过第 453 行的 `except (BridgeError, OSError, ValueError)`。
- 建议：先取 `status = bridge.status()` 并校验 `isinstance(status, dict)` 后再读取 `status.get("mode")`。

## 结论

- 本轮新发现：4 条（critical 0，important 0，minor 4）
- 未进表的提示：
    - 文件规模：`scripts/hid_client.py` 458 行（相对基准 258 行净增 200 行，超过 400 行建议拆分阈值、未达 800 行）；`tests/e2e/e2e_agent.py` 752 行（净增 10 行，超过 600 行、未达 1200 行）。
    - 既有高复杂度函数（本 task 未新增其分支）：`tests/e2e/e2e_agent.py:87` `parse_ui_elements`（CC≈23）、`tests/e2e/e2e_agent.py:608` `execute_goal`（CC≈16）、`tests/e2e/e2e_agent.py:336` `start_sharing`（CC≈13）、`scripts/hid_client.py:125` `HidBridge.send`（CC≈12）。
    - 7 视角扫描确认：已逐项核对安全（CLI/环境变量数值边界与协议行长度限制）、正确性（线性步长 `4`/`2` 与分块 `600`/`300` 满足固件 `±656` 与 1500 ms 预算）、契约·Breaking（兼容 `abs`、拒绝未知/缺失 `mode`）、性能·资源（无多余阻塞与泄漏）、架构·可维护性、健壮性·可观测（按住中断清理 `release`）及文档·规格（`README.md`、`src/firmware/hid_bridge/README.md`、`docs/blueprint/architecture.md` 同步一致）。
- 总体判断：无未解决 critical / important 问题，相对鼠标自动移动、手势换算、边界钳位、断连/超限保护与 `abs`/未知模式兼容均已真实实现，代码侧可通过。
- 系统性 follow-up：固件 BLE 模式下 `home` 快速连发溢出已在 `docs/pending/p031_ble_home_notify_overflow.md` 登记，本 task 通过两次 `move -656 -656 40` 规避；无其他未登记系统性缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `scripts/hid_client.py:186-311,430-438`、`tests/e2e/e2e_agent.py:383-416` 与 `scripts/agent_runtime_action.py:75-81` 确认 `rel` 模式下 `tap` 与 `input_text` 前置聚焦点击均通过 `RelativePointer` 归零/增量移动后再点击，且 `python3 -m py_compile` 与 `pytest tests/unit -q`（361 passed）通过。
- AC-002：TICK-VALID，re_verified。核查 `scripts/hid_client.py:218-227,313-346` 与 `tests/e2e/e2e_agent.py:418-428` 确认 `long_press`/`hold` 与 `swipe` 均对起点/终点执行 `[0, 1000]` 钳位并先移动至起点再按住/滑至终点释放，且 `pytest tests/unit -q`（361 passed）通过。
- AC-003：TICK-VALID，trust_prior。依赖 `docs/tasks/t032_rel_mouse_auto_move/progress.md` 记录的魅族 20 + 独立供电 ESP32-S3 BLE 固件真机实测（`hid_client.py` `tap`/`type`/`swipe`/`hold` 与 `AgentRuntime` 4 步完成表单点击聚焦与输入 `Fei99`），代码评审阶段离线无法重现真机硬件闭环。
- AC-004：TICK-VALID，re_verified。核查 `scripts/hid_client.py:125-152,267-284,298-346` 确认蓝牙不可用、断连与校准超限（有界重试 `max_corrections`）均抛出 `BridgeError`/`OSError` 中断后续手势，并在 `hold`/`swipe` 按住状态异常时调用 `_cleanup_held_on_error` 尝试发送 `release` 并重置 `_cursor_counts`，且 `pytest tests/unit -q`（361 passed）通过。
- AC-005：TICK-VALID，re_verified。核查 `scripts/hid_client.py:422-440` 与 `tests/e2e/e2e_agent.py:383-428` 确认 `status.mode=abs` 仍直接调用 `HidBridge.tap`/`hold`/`swipe`，未知或缺失 `mode` 拒绝执行并报错，且 `pytest tests/unit -q`（361 passed）通过。

coverage = 4 / 5

verdict: PASS

## Round 2 (2026-12-02T22:25:15+08:00)

- round：2
- reviewed_at：2026-12-02T22:25:15+08:00

reviewed_scope: 69dd3dbeec9ed680

### Findings

无本轮新增 finding。

### 结论

- 前轮 finding 复核：
    - `t032_code_f001`（已消除）：`scripts/hid_client.py:400-449` 已将无参命令表 `_SIMPLE_CLI_COMMANDS`、手势分发 `_dispatch_gesture`（CC≈6）与子命令分发 `_run_cli_command`（CC≈9）从 `main`（CC≈2）拆出，不再触发圈复杂度 ≥ 15 阈值。
    - `t032_code_f002`（已消除）：`scripts/hid_client.py:313-348` 已将 `self.bridge.send("press")` 纳入 `hold`/`swipe` 的 `try` 块并以 `pressed` 区分按住前后失败：未按下即失败时重置 `_cursor_counts = None` 且不误发 `release`，已按下后异常则走 `_cleanup_held_on_error` 尝试发送 `release` 并清零游标状态。
    - `t032_code_f003`（已消除）：`scripts/hid_client.py:277-284` 已将零步长分支由 `return` 改为 `break`，统一落入循环后的 `err > self.tolerance_px` 校验并在超限时清零 `_cursor_counts` 且抛 `BridgeError`。
    - `t032_code_f004`（已消除）：`scripts/hid_client.py:406-414` 在 `_dispatch_gesture` 中先校验 `isinstance(status, dict)` 再读取 `status.get("mode")`，非字典返回不再触发 `AttributeError` 而是统一抛出 `BridgeError`。
- 本轮新发现：0 条
- 未进表的提示：
    - 文件规模：`scripts/hid_client.py` 453 行（相对基准 258 行净增 195 行，超过 400 行建议拆分阈值、未达 800 行）；`tests/e2e/e2e_agent.py` 752 行（净增 10 行，超过 600 行、未达 1200 行）。
    - 既有高复杂度函数（本 task 未新增其分支）：`tests/e2e/e2e_agent.py:87` `parse_ui_elements`（CC≈23）、`tests/e2e/e2e_agent.py:608` `execute_goal`（CC≈16）、`tests/e2e/e2e_agent.py:336` `start_sharing`（CC≈13）、`scripts/hid_client.py:125` `HidBridge.send`（CC≈12）。
    - 7 视角复扫确认：新增/修改的 `_dispatch_gesture`、`_run_cli_command`、`RelativePointer._calibrate`/`hold`/`swipe` 在输入校验、异常清理、协议边界（`MAX_REQUEST_BYTES=512`、分块步长与 1500 ms 预算）及文档一致性（`README.md`、`src/firmware/hid_bridge/README.md`、`docs/blueprint/architecture.md`）上均未发现新问题。
- 总体判断：Round 1 提出的 4 条 minor finding 均已按 diff 真实修复，未引入新缺陷，全部 AC 支撑成立，代码侧通过。
- 系统性 follow-up：固件 BLE 模式下 `home` 快速连发溢出已在 `docs/pending/p031_ble_home_notify_overflow.md` 登记；无其他未登记系统性缺口。

#### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `scripts/hid_client.py:186-311,405-419,427-428`、`tests/e2e/e2e_agent.py:383-416` 与 `scripts/agent_runtime_action.py:75-81` 确认 `rel` 模式下 `tap` 与 `input_text` 前置聚焦点击均通过 `RelativePointer` 归零/增量移动后再点击，且 `python3 -m py_compile` 与 `pytest tests/unit -q`（362 passed）通过。
- AC-002：TICK-VALID，re_verified。核查 `scripts/hid_client.py:218-227,313-348` 与 `tests/e2e/e2e_agent.py:418-428` 确认 `long_press`/`hold` 与 `swipe` 均对起点/终点执行 `[0, 1000]` 钳位并先移动至起点再按住/滑至终点释放，且 `pytest tests/unit -q`（362 passed）通过。
- AC-003：TICK-VALID，trust_prior。依赖 `docs/tasks/t032_rel_mouse_auto_move/progress.md` 记录的魅族 20 + 独立供电 ESP32-S3 BLE 固件真机实测（`hid_client.py` `tap`/`type`/`swipe`/`hold` 与 `AgentRuntime` 4 步完成表单点击聚焦与输入 `Fei99`），代码评审阶段离线无法重现真机硬件闭环。
- AC-004：TICK-VALID，re_verified。核查 `scripts/hid_client.py:125-152,267-284,298-348` 确认蓝牙不可用、断连与校准超限（含亚步长退出后容差校验）均抛出 `BridgeError`/`OSError` 中断后续手势，并在 `hold`/`swipe` 按住后异常时调用 `_cleanup_held_on_error` 尝试发送 `release` 且失败均重置 `_cursor_counts`，且 `pytest tests/unit -q`（362 passed）通过。
- AC-005：TICK-VALID，re_verified。核查 `scripts/hid_client.py:405-419,427-428` 与 `tests/e2e/e2e_agent.py:383-428` 确认 `status.mode=abs` 仍直接调用 `HidBridge.tap`/`hold`/`swipe`，未知、缺失或非字典 `status` 均拒绝执行并报错，且 `pytest tests/unit -q`（362 passed）通过。

coverage = 4 / 5

verdict: PASS
