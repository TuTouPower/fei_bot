---
tid: "t028"
slug: "agent_cli_max_steps_exit"
title: "编排 CLI 区分步数耗尽与完成"
status: "done"
branch: "t028_agent_cli_max_steps_exit"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "2ba9a24b326f74c3c2796527029f3b12615ace94"
spec_source_sha: "2ba9a24b326f74c3c2796527029f3b12615ace94"
depends_on: ""
conflicts_with: "t026"
note: "来源 p024; review single -> full: 用户要求代码与测试双审阅"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 缺口复现：新增 CLI 测试先红（8 项失败），确认 `command_run` 丢弃结果、`main` 不接收集合码，且 `--max-steps` 仅做整数解析。
- 实现：`--max-steps` 改用 `positive_int` 在参数解析阶段拒绝零和负数（退出 2，早于任何设备访问）；`command_run` 按终态映射退出码（`finished` 0、`ask_user` 2、其余未完成 1）；`main(argv=None)` 传播退出码；`execute_goal` 对 `max_steps` 输出「未完成：达到最大步数 N」、对 `ask_user` 单独输出等待用户处理。
- 验证：`tests/unit/test_e2e_agent.py` 53 项通过；全量 `test_cmd` 退出 0（Python 单测 296 通过、Gradle 构建/lint/单测 BUILD SUCCESSFUL、contract 389 通过 1 跳过）；`e2e_agent.py run --max-steps 0` 实测退出 2 且未触达设备。
- 摘要可读：离线 CLI 用例驱动真实 `execute_goal` 达 `max_steps`，断言 `--summary-json` 写出 `status=max_steps` 后再由 `command_run` 返回 1。
- 文档：README 与 `docs/blueprint/testing.md` 补充退出码与参数约束。
- 来源 p024 按 task 依赖与约束保留原内容和 `status: todo`，不在本 task 关闭。
- `conflicts_with: t026`：t026 已 done 待合并，双方都改 `tests/e2e/e2e_agent.py`、`testing.md`；合入前先确认 t026 是否已进 main，冲突按双方语义合并。
- review：用户要求代码与测试双审阅，`review-upgrade` 升 full。
- Round 1（full：code/test）均 PASS，各 1 条 minor；已修：`ask_user` 退出码改 3（与参数错误 2 区分），阻断用例改走离线夹具到真实 `execute_goal`/`main` 链路。修改后全量 `test_cmd` 重跑退出 0，进入 Round 2 复审。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T14:00:02+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t028_code_f001|minor|已修|`ask_user` 退出码改为 3，与 argparse 参数错误 2 区分，README 与 testing.md 同步|tests/e2e/e2e_agent.py:62|
|t028_test_f001|minor|已修|阻断用例改为离线夹具驱动真实 `execute_goal` 经 `main` 断言退出 1 且 stderr 含阻断原因|tests/unit/test_e2e_agent.py:630|

### Round 2 (2026-12-02T14:10:00+08:00)

Round 2 零 finding；前轮两条 minor 经独立复核确认已消除，code/test 均 PASS。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`tests/unit/test_e2e_agent.py` 53 项通过；全量 `test_cmd` 退出 0（Python 单测 296 通过、Gradle 构建/lint/双模块单测 BUILD SUCCESSFUL、contract 389 通过 1 跳过）；`e2e_agent.py run --max-steps 0` 实测在参数解析阶段退出 2，未触达设备。
- 黑盒：未执行（本轮按用户安排用离线测试验收，真机黑盒另有队列在跑）；按 `testing.md` 未接真机约定以离线 CLI 替身与 `test_cmd` 验收，`tests/e2e/test_testapp.py` 与 `run_regression.py --mode all` 待真机队列补跑。
- 黑盒补跑尝试（2026-12-02，魅族 20 / Awake / commit `008fcfd`）：`e2e_agent.py run --max-steps 0` 仍在参数解析阶段退出 2（未触达设备）；`--max-steps 1` 在启动共享阶段失败并以退出码 1 结束，`blocked_reason=无法点击「开始共享画面」`，与 t022 同一根因，按用户决定同口径记录。
- review：full 双审阅（code/test）两轮均 PASS；Round 1 各 1 条 minor 已修，Round 2 零 finding，reviewed_scope `73ad2d11fd3a64d5`。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- CLI 退出语义：完成 0、达到最大步数/阻断/卡死 1、`ask_user` 3；参数错误保持 argparse 的 2；`--max-steps` 只接受正整数，零和负数在启动设备前拒绝。
- 达到最大步数时 `--summary-json` 仍写出未完成摘要；README 与 `docs/blueprint/testing.md` 已同步。
- 来源 `docs/pending/p024_agent_cli_max_steps_exit.md` 按 task 依赖与约束保留原内容和 `status: todo`，本 task 不关闭。

### 长期文档闭环

- specs_index: not_applicable: 当前仓库无已登记长期 spec（`docs/specs/` 无 active 条目），修复契约记录于本 task。
- 无正式 spike。
