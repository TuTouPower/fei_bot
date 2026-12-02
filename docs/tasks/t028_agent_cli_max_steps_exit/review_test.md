# Task review t028（reviewer_focus: 测试）

- task：`t028_agent_cli_max_steps_exit`
- spec：`docs/tasks/t028_agent_cli_max_steps_exit/task.md`
- diff_anchor：`2ba9a24b326f74c3c2796527029f3b12615ace94`
- target：`git diff 2ba9a24b326f74c3c2796527029f3b12615ace94`
- round：1
- reviewed_at：2026-12-02T13:59:13+08:00

reviewed_scope: d73bf951f9bcc675

## Findings

### t028_test_f001 - 阻断语义的 CLI 证据止于 execute_goal 边界之外

- 严重度：minor
- 锚点：AC-002「阻断…CLI 语义明确」。失败场景：若 `execute_goal` 不再把 `blocked_*` 转成 `E2EError`（分支被删或状态名改动），本轮全部新测试仍为绿，真实 CLI 会把阻断当作普通未完成返回，退出码与文案都不再符合 AC。
- 位置：`tests/unit/test_e2e_agent.py:630`（`test_main_exits_one_on_blocked_runtime` 用 mock 的 `execute_goal` 直接抛 `E2EError`），对应生产分支 `tests/e2e/e2e_agent.py:618`（blocked 状态 → `E2EError`）。
- 问题：该测试只验证 `main` 的异常处理，不覆盖 `blocked_risk/blocked_package/blocked_stale/stopped_stuck → E2EError → 退出 1` 的真实链路；本 task 已新增 `cli_runtime` 离线夹具（`tests/unit/test_e2e_agent.py:544`），具备直接驱动真实 `execute_goal` 的条件，此处 mock 属可避免。
- 建议：用 `cli_runtime` 让 `_CliWorkBuddy` 返回高风险动作（`allow_risky=False`）或越界包，经 `command_run`/`main` 断言 `SystemExit` 码 1 且 stderr 含阻断原因；退一步也可只断言 `execute_goal` 对 blocked 状态抛 `E2EError`。

## 结论

- 改测方向复核：无。`tests/unit/test_e2e_agent.py` 本轮 152 行全部为追加（`git diff --numstat` 为 `152 0`），未修改、删除或反转任何既有测试与断言，不存在「迁就实现」的改测。
- 本轮新发现：1 条（minor）。
- 危险模式扫描：无命中。无 `.skip`/`.only`/`@Ignore`、无 `eslint-disable`/`@ts-ignore`/`# type: ignore`、无注释掉或删除断言、无恒真断言、无条件跳过断言；新增测试的断言均为精确值（退出码 `==`、`calls == []`、summary 字段值、stdout 关键字组合），未使用 `toBeDefined`/`>=`/`toBeTruthy` 类弱证据。
- 假绿复核：把本轮新增测试原样贴到基线实现（`2ba9a24` 版 `tests/e2e/e2e_agent.py`）实跑，8 项失败、45 项通过，红灯成立；当前实现下 `pytest tests/unit/test_e2e_agent.py -q` 53 项全绿，非「恒真」。
- 未进表的提示：
    - 参数错误（argparse usage，退出 2）与 `ask_user`（退出 2）共用退出码 2；若调用端需区分「模型等待用户」与「命令参数用错」，仅凭退出码无法区分。README 与 `docs/blueprint/testing.md` 已分别写明，作为行为契约可接受，但建议 code reviewer / spec 侧确认是否有意，避免调用端误判。
    - `--max-steps` 非整数（如 `abc`）由 argparse 既有类型路径拒绝，未单测；属可选覆盖扩展，不阻断。
    - `_CliRuntimeApp` 与 `tests/unit/test_e2e_regression.py:104` 的离线设备替身有部分重复；属测试基础设施整理事项，非本 task 缺陷。
