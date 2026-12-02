# Task review t028（reviewer_focus: 代码）

- task：`t028_agent_cli_max_steps_exit`
- spec：`docs/tasks/t028_agent_cli_max_steps_exit/task.md`
- diff_anchor：`2ba9a24b326f74c3c2796527029f3b12615ace94`
- target：`git diff 2ba9a24b326f74c3c2796527029f3b12615ace94`
- round：1
- reviewed_at：2026-12-02T14:00:02+08:00

reviewed_scope: d73bf951f9bcc675

## Findings

### t028_code_f001 - ask_user 退出码与 argparse 参数错误共用 2

- 严重度：minor
- 锚点：AC-002「…询问状态的 CLI 语义明确」。失败场景：调用端按 `exit_code == 2` 判定「模型等待用户决定」，遇到 `--max-steps 0` 或拼错参数时同样得到 2，会把参数错误误判为等待人工确认（阻塞或走错分支）。
- 位置：`tests/e2e/e2e_agent.py:62`（`EXIT_ASK_USER = 2`）、`tests/e2e/e2e_agent.py:655`（`ask_user -> 2` 映射）、`tests/e2e/e2e_agent.py:641`（`positive_int` 抛 `ArgumentTypeError`，argparse 进程退出 2）
- 问题：实测 `run --goal x --max-steps 0` 与 `--max-steps -3` 均退出 2（argparse 默认错误码），`ask_user` 终态实测同样退出 2，同一码承载两种互斥语义。项目内 2 已被用作调用错误（`docs/blueprint/testing.md:44`「无匹配时…退出码 2」），本 CLI 又叠加询问语义；`README.md:96` 与 `docs/blueprint/testing.md:45` 分别写了两种行为，但未声明二者共用 2，调用端只能靠 stdout 文本区分。
- 建议：给 `ask_user` 分配不与 argparse 冲突的码（如 3）；或在 README / `docs/blueprint/testing.md` 显式写明「参数错误与 ask_user 同为 2，按输出文本区分」，把歧义变成已声明契约。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮。
- 本轮新发现：1 条（minor）。
- 实现正确性：`command_run`（`tests/e2e/e2e_agent.py:651`）按终态映射，`blocked_risk/blocked_package/blocked_stale/stopped_stuck` 仍由 `execute_goal:618` 抛 `E2EError` 走 `main:694` 退出 1；`max_steps` 落到默认 `EXIT_INCOMPLETE`（1）；`finished`/`ask_user` 为 0/2。runtime 终态集合（`scripts/agent_runtime.py:500`）7 种全部有归宿，无漏分支。
- 规格合规：范围仅 CLI 参数与退出结果，diff 未触及 runtime 决策逻辑、未扩展功能；`task.md` 仅勾选 AC，README / `docs/blueprint/testing.md` 的退出码与参数约束描述与代码一致；实现未偏航、未自由发挥。
- 未进表的提示：
    - 文件过大（按规则只提示）：`tests/e2e/e2e_agent.py` 701 行（手写脚本类阈值 400/800，本 task 净增 +21）；`tests/unit/test_e2e_agent.py` 639 行（测试类阈值 600/1200，本 task 净增 +152）。均未触 important 阈值，diff 未给出不可拆硬约束。
    - 圈复杂度（只提示）：`execute_goal`（`tests/e2e/e2e_agent.py:549-638`）近似 CC ≈ 12，超过 10 提示线；本 task 只改 3 行打印分支、未新增分支，不入表。`positive_int:641`、`command_run:651`、`main:688` CC 均 ≤ 4。
    - 终端状态集合在三处并行编码：`tests/e2e/e2e_agent.py:618`（blocked 列表）、`:620-625`（用户可见输出）、`:653-656`（退出码映射）。当前一致、无行为分叉；后续新增终态需三处同步，遗漏会静默落到「无输出 + 退出 1」，可择机合并成单一「状态 →（输出，退出码）」表。
    - 范围外观察：`tests/e2e/run_regression.py:205` 直接构造 Namespace 调 `execute_goal`，绕过 `positive_int`，`scenario.max_steps=0` 仍可进 runtime；不在本 task 范围（范围为直接运行 `e2e_agent.py run`）。
- 复验记录：`git status --short --untracked-files=all` 无未跟踪交付文件；按 `2ba9a24…` 重算 worktree 指纹为 `d73bf951f9bcc675`，与 prompt 一致；`pytest tests/unit -q` 296 passed，`pytest tests/unit/test_e2e_agent.py -q` 53 passed；`python3 -m py_compile tests/e2e/e2e_agent.py` 通过；CLI 实跑覆盖 `--max-steps 0/-3`（退出 2，无设备访问）、`max_steps`（退出 1 + 摘要 `status=max_steps`）、`ask_user`（退出 2）、blocked（退出 1）。
- 总体判断：实现完整覆盖两条 AC，范围与 spec 一致，无 critical / important；仅 1 条 minor 退出码语义重叠。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。用离线替身经真实 `execute_goal` / `AgentRuntime` 跑到 `max_steps` 后调 `main()`，实测退出码 1、stdout 含「未完成：达到最大步数 1」，`--summary-json` 写出 `status=max_steps`、`max_steps=1` 且可读；同一路径由 `test_execute_goal_max_steps_reports_incomplete_and_keeps_summary`（`tests/unit/test_e2e_agent.py:579`）锁定，`pytest tests/unit/test_e2e_agent.py -q` 53 passed。
- AC-002：TICK-VALID，re_verified。实测 `run --max-steps 0` 与 `-3` 在 argparse 阶段退出 2、无任何设备访问输出（`calls == []` 由 `tests/unit/test_e2e_agent.py:605` 断言）；`blocked_*` 实测退出 1、`ask_user` 实测退出 2 且打印「等待用户处理」、`finished` 为 0（`tests/unit/test_e2e_agent.py:593`、`:617`），`pytest tests/unit -q` 296 passed。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T14:05:40+08:00)

