# Task review t026（reviewer_focus: 通用）

- task：`t026_agent_regression_error_summary`
- spec：`docs/tasks/t026_agent_regression_error_summary/task.md`
- diff_anchor：`663d76f581eb7bff805dd2b6f1aacc07c4fe1f35`
- target：`git diff 663d76f581eb7bff805dd2b6f1aacc07c4fe1f35`
- round：1
- reviewed_at：2026-12-02T13:25:19+08:00

reviewed_scope: a2d3e49262c19055

## Findings

### t026_gen_f001 - 汇总路径未断言故障原因的可诊断文案

- 严重度：minor
- 锚点：AC-001「HID、I/O 和 ADB 超时在场景汇总中转成可诊断失败」
- 位置：`tests/unit/test_e2e_regression.py:316`
- 问题：新增测试 `test_run_scenarios_records_common_faults_and_keeps_other_scenarios` 只断言 `assert summary.results[1].blocked_reason`（真值），未断言故障分支确实经 `common_fault_message` 生成带前缀的原因。把 `tests/e2e/run_regression.py:211` 的 `common_fault_message(error)` 改回 `str(error)`，该测试仍全绿（`str(BridgeError(...))` 等均非空），汇总层的诊断映射因此无测试锚定。CLI 侧映射由 `tests/unit/test_e2e_agent.py:458-487` 覆盖，但汇总路径的接线未被验证。
- 建议：在参数化用例中同时传入期望前缀（如 `HID 连接失败` / `I/O 错误` / `命令超时`），断言 `blocked_reason` 以该前缀开头。

### t026_gen_f002 - finally 清理异常可覆盖 E2EAbort，丢失 blocked/stopped 结构化字段

- 严重度：minor
- 锚点：AC-002「blocked 和 stopped 的已有结构化字段保留」
- 位置：`tests/e2e/e2e_agent.py:640-651`
- 问题：`raise E2EAbort(result)`（`e2e_agent.py:634`）之后的 `finally` 中，`adb.stop_sharing()` 只捕获 `E2EError`；`bridge.close()`、`receiver.terminate()` / `receiver.wait(timeout=5)` 抛出的 `OSError` 或 `subprocess.TimeoutExpired` 会替换正在传播的 `E2EAbort`。失败场景：blocked_package 已产生 `RunResult(steps_executed=3)` 后，接收端进程 `wait` 超时 → 得到 `status="error"`、`steps_executed=0`、原因变成「命令超时」，AC-002 承诺的字段保留失效。该路径概率低且为既有清理结构，但本 task 把「字段保留」升级为契约后缺口变得可见。
- 建议：在 `finally` 内对清理异常统一 `except (E2EError, OSError, subprocess.TimeoutExpired)` 并记录到 stderr，或先保存待传播异常再清理，避免清理失败覆盖结构化结果。

### t026_gen_f003 - HID socket 超时被归类为「I/O 错误」，诊断指向错误组件

- 严重度：minor
- 锚点：AC-001「HID … 超时转成可诊断失败」
- 位置：`tests/e2e/e2e_agent.py:68-77`（`common_fault_message`）
- 问题：`HidBridge` 设置 `socket.settimeout(8)`（`scripts/hid_client.py:47,64`），读超时抛 `TimeoutError`（`OSError` 子类），不是 `BridgeError`。`common_fault_message` 先判 `BridgeError`，再判 `OSError`，因此 HID 读写超时被输出为「I/O 错误: timed out」，不含 HID 组件信息，与同层 HID 故障「HID 连接失败: …」不一致，排查时指向错误组件。
- 建议：HID 相关调用点把 `TimeoutError`/`OSError` 包成 `BridgeError`，或在 `HidGestures` 内统一转译，使 HID 超时归入「HID 连接失败」类别。

## 结论

- 前轮 finding 复核（Round N≥2 才写）：不适用（首轮）。
- 本轮新发现：3 条（均 minor）。
- 未进表的提示：
    - `tests/e2e/run_regression.py:200` 与 `tests/e2e/e2e_agent.py:692` 重复罗列同一组异常类型，后续新增故障类型易漏改一处，可提取共享常量（风格项）。
    - `tests/e2e/run_regression.py:182-217` 中两个 except 分支各自构造 `ScenarioResult`，字段赋值重复，后续加字段需同步两处（可维护性项，未产生行为分叉）。
