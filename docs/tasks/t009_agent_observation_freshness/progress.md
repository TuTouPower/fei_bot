---
tid: "t009"
slug: "agent_observation_freshness"
title: "编排动作前观察及执行后回读时序"
status: "done"
branch: "t009_agent_observation_freshness"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "22dab4fdffbd3fa7b5eec42bdcf7e3b423c02957"
spec_source_sha: "22dab4fdffbd3fa7b5eec42bdcf7e3b423c02957"
depends_on: ""
conflicts_with: "t008"
note: "来源 p005"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先验失败。新增 7 项运行时测试先红：前台切换、锁屏、旋转/几何变化、分段输入复核、动作后无新鲜帧、恢复前前台变化、恢复后无新鲜帧；帧新鲜度函数与转发用例在实现前亦无法通过。
- 新增 `UiObservation` 快照，决策后与恢复动作前重新读取前台、锁屏和屏幕几何，与观察时不同则丢弃旧动作并返回 `blocked_stale`。
- 分段输入在点击与文本发送之间再复核一次；回读以动作完成时刻为水位，`wait_frame` 只接受该时刻之后到达接收端的新帧，超时报失败而不使用旧帧。
- 验证：68 项 Python 单测、Python 语法、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过。
- 评审后补强：`wait_frame` 新鲜度循环补端到端单测；观察器缺少 `ui_state()` 时 fail-closed；`Adb` 焦点、锁屏与尺寸解析抽为共用 helper；恢复复核通过后才标记 `recovery_triggered`；有意不测中明确回读以到达接收端时刻为可证明边界。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T05:55:21+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t009_test_f001|minor|已修|补 `wait_frame` 调用链测试：动作前帧被跳过、只剩陈旧帧时超时失败|tests/unit/test_e2e_agent.py|
|t009_code_f001|minor|已修|删除 `_stale_step` 薄包装，直接构造阻断记录|scripts/agent_runtime.py|
|t009_code_f002|minor|已修|观察器缺少 `ui_state()` 时抛错，不再伪造已解锁与旧帧几何|scripts/agent_runtime.py、tests/unit/test_agent_runtime.py|
|t009_code_f003|minor|已修|抽取焦点、锁屏与尺寸解析，`ui_state`/`is_unlocked`/`current_package` 共用|tests/e2e/e2e_agent.py|
|t009_code_f004|minor|已修|恢复复核通过后才标记 `recovery_triggered`；仅 back 分支复核，措辞改为观察过期|scripts/agent_runtime.py|
|t009_code_f005|minor|已修|按可证明边界收口：有意不测与架构说明帧到达接收端时刻|docs/tasks/t009_agent_observation_freshness/task.md、docs/blueprint/architecture.md|

### Round 2 (2026-12-02T06:02:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t009_test_f002|minor|已修|补恢复路径回读水位用例，断言 `not_before` 不早于 back 下发时刻|tests/unit/test_agent_runtime.py|

### Round 2 代码轴补充 (2026-12-02T06:06:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t009_code_f006|minor|已修|`Adb.ui_state` 解析缺字段时抛错；运行时把观察失败转为 `blocked_stale`，不再静默降级|tests/e2e/e2e_agent.py、scripts/agent_runtime.py|
|t009_code_f007|minor|已修|拆分 `_observe`/`_decision_gate`/`_execute_and_readback`，降低 `step` 圈复杂度|scripts/agent_runtime.py|

### Round 3 (2026-12-02T06:12:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t009_test_f003|minor|已修|fail-closed 用例参数化覆盖缺 wakefulness、缺 keyguard、缺尺寸与非法值|tests/unit/test_e2e_agent.py|
|t009_code_f008|minor|已修|恢复计数在 back 成功下发后才递增，stale 拦截时保持 0|scripts/agent_runtime.py、tests/unit/test_agent_runtime.py|
|t009_code_f009|minor|已修|`_parse_unlocked` 无法解析时返回 `None`，`ui_state` 抛错而不再退化为恒等比较|tests/e2e/e2e_agent.py|

### Round 4 (2026-12-02T06:16:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t009_test_f004|minor|已修|补 observer `ui_state()` 抛错转 `blocked_stale` 的运行时用例|tests/unit/test_agent_runtime.py|
|t009_code_f010|minor|已修|恢复 warning 移到动作成功后；被 stale 拦截时记录专用日志|scripts/agent_runtime.py|

### Round 5 (2026-12-02T06:21:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t009_test_f005|minor|遗留|断言只锁错误前缀，底层错误详情未覆盖；review 轮次已达上限，转待办|p027|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 语法、78 项 Python 单测（新增 23 项观察时序与帧新鲜度用例）、Android Debug 构建与 lint 通过，模板契约 389 通过 / 1 跳过。
- 黑盒：魅族 20 已连接但处于 Dozing 锁屏，无法执行 `tests/e2e/test_testapp.py`；按 `testing.md` 用可控观察器、帧源与执行器的离线时序测试替代验收。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：`test_testapp.py` 全量 11/11 通过（含表单、输入检测、控件与弹窗、网页弹窗），验证真机观察与回读链路可用；动作前新鲜度复核属 agent 时序，无对应真机入口，仍由离线时序测试覆盖。
- review：第 5 轮代码与测试 review 均 PASS，`reviewed_scope=0505bb13cb13e6b3`；f005 转 p027 跟踪。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 动作与恢复前的观察复核、分段输入发送前复核、动作后新帧回读的水位约束保留在 t009 worktree。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec。已更新 README 与架构的时序说明。