- round：2
- reviewed_at：2026-12-02T14:05:40+08:00
- review_level：full
- 复核对象：`git diff 2ba9a24b326f74c3c2796527029f3b12615ace94`（含 worktree 全部未跟踪交付物；`review_*.md` 属流程产物不计入）

reviewed_scope: 73ad2d11fd3a64d5

## Findings

本轮无新 finding。

### 前轮 finding 复核

- t028_code_f001（minor，`ask_user` 与 argparse 参数错误共用退出码 2）：已消除。`tests/e2e/e2e_agent.py:62` 现为 `EXIT_ASK_USER = 3`，`command_run`（`:651-656`）映射 `finished → 0`、`ask_user → 3`、其余未完成 → 1；`README.md:96` 与 `docs/blueprint/testing.md:45` 已同步写明 `ask_user` 为 3、零/负数步数在启动设备前按参数错误退出。实测经真实 `execute_goal` + `main`：`ask_user` 退出 3 且打印「等待用户处理」；`run --max-steps 0`/`-3` 仍在 argparse 阶段退出 2、未触达设备（`execute_goal` 未被调用）。两条互斥语义已由不同退出码承载，无需撤回。
- t028_test_f001（minor，阻断证据的 CLI 覆盖止于 `execute_goal` 边界）：已修且未削弱既有断言。`tests/unit/test_e2e_agent.py:630` 的 `test_main_real_blocked_runtime_exits_one` 改用 `cli_runtime` 离线夹具注入高风险界面，经真实 `execute_goal` → `E2EError` → `main` 断言 `SystemExit.code == 1` 且 stderr 含「高风险」；相对 anchor 该测试文件 `git diff --numstat` 为 `176 0`（0 行删除），既有测试无一行被改写、反转、`.skip` 或删断言，Round 1 的 mock 版阻断用例被这一更强真实链路用例替代，覆盖等价或更广。

## 结论

- 前轮 finding 复核：t028_code_f001 已修（`ask_user` 退出码改 3，README / `docs/blueprint/testing.md` 同步）；t028_test_f001 已修（真实 `execute_goal`/`main` 链路用例替换 mock，测试文件净增 176 行、0 删除，未削弱既有断言）。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大（按规则只提示）：`tests/e2e/e2e_agent.py` 701 行（脚本类阈值 400/800，本 task 净增 +28）；`tests/unit/test_e2e_agent.py` 663 行（测试类阈值 600/1200，本 task 净增 +176）。均未触 important 阈值，diff 未给出不可拆硬约束。
    - 圈复杂度（只提示）：`execute_goal` 近似 CC ≈ 12，本 task 仅改打印分支、未新增分支；`positive_int:641`、`command_run:651`、`main:688` CC 均 ≤ 5，不入表。
    - 终端状态 → 退出码映射与输出文案仍分处三处（`tests/e2e/e2e_agent.py:618`、`:620-625`、`:653-656`），当前一致；后续新增终态需同步，可择机合并为单一「状态 →（输出，退出码）」表。
    - 退出码 3 在仓内另一语义属独立工具（`.repo_template/scripts/repo_task/goal.py:13` 的 `GOAL_QUEUE_STOPPED`），与本 CLI 无冲突。
- 总体判断：前轮两条 minor 均已消除，本轮复验未见新缺陷，两条 AC 在完整交付内容上成立。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。用离线夹具经真实 `execute_goal` 跑到 `max_steps` 后调 `main()`，实测退出 1、stdout 含「未完成：达到最大步数 1，停止」，`--summary-json` 写出 `status=max_steps` 且可读；`tests/unit/test_e2e_agent.py:579`、`:593`、`:617` 锁定同一路径，`pytest tests/unit -q` 296 passed。
- AC-002：TICK-VALID，re_verified。实测 `run --goal x --max-steps 0` 与 `-3` 均在 argparse 阶段退出 2、`execute_goal` 未被调用（未触达设备，`tests/unit/test_e2e_agent.py:605` 断言 `calls == []`）；经真实 `execute_goal` + `main` 实测 `finished` 退出 0 并打印「结果」、`ask_user` 退出 3 并打印「等待用户处理」、高风险阻断退出 1 且 stderr 含「高风险」（`:630`），`pytest tests/unit -q` 296 passed。

coverage = 2 / 2

verdict: PASS