- 总体判断：实现与测试在真实编排路径上完成 AC-001、AC-002；仅存 3 条非阻断的健壮性与测试断言细化项，无未解决 critical / important。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/e2e/run_regression.py:182-217` 逐场景捕获 `E2EAbort` 与 `(AgentRuntimeError, BridgeError, OSError, subprocess.TimeoutExpired)`，异常不越出循环；`tests/unit/test_e2e_regression.py:278-318` 用三类真实异常注入断言 `[finished, error, finished]` 顺序与计数；重跑 `pytest tests/unit/test_e2e_agent.py tests/unit/test_e2e_regression.py -q` 76 passed。
- AC-002：TICK-VALID，re_verified。`tests/e2e/e2e_agent.py:59-66,633-634` 以 `E2EAbort` 携带原始 `RunResult`，`tests/e2e/run_regression.py:182-198` 沿用 `status/steps_executed/stuck_recoveries/blocked_reason`；`tests/unit/test_e2e_regression.py:350-370` 走真实 `execute_goal` 离线路径断言 `blocked_package` 与 `steps_executed==1`；`tests/unit/test_e2e_agent.py:458-487` 断言 CLI 退出码 1、中文原因、无 traceback；重跑同上 76 passed。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T13:29:20+08:00)

reviewed_scope: 4224fe7cf18859e4

### 前轮 finding 复核

- t026_gen_f001：已消除。`tests/unit/test_e2e_regression.py:288-322` 参数化增加 `expected_reason_prefix`，并在 `:320` 断言 `blocked_reason.startswith(expected_reason_prefix)`；把 `tests/e2e/run_regression.py:211` 换回 `str(error)` 会使 `I/O 错误` / `命令超时` 两例失败，汇总层接线已被锚定。
- t026_gen_f002：已消除。`tests/e2e/e2e_agent.py:640-659` 对 `stop_sharing` / `bridge.close` / `receiver.terminate+wait` 的清理异常统一捕获并写 stderr，不再覆盖传播中的 `E2EAbort`；`tests/unit/test_e2e_regression.py:377-394` 新增真实 `execute_goal` 离线回归（清理抛 `OSError` 仍得 `blocked_package` 且 `steps_executed==1`），该测试在旧 finally 结构下会红。
- t026_gen_f003：已消除。`scripts/hid_client.py:64-74,89-94,109-114` 将 `create_connection` / `readline` / `sendall` 的 `OSError`（含 socket 超时）转成带 HID 组件标记的 `BridgeError`，`tests/unit/test_hid_client.py:202-224` 用真实连接超时与真实读超时覆盖；重跑通过。
- 撤回记录：无。

### 本轮新发现

#### t026_gen_f004 - HID 故障原因出现重复前缀

- 严重度：minor
- 锚点：AC-001「HID … 转成可诊断失败」
- 位置：`tests/e2e/e2e_agent.py:74`（配合 `scripts/hid_client.py:72,92,112`）
- 问题：`hid_client` 已把 socket 故障格式化为 `HID 连接失败: …` / `HID 读取失败: …` / `HID 通信失败: …`，`common_fault_message` 对 `BridgeError` 又加一次 `HID 连接失败: `，实际输出变成「HID 连接失败: HID 连接失败: [Errno 61] Connection refused」「HID 连接失败: HID 读取失败: timed out」。可诊断性仍在，但文案重复且「连接失败」与「读取/通信失败」被混写。
- 建议：`common_fault_message` 对已是 HID 前缀的 `BridgeError` 直接返回 `str(error)`（或改用 `str(error) if str(error).startswith("HID ")`），并补一条断言最终 CLI 文案不重复前缀的用例。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_e2e_regression.py:288-322` 三类真实异常注入后断言 `[finished, error, finished]` 与原因前缀；`tests/unit/test_hid_client.py:202-224` 断言 HID 连接超时/读超时归入 `BridgeError`；重跑 `pytest tests/unit/test_hid_client.py tests/unit/test_e2e_agent.py tests/unit/test_e2e_regression.py -q` 102 passed。
- AC-002：TICK-VALID，re_verified。`tests/e2e/e2e_agent.py:640-659` 清理异常不再覆盖 `E2EAbort`；`tests/unit/test_e2e_regression.py:377-394` 走真实 `execute_goal` 路径验证 `blocked_package`、`steps_executed==1`、`blocked_reason` 保留；`tests/unit/test_e2e_agent.py:458-487` 断言 CLI 退出码 1、中文原因、无 traceback；重跑同上 102 passed。

coverage = 2 / 2

verdict: PASS

## Round 3 (2026-12-02T13:31:56+08:00)

reviewed_scope: dcead2822b18db99

### 前轮 finding 复核

- t026_gen_f004：已消除。`tests/e2e/e2e_agent.py:69-80` 对 `BridgeError` 先取 `detail`，`detail.startswith("HID ")` 时原样返回，否则才加 `HID 连接失败: `；实测 `BridgeError("HID 连接失败: [Errno 61] Connection refused")` → `HID 连接失败: [Errno 61] Connection refused`、`BridgeError("HID 读取失败: timed out")` → `HID 读取失败: timed out`，无重复前缀。`tests/unit/test_e2e_agent.py:458-487` 新增 `hid-prefixed` 参数例并断言 `"HID 连接失败: HID " not in stderr`，旧实现会命中该断言失败，修复被测试锚定。
- 其他前轮 finding：t026_gen_f001 / f002 / f003 本轮未触及，仍以 Round 2 复核结论为准（diff 中相关代码未再变化）。
- 撤回记录：无。

### 本轮新发现

- 无。仅复核 f004 修复：`common_fault_message` 的前缀判定对已有诊断文案（如 `HID 固件当前只支持 ASCII…`）也原样返回，属改进而非缺陷；未发现修复引入的行为或测试可信问题。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_e2e_regression.py:288-322` 三类真实异常注入后断言 `[finished, error, finished]` 与原因前缀；`tests/unit/test_hid_client.py:202-224` 断言 HID 连接超时/读超时归入 `BridgeError`；`tests/unit/test_e2e_agent.py:458-487` 断言 CLI 文案含诊断原因且不重复前缀；重跑 `pytest tests/unit/test_hid_client.py tests/unit/test_e2e_agent.py tests/unit/test_e2e_regression.py -q` 103 passed。
- AC-002：TICK-VALID，re_verified。`tests/e2e/e2e_agent.py:645-659` 清理异常不再覆盖 `E2EAbort`；`tests/unit/test_e2e_regression.py:377-394` 走真实 `execute_goal` 路径验证 `blocked_package`、`steps_executed==1`、`blocked_reason` 保留；`tests/unit/test_e2e_agent.py:458-487` 断言 CLI 退出码 1、中文原因、无 traceback；重跑同上 103 passed。

coverage = 2 / 2

verdict: PASS
