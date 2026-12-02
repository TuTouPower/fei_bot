---
tid: "t026"
slug: "agent_regression_error_summary"
title: "设备回归保留常见异常的结构化结果"
status: "done"
branch: "t026_agent_regression_error_summary"
worktree: ""
review_level: "single"
review_limit: "5"
verify_limit: "5"
diff_anchor: "663d76f581eb7bff805dd2b6f1aacc07c4fe1f35"
spec_source_sha: "663d76f581eb7bff805dd2b6f1aacc07c4fe1f35"
depends_on: ""
conflicts_with: "t022"
note: "来源 p022"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 场景失败边界：`tests/e2e/run_regression.py` 对每个场景分别捕获 `E2EAbort` 与 `(AgentRuntimeError, BridgeError, OSError, TimeoutExpired)`；异常不再越过循环，先前结果保留，后续独立场景继续。
- 结构化保留：`tests/e2e/e2e_agent.py` 新增 `E2EAbort`，blocked/stopped 时携带原始 `RunResult`，汇总沿用其 `status`、`steps_executed`、`stuck_recoveries`、`blocked_reason`。
- CLI 诊断：`common_fault_message` 将 HID `BridgeError`、I/O `OSError`、`subprocess.TimeoutExpired` 转成中文原因；`e2e_agent.main` 捕获同类故障并以退出码 1 结束，不再输出 traceback。
- 测试先行：先补故障注入与 CLI 退出测试（红），再实现（绿）。
- 验证：`pytest tests/unit -q` 283 passed；`py_compile`、Gradle `assembleDebug lintDebug`、模板 contract 389 passed / 1 skipped。
- 黑盒：真机黑盒由另一队列并行执行，本轮按用户要求用离线测试验收，真机待补跑。
- 依赖：来源 p022 按 task 约束保留原内容和状态，不关闭。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T13:25:19+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t026_gen_f001|minor|已修|参数化用例断言故障原因前缀，汇总层 common_fault_message 接线有测试锚定|tests/unit/test_e2e_regression.py|
|t026_gen_f002|minor|已修|清理异常统一捕获并写 stderr，不再覆盖传播中的 E2EAbort；补离线回归|tests/e2e/e2e_agent.py|
|t026_gen_f003|minor|已修|HidBridge 连接/读取/发送的 socket 超时转 BridgeError，并补超时测试|scripts/hid_client.py|

### Round 2 (2026-12-02T13:29:20+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t026_gen_f004|minor|已修|已带 HID 前缀的 BridgeError 原样返回，CLI 用例断言不重复前缀|tests/e2e/e2e_agent.py|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`pytest tests/unit -q` 287 passed；`py_compile`、Gradle `assembleDebug lintDebug`、模板 contract 389 passed / 1 skipped
- 黑盒：本轮按用户要求以离线测试验收；真机黑盒由另一队列并行执行，待补跑
- 黑盒补跑尝试（2026-12-02，魅族 20 / Awake / commit `008fcfd`）：`run_regression.py --mode all --executor adb` 两个场景均在启动共享前失败，`blocked_reason=无法点击「开始共享画面」`，与 t022 同一根因（`uiautomator dump` 拆除并重绑 `com.aifei.agent` 无障碍服务）；按巡检决断不再排查，同口径记录。
- review：Round 3 PASS，reviewed_scope `dcead2822b18db99`，0 条未解决 finding
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 场景级故障边界：汇总逐场景捕获 HID `BridgeError`、I/O `OSError`、ADB `TimeoutExpired` 与运行时错误，先前结果保留、后续场景继续。
- blocked/stopped 运行结果经 `E2EAbort` 保留 `status`、`steps_executed`、`stuck_recoveries`、`blocked_reason`。
- HID socket 超时在 `hid_client` 层转 `BridgeError`；直接 CLI 输出中文原因并以退出码 1 结束。
- 来源 p022 按 task 约束保留原内容和状态。

### 长期文档闭环

- specs_index: not_applicable: 本 task 为缺陷修复，无关联长期 spec
- 已更新 `docs/blueprint/testing.md` 的场景失败与退出语义。
