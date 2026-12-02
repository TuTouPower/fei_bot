---
tid: "t017"
slug: "hid_cli_raw_dispatch"
title: "修复 HID raw 子命令分发"
status: "done"
branch: "t017_hid_cli_raw_dispatch"
worktree: ""
review_level: "single"
review_limit: "5"
verify_limit: "5"
diff_anchor: "265b67452580fd97416710e1afa96c52558043db"
spec_source_sha: "265b67452580fd97416710e1afa96c52558043db"
depends_on: ""
conflicts_with: ""
note: "来源 p013"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先红：4 项 CLI 用例先红（raw 带空格、正文与 `status` 同名、内部空白保真、README 示例可解析）。
- 根因修复：raw 位置参数改名 `raw_text`，不再覆盖子解析器 `dest=command`；分派仍按 `args.command == "raw"`，发送 `args.raw_text` 一次。
- 文档：固件 README 把未注册的 `--raw "..."` 改为可执行的 `python3 scripts/hid_client.py raw "..."` 并给出示例。
- 验证：249 项 Python 单测（新增 4 项 raw 分派与文档用例）、Python 语法、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查。
- mutation：位置参数改回 `command`、发送 `args.command`、README 恢复 `--raw`，均使对应用例判红。
- 第 1 轮 review minor：README 用例硬编码 argv，未绑定示例正文；已改为正则提取 README 中的具体 raw 示例并交给真实 parser；示例去引号或删除即判红。
- 真机黑盒未执行：ADB 无设备；CLI 分派与发送由本地 TCP 替身覆盖。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T19:00:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t017_gen_f001|minor|已修|README 用例正则提取具体示例正文并交给 parser；去引号或删除示例判红|tests/unit/test_hid_client.py|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：249 项 Python 单测（新增 4 项 raw 分派与 README 用例）、Python 语法、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查通过。
- 黑盒：真机 `tests/e2e/test_testapp.py` 未执行（ADB 无设备）；CLI 分派与发送由本地 TCP 替身覆盖。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：raw 分派与固件 README 示例属 CLI/固件行为；本机无 HID 串口或桥接配置，`test_testapp.py` 无对应用例，未运行真机 HID 探针。设备基线见 t009 全量 11/11 通过；AC 由 host 端真实 `.ino` 探针覆盖。
- review：single 级共 2 轮。第 1 轮 PASS（1 条 minor），修复后第 2 轮 PASS（`cb94d59c5de385ae`），零新增 finding，AC 全部 TICK-VALID。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- `hid_client.py raw` 按原文仅发送一次，正文与子命令同名也不改道；README 示例可直接执行。
- 遗留：无。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec；已更新固件 README 的 raw 示例。
