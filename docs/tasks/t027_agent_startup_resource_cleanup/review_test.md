# Task review t027（reviewer_focus: 测试）

- task：`t027_agent_startup_resource_cleanup`
- spec：`docs/tasks/t027_agent_startup_resource_cleanup/task.md`
- diff_anchor：`2bd07e1575a334ea9ec47e5a4035cbc994c632e6`
- target：`git diff 2bd07e1575a334ea9ec47e5a4035cbc994c632e6`
- round：1
- reviewed_at：2026-12-02T13:37:48+08:00
    reviewed_scope: 5919bbcec6a0edee

## 验证记录

- `pytest tests/unit/test_e2e_agent.py tests/unit/test_hid_client.py -q` → 75 passed
- `pytest tests/unit -q` → 281 passed
- 红灯复核（不改动本 worktree）：将 anchor 提交 `2bd07e1` 的树导出到临时目录，仅用本 task 的新版 `tests/unit/test_e2e_agent.py`、`tests/unit/test_hid_client.py` 覆盖后运行 → 6 failed / 69 passed。失败项正是新用例 `test_receiver_ready_failure_releases_connected_hid_and_owned_receiver`、`test_receiver_spawn_failure_releases_connected_hid_without_touching_receiver`、`test_hid_connection_failure_skips_receiver_and_closes_bridge`、`test_cleanup_failures_keep_original_error_and_attempt_every_resource`、`test_cleanup_failure_without_startup_error_is_visible`、`test_connection_closed_during_hello_raises_and_closes`；唯一在旧实现上仍绿的是 `test_borrowed_receiver_is_not_terminated_when_startup_fails`（旧实现同样不持有借用接收端，属非回归守卫，符合预期）。
- 危险模式扫描：新增代码无 `.skip` / `.only` / 注释断言 / `type: ignore` / 条件断言；`tests/unit` 两个文件本轮只有新增，无删改既有测试。

## Findings

### t027_test_f001 - HID 关闭只做成员断言，未锚定调用次数，二次回收路径无测试

- 严重度：minor
- 锚点：AC-001（释放已取得 HID）；测试策略要求「核对每个资源的调用与次数」
- 位置：`tests/unit/test_e2e_agent.py:647`、`tests/unit/test_e2e_agent.py:662`、`tests/unit/test_e2e_agent.py:676`、`tests/unit/test_e2e_agent.py:692`、`tests/unit/test_e2e_agent.py:713`
- 问题：`assert "close" in harness.bridge.calls` 只验证「调用过 close」，不约束次数与顺序；同批用例对 adb / receiver 用的是精确列表 `== ["stop_sharing"]`、`== ["terminate", ("wait", 5)]`，HID 侧标准不一致。具体可掩盖的失败场景：真实路径里 `bridge.connect()` 失败时 `HidBridge.connect` 已自行 close，随后 `execute_goal` 的 finally 会对同一对象再 close 一次；当前 e2e 用例用桩（`_StartupBridge.connect` 抛异常但不自我关闭）把第二次回收掩盖掉，`tests/unit/test_hid_client.py:381` 又只验证首次 close 后的 `socket is None`，因此 `HidBridge.close` 在已关闭状态下再次调用是否安全无任何测试锚定。若 `close` 未来改成非幂等（例如对已关闭 socket 再 `close()` 抛异常），AC-001 的释放路径会在 finally 里抛错，测试仍绿。
- 建议：改成按用例精确断言完整调用序列（例如 `test_hid_connection_failure_...` 用 `assert bridge.calls == ["connect", "close"]`，就绪失败用例用 `assert harness.bridge.calls == ["connect", "status", "close"]`），或至少断言 `calls.count("close") == 1`；并在 `test_hid_client.py` 追加一次 `bridge.close()` 二次调用断言（不抛错、`socket`/`reader` 保持 None），把真实编排中的二次回收固定下来。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮 finding。
- 改测方向复核：无。本轮 diff 对既有测试只有新增，未修改任何既有断言预期；`tests/e2e/e2e_agent.py` 的 finally 重构没有靠改测试迁就实现。
- 本轮新发现：1 条（minor，不阻断）。
- 未进表的提示：
    - 未覆盖「自启接收端已成功启动后、更晚阶段（`ensure_frame_after_start`）失败」的组合；当前 `ensure_error` 用例走的是借用接收端分支（`borrowed=True`），自有接收端只在 `wait_receiver` 失败时验证。该路径与已覆盖路径共用同一 finally，收益有限，属可选扩展。
    - `test_cleanup_failure_without_startup_error_is_visible`（`tests/unit/test_e2e_agent.py:718`）用 `_Runtime` 替换 `AgentRuntime`。被测对象是 `execute_goal` 的清理编排，runtime 只是协作者，未削弱本用例的清理断言；但该桩 `__init__(**kwargs)` 接受任意参数，无法发现构造参数错配，可考虑用真实 `AgentRuntime` + 桩化的 frame_source/decider。
    - `docs/blueprint/architecture.md` 新增的资源所有权描述与实现一致。