- 总体判断：AC 打勾均有真实、可复现的测试支撑，无危险模式命中，仅 1 条 minor，PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_execute_goal_max_steps_reports_incomplete_and_keeps_summary`（`tests/unit/test_e2e_agent.py:579`）经离线夹具驱动真实 `execute_goal`/`AgentRuntime` 跑到 `max_steps`，断言 `--summary-json` 写出 `status=max_steps`、`max_steps=1` 且 stdout 含「未完成」「最大步数 1」；`test_command_run_maps_terminal_status_to_exit_code`（:593）与 `test_main_propagates_terminal_status_exit_code`（:617）断言退出码 1/0/2 映射；新增测试在基线实现上实跑 8 项失败，红灯成立。
- AC-002：TICK-VALID，re_verified。`test_main_rejects_non_positive_max_steps_before_touching_device`（`tests/unit/test_e2e_agent.py:605`）对 `0/-1/-9` 断言 `SystemExit` 码 2 且真实 `execute_goal` 未被调用（设备访问前拒绝）；finished/ask_user/blocked 的 CLI 语义分别由 :617 与 :630 断言 0/2/1，`pytest tests/unit/test_e2e_agent.py -q` 53 项通过。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T14:05:27+08:00)

reviewed_scope: 73ad2d11fd3a64d5

### Findings

本轮无新 finding。

### 结论

- 前轮 finding 复核：
    - `t028_test_f001`（minor，blocked 的 CLI 证据止于 `execute_goal` 之外）：**已消除**。旧测试 `test_main_exits_one_on_blocked_runtime`（mock `execute_goal` 直接抛 `E2EError`）已整体替换为 `test_main_real_blocked_runtime_exits_one`（`tests/unit/test_e2e_agent.py:630`）：经 `cli_runtime` 离线夹具让 `ui_elements` 返回 label「确认支付」，走真实 `AgentRuntime` → `detect_high_risk(elements)`（`scripts/agent_runtime.py:797-806`）→ `blocked_risk` → `execute_goal` 抛 `E2EError`（`tests/e2e/e2e_agent.py:618`）→ `main` 经 `parser.exit(1, ...)` 退出；断言 `SystemExit.code == 1` 且 stderr 含「高风险」。变异核验：在临时副本删除 `tests/e2e/e2e_agent.py:618-619` 的 blocked 分支后该测试转红（stderr 断言行失败），证明其真实守护阻断链路，非语法命中。
- 改测方向复核：
    - `ask_user` 退出码断言由 2 改为 3（`tests/unit/test_e2e_agent.py:594`、`:616`）与实现 `EXIT_ASK_USER = 3`（`tests/e2e/e2e_agent.py:62`）同步。此改动回应 Round 1 已提示的「`ask_user` 与 argparse 参数错误同用 2 无法区分」，先收紧契约（`README.md:96`、`docs/blueprint/testing.md:45` 同步写 3），测试随之更新，属规格澄清，不是「让断言迁就实现」；anchor 版本 `command_run` 尚不返回退出码，不存在被改写的既有预期。
    - 其余新增测试相对 Round 1 无逆方向改动（`git diff --numstat` 对 `tests/unit/test_e2e_agent.py` 仍为纯追加 `176 0`），删除的唯一用例即上条 f001 的旧 mock 版，已被更强的高层真实链路测试等价替代，合法。
- 本轮新发现：0 条。
- 危险模式扫描：无命中。全文无 `.skip`/`.only`/`xfail`/`@Ignore`，无 `eslint-disable`/`@ts-ignore`/`# type: ignore`，无注释掉或反转断言，无常真断言，无条件跳过断言；断言均为精确值（`exit_info.value.code == 1/2/3`、`calls == []`、summary 字段等值）。`test_command_run_maps_terminal_status_to_exit_code` 以 monkeypatch 替换 `execute_goal`，但被测逻辑是 `command_run` 的 status→code 映射，协作方边界打桩，且同一映射已由 `test_main_propagates_terminal_status_exit_code` 与真实 blocked 链路交叉覆盖，不属「mock 掉被测逻辑」。
- 假绿复核：把当前 `tests/unit/test_e2e_agent.py` 贴到 anchor 实现（`2ba9a24`）实跑，8 失败 / 45 通过，红灯成立；当前工作树 `pytest tests/unit/test_e2e_agent.py -q` 为 53 通过。另做变异验证：`EXIT_INCOMPLETE = 0` 使 `test_command_run_maps_terminal_status_to_exit_code` 转红，`EXIT_ASK_USER = 2` 使该用例与 `test_main_propagates_terminal_status_exit_code[ask_user-3]` 同时转红，断言具备区分力。
- 独立复验（anchor diff 之外的自建探针，只读临时副本，未改动本仓）：以 `cli_runtime` 夹具真跑 `main(["run", ...])`，max_steps 得退出 1 且 `--summary-json` 写出 `status=max_steps`、stdout 含「未完成」「最大步数 2」；finished 得 0；ask_user 得 3 且 stdout 含「等待用户处理」。
- 未进表的提示：
    - `ask_user` 与 `finished` 的 stdout 文案（`tests/e2e/e2e_agent.py:621-623`）无断言的既有用例覆盖，退出码语义已有测试；本轮探针已确认文案正确，属可选覆盖扩展，不阻断。
    - `--max-steps` 传非整数（如 `abc`）走 `positive_int` 的 `ValueError` 分支（`tests/e2e/e2e_agent.py:641-643`）未单测；可选扩展。
- 总体判断：前轮唯一 minor 已按建议改为真实链路测试并具备变异区分力，全部 AC 有可信、可复现证据，无危险模式命中，PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_execute_goal_max_steps_reports_incomplete_and_keeps_summary`（`tests/unit/test_e2e_agent.py:579`）经离线夹具跑真实 `execute_goal`/`AgentRuntime` 到 `max_steps`，断言 `--summary-json` 写出 `status=max_steps`、`max_steps=1` 且 stdout 含「未完成」「最大步数 1」；`test_command_run_maps_terminal_status_to_exit_code`（:593）断言 max_steps→1，独立探针实跑 `main` 到 max_steps 得退出 1，并已用 `EXIT_INCOMPLETE=0` 变异确认该断言可转红。
- AC-002：TICK-VALID，re_verified。`test_main_rejects_non_positive_max_steps_before_touching_device`（:604）对 `0/-1/-9` 断言 `SystemExit` 码 2 且 `execute_goal` 未被调用；finished/ask_user 由 :616 断言 0/3 并经独立探针在真实 `execute_goal` 下复现；阻断由 `test_main_real_blocked_runtime_exits_one`（:630）经真实高风险界面链路断言退出 1 且 stderr 含「高风险」，删除 blocked 分支后该用例转红。

coverage = 2 / 2

verdict: PASS
