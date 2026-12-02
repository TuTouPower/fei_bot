---
tid: "t008"
slug: "agent_action_scope"
title: "编排包名和文本输入边界"
status: "done"
branch: "t008_agent_action_scope"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "1594f90fd9e36bca742695d09276dbea1608a7a7"
spec_source_sha: "1594f90fd9e36bca742695d09276dbea1608a7a7"
depends_on: ""
conflicts_with: ""
note: "来源 p004"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先验失败。新增 8 项单测中 5 项按预期失败：精确白名单、系统界面输入前置拦截、前缀相似 open_app、ADB/HID 输入拦截。
- 白名单改为精确包名集合：测试 App、`android`、桌面、状态栏、文件选择器、权限弹窗、安装器与系统设置；移除 `com.android.*` / `com.meizu.*` 等前缀放行。实际包名按魅族 20 的 `pm list packages` 与默认桌面解析结果核对。
- `input_text` 在运行时决策阶段、执行点击前拦截；ADB 与 HID 执行器的 `input_text` 各自复核当前前台，仅测试 App 放行。
- 验证：55 项 Python 单测、Python 语法、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过。
- 评审后补强：白名单补充 GMS 文件选择器与安装器变体；抽 `_blocked_record` 复用三处阻断记录构造。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T05:29:36+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t008_code_f002|minor|已修|抽出 `_blocked_record` 供高风险、open_app 与 input_text 三处共用|scripts/agent_runtime.py|
|t008_code_f001|minor|已修|补齐 GMS 文件选择器与安装器变体并加入精确集测试|scripts/agent_runtime.py、tests/unit/test_agent_runtime.py|

### Round 2 (2026-12-02T05:34:30+08:00)

Round 2 零 finding。前轮 2 条 minor 均复核已消除，reviewed_scope=`419f460e9c54908f`。

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 语法、55 项 Python 单测（新增 8 项动作边界用例）、Android Debug 构建与 lint 通过，模板契约 389 通过 / 1 跳过。
- 黑盒：魅族 20 已连接但处于 Dozing 锁屏，无法执行 `tests/e2e/test_testapp.py`；按 `testing.md` 用离线的运行时策略测试与 ADB/HID 执行器替身测试替代验收，系统界面包名按真机 `pm list packages` 核对。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：`test_testapp.py --only 表单`、`--only 输入检测`、`--only 控件` 3/3 通过，覆盖 ADB 输入写入测试 App 表单、触摸事件落盘与对话框/通知等系统动作放行；前缀相似包与系统界面 `input_text` 拒绝无真机入口，仍由离线单测覆盖。
- review：第 2 轮代码与测试 review 均 PASS，零 finding，reviewed_scope=`419f460e9c54908f`。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 统一前台、`open_app` 与 `input_text` 的授权边界，精确包名白名单与前置输入拦截保留在 t008 worktree。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec。已更新 README 与架构边界说明。