- 总体判断：两条 AC 均有真实、红灯可复现的测试支撑，无 critical / important，仅有 1 条 minor，测试层可 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_receiver_ready_failure_...`（断言 bridge close、自启 receiver terminate+wait、stop_sharing 调用）、`test_receiver_spawn_failure_...`（断言 bridge close 且未触碰 receiver）、`test_hid_connection_failure_...`（断言 bridge close 且未启动 receiver）、`test_connection_closed_during_hello_raises_and_closes`（断言握手断开后 socket/reader 置 None）均有覆盖；7 条新用例中 6 条在 anchor 实现上红（仅借用接收端用例在旧实现上亦绿，属非回归守卫）。
- AC-002：TICK-VALID，re_verified。`test_cleanup_failures_keep_original_error_and_attempt_every_resource` 注入 stop_sharing/close/terminate 三处失败，断言其余资源仍被尝试且原始 `E2EError` 仍抛出；`test_borrowed_receiver_is_not_terminated_when_startup_fails` 断言借用接收端无 terminate。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T13:46:54+08:00)

reviewed_scope: 003e43f1497585be

### 轮次验证记录

- `pytest tests/unit/test_e2e_agent.py tests/unit/test_hid_client.py -q` → 76 passed
- `pytest tests/unit -q` → 282 passed
- 红灯复核（临时目录导出 anchor 树 + 仅当前两个测试文件）→ 7 failed / 69 passed；失败项含两条新增/改写用例 `test_close_releases_socket_when_reader_close_fails`、`test_cleanup_failure_without_startup_error_is_visible_and_keeps_result`，证明新断言对旧实现有效。
- 危险模式扫描：无 `.skip` / `.only` / 注释断言 / 条件断言 / 类型忽略；`Mock` 仅用于 socket/reader 边界；`capsys` 断言的是真实 stderr 文本，不是内部状态。

### 本轮 finding

### t027_test_f002 - `HidBridge.connect` 清理自身失败的分支无测试覆盖，原始失败可被顶替而无红灯

- 严重度：minor
- 锚点：AC-002（清理失败时原始失败可见）；测试策略「注入连接、握手、启动、就绪与清理故障」
- 位置：`scripts/hid_client.py:74-79`；现有用例 `tests/unit/test_hid_client.py:382`、`tests/unit/test_hid_client.py:401`
- 问题：`connect()` 失败后内部再调 `close()`，`close()` 自身抛错只 `logger.warning` 后重抛原始异常——这是本 task 新增的「二次故障」分支，但没有任何测试让它失败。可被掩盖的失败场景：把该处改成裸 `self.close()`（去掉内层 `except`）后，close 的 `OSError` 会顶替 `BridgeError("连接已断开")`，AC-002 在本层失效，而 `test_connection_closed_during_hello_raises_and_closes`（握手断开但 close 成功）与 `test_close_releases_socket_when_reader_close_fails`（close 失败但不在 connect 内）都仍绿。code reviewer 的 `.scratch/` 手工复验未落入交付测试。
- 建议：在 `tests/unit/test_hid_client.py` 增加用例——monkeypatch `hid_client.socket.create_connection` 返回桩 socket（`makefile()` 返回 `close()` 抛错的 reader、`readline()` 返回 `b""`、`sendall` 正常），断言 `connect()` 抛出的仍是 `BridgeError("连接已断开")`，且桩 socket 的 `close()` 已调用。

### 结论

- 前轮 finding 复核：
    - `t027_test_f001`（HID close 只做成员断言、二次回收无测试）：已消除。`tests/unit/test_e2e_agent.py:646`、`:660`、`:674`、`:690`、`:711` 已改为精确序列 `== ["connect", "status", "close"]` / `== ["connect", "close"]`，覆盖调用次数与顺序；`tests/unit/test_hid_client.py:394-398` 追加了握手失败后的二次 `close()` 幂等断言；`tests/unit/test_hid_client.py:401-417` 新增 reader 关闭失败时 socket 仍被关闭、成员复位、二次 close 不再重复关闭的用例，正好锚定 round 1 指出的双故障路径。修复未换形式弱化：`assert sock.close.assert_called_once_with()` 是调用级断言而非存在性断言，且两条用例在 anchor 实现上均红。
- 改测方向复核：`test_cleanup_failure_without_startup_error_is_visible` → `..._and_keeps_result` 的预期从「抛 OSError」改为「返回 finished + stderr 可见」。有归因：`review_code.md` 的 `t027_code_f002` 指出 AC-002 只要求原始失败可见、成功路径抛出会中断 `run_regression` 汇总，并给出「仅打印/随结果返回」与「保留抛出并补捕获」两个方向，实施侧选前者；契约区 AC-002 未要求成功路径传播清理异常，因此这是按 spec 应有预期改写，不是迁就实现的弱化。代价是成功路径清理失败不再影响退出码，该取舍已由 code review 记录，测试侧如实固定了新契约（结果返回 + stderr 含 `关闭 HID失败`）。
- 本轮新发现：1 条（minor，不阻断）。
- 未进表的提示：
    - Round 1 提到的「自启接收端已启动后、`ensure_frame_after_start` 阶段失败」组合仍未覆盖，与已覆盖路径共用同一 `finally`，仍属可选扩展。
    - `test_cleanup_failure_without_startup_error_is_visible_and_keeps_result`（`tests/unit/test_e2e_agent.py:718`）继续用 `_Runtime` 桩替换 `AgentRuntime`，`__init__(**kwargs)` 不校验构造参数；不影响本用例的清理断言，可选改进。
    - `tests/e2e/e2e_agent.py` 的 `_release_execution_resources` 返回的 failures 现被调用方丢弃，仅打印；属实现层观察，不计 finding。
- 总体判断：round 1 的 minor 已实质消除，新增/改写断言真实可红，两条 AC 均有自动测试支撑，无 critical / important，测试层可 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。5 条编排用例以精确调用序列断言 bridge `close`、自启 receiver `terminate`+`wait`、`stop_sharing`；新增 `test_close_releases_socket_when_reader_close_fails` 与握手断开用例的二次 close 断言覆盖 `HidBridge.close` 的释放与幂等；7 条用例在 anchor 实现上均红。
- AC-002：TICK-VALID，re_verified。`test_cleanup_failures_keep_original_error_and_attempt_every_resource` 注入 stop_sharing/close/terminate 三处失败，断言全部资源仍被尝试且原始 `E2EError` 抛出；借用接收端用例断言无 terminate；成功路径清理失败用例断言结果仍返回且失败经 stderr 可见。

coverage = 2 / 2

verdict: PASS

## Round 3 (2026-12-02T13:50:37+08:00)

reviewed_scope: 816cc2223c7cf293

### 轮次验证记录

- `pytest tests/unit/test_e2e_agent.py tests/unit/test_hid_client.py -q` → 77 passed
- `pytest tests/unit -q` → 283 passed
- mutation A（临时目录副本，把 `HidBridge.connect` 的 `except` 内改成裸 `self.close()`）：`test_connect_cleanup_failure_keeps_original_error_and_resets_members` FAIL（`OSError` 顶替原始 `BridgeError`）→ 用例确实锚定「原始失败可见」。
- mutation B（临时目录副本，删掉 `logger.warning` 调用）：同一用例 FAIL（caplog 断言不成立）→ 「清理警告可见」非恒真。
- 危险模式扫描：新增用例无 `.skip` / `.only` / 注释断言 / 条件断言 / 类型忽略；桩 socket/reader 只替换系统边界（socket 连接与文件对象），被测 `HidBridge.connect`/`close` 为真实实现。
- 无实现变更：本轮 `scripts/hid_client.py`、`tests/e2e/e2e_agent.py` 与 round 2 一致（`git diff` 复核），仅 `tests/unit/test_hid_client.py` 新增 32 行。

### 本轮 finding

无（零 finding）。

### 结论

- 前轮 finding 复核：`t027_test_f002` 已消除。`tests/unit/test_hid_client.py:401-431` 用 `_FailingReader`（`readline()` 返回 `b""`，`close()` 抛 `OSError("reader close failed")`）与 `_FailingSocket`（`close()` 抛 `OSError("socket close failed")`）走真实 `HidBridge.connect`：读取失败进入 `except`，内部 `close()` 再失败仅告警后重抛，断言原始 `BridgeError("连接已断开")` 保留、`reader`/`socket` 复位、`caplog.text` 含 `清理 HID 连接失败: reader close failed`。两条 mutation 均可让该用例变红，覆盖真实有效，非存在性断言。
- 改测方向复核：本轮无既有测试预期改动，仅新增用例，不存在迁就实现。
- 本轮新发现：0 条。
- 未进表的提示：
    - Round 1/2 的两个可选扩展仍未覆盖（自启接收端启动后 `ensure_frame_after_start` 阶段失败组合；`_Runtime` 桩 `__init__(**kwargs)` 不校验构造参数），均不影响 AC 证据，属可选改进。
    - 该用例断言日志文本前缀，若未来统一改 message 需同步；属可接受的可观测证据。
- 总体判断：f002 实质消除，新增用例可红可守，本轮零 finding，两条 AC 证据完整，测试层 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。编排层 5 条用例以精确调用序列断言 bridge `close`、自启 receiver `terminate`+`wait`、`stop_sharing`；`HidBridge` 层由握手断开用例、reader 关闭失败用例与新增的 connect-清理双故障用例覆盖 socket/reader 释放与成员复位。
- AC-002：TICK-VALID，re_verified。三处清理同失败仍全部尝试且原始 `E2EError` 抛出；借用接收端无 terminate；成功路径清理失败结果仍返回且 stderr 可见；connect 内清理失败保留原始 `BridgeError` 并经 caplog 验证告警可见（mutation 双验证）。

coverage = 2 / 2

verdict: PASS
