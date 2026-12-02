---
tid: "t010"
slug: "active_window_observation"
title: "编排系统界面与弹窗观察"
status: "done"
branch: "t010_active_window_observation"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "f320ce0cc05a7279598c67f742bd1cc066aa6132"
spec_source_sha: "f320ce0cc05a7279598c67f742bd1cc066aa6132"
depends_on: ""
conflicts_with: "t009"
note: "来源 p006"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先验失败。新增 7 项观察器解析/失败测试与 4 项运行时用例先红：活动窗口节点、系统窗口、BottomSheet、空树、畸形 XML、dump 失败、空控件树阻断、纯视觉风险、弹窗变化。
- 观察源从测试 App 广播改为 `uiautomator` 当前活动窗口控件树，覆盖系统窗口与测试 App 独立 Dialog/BottomSheet，底层 Activity 不再充当控件来源。
- 控件树读取失败、格式错误、空树（无条件）与回读失败均返回 `blocked_stale`；纯视觉模式仍读取控件树做高风险拦截，但不注入模型上下文。
- `TestUiDumpReceiver` 仍是受 t019 约束的调试入口，不再作为 Mac 观察源。
- 验证：89 项 Python 单测、Python 语法、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T06:39:36+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t010_test_f001|minor|已修|删除恒不失败断言，改用活动窗口夹具与观察源断言|tests/unit/test_e2e_agent.py|
|t010_test_f002|minor|已修|补回读控件树失败用例，断言 `blocked_stale` 与 `changed=未知`|tests/unit/test_agent_runtime.py|
|t010_test_f003|minor|已修|补空白 dump 响应抛错用例|tests/unit/test_e2e_agent.py|
|t010_code_f001|minor|已修|`checked` 仅在 `checkable=true` 时保留，普通按钮不再提示未选中|tests/e2e/e2e_agent.py|
|t010_code_f002|minor|已修|过滤无标签且不可交互的容器节点，保留 clickable/editable/checkable|tests/e2e/e2e_agent.py|
|t010_code_f003|minor|已修|bounds 解析支持负坐标，裁切节点坐标不再偏移|tests/e2e/e2e_agent.py|
|t010_code_f004|minor|已修|`Adb.run` 把命令超时包装为 `E2EError`，观察超时进入保守阻断|tests/e2e/e2e_agent.py|
|t010_code_f005|minor|已修|回读失败复用 `_observation_block`，统一失败记录构造|scripts/agent_runtime.py|
|t010_code_f006|minor|已修|空控件树无条件阻断，不再被 `--allow-risky` 旁路；文档与行为一致|scripts/agent_runtime.py、tests/unit/test_agent_runtime.py|

### Round 2 (2026-12-02T06:52:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t010_code_f007|minor|已修|统一失败记录构造为 `_failure_record`，回读失败保留 `decision["thought"]`|scripts/agent_runtime.py、tests/unit/test_agent_runtime.py|
|t010_test_f004|minor|已修|补 `checkable=true checked=false` 断言，锁住三态语义|tests/unit/test_e2e_agent.py|
|t010_test_f005|minor|已修|观察源用例增加否定断言，排除旧广播与 `ui.json` 混入|tests/unit/test_e2e_agent.py|

### Round 3 (2026-12-02T06:58:56+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t010_code_f008|minor|已修|包名拦截与高风险界面拦截也改用 `_failure_record`，失败记录构造统一|scripts/agent_runtime.py|

### Round 4 (2026-12-02T07:03:16+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t010_code_f009|minor|已修|`_observe` 失败改用 `_observation_block`，复用同一失败元组构造|scripts/agent_runtime.py|

### Round 5 (2026-12-02T07:06:33+08:00)

Round 5 零 finding。代码与测试均 PASS，`reviewed_scope=995605b0563838b3`。

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 语法、94 项 Python 单测（新增 16 项活动窗口观察用例）、Android Debug 构建与 lint 通过，模板契约 389 通过 / 1 跳过。
- 黑盒：ADB 设备当前未连接（`adb devices` 为空），无法执行 `tests/e2e/test_testapp.py`；按 `testing.md` 用活动窗口 XML 夹具、运行时观察器与执行器替身测试替代验收。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：`test_testapp.py --only 控件`、`--only 网页` 2/2 通过，覆盖应用内对话框、底部弹窗、弹出菜单与网页 JS 弹窗的层级观察；系统权限弹窗等高风险窗口无稳定自动化入口，仍由活动窗口 XML 夹具与运行时观察器测试覆盖。
- review：第 5 轮代码与测试 review 均 PASS、零 finding，`reviewed_scope=995605b0563838b3`；`TestUiDumpReceiver` 去留由既有 t019 决策。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 活动窗口控件观察、观察失败保守阻断与纯视觉风险校验保留在 t010 worktree。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec。已更新 README 与架构的观察策略说明。
