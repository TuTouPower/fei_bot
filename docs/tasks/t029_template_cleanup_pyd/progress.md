---
tid: "t029"
slug: "template_cleanup_pyd"
title: "模板清理器保留 Windows 原生扩展"
status: "done"
branch: "t029_template_cleanup_pyd"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "82c8b73391be6d84bdcd44bd579f9ee1746a8318"
spec_source_sha: "82c8b73391be6d84bdcd44bd579f9ee1746a8318"
depends_on: ""
conflicts_with: ""
note: "来源 p025; dropped: 修复由上游模板 61b6c11 提供并随同步 9f56cc1 进入消费仓，task 无独立实施内容；来源 p025 已按 resolved 闭环; rewound: dropped -> backlog; 撤销越权 drop：未经用户单独批准且未先验证 AC；恢复为 backlog 待用户决定收尾方式; review single -> full: 用户要求代码与测试双审阅"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 现场核实（2026-12-02）：`.repo_template/scripts/repo_cleanup.py` 的 `classify` 已是 `.pyc/.pyo`；行为测试 `test_pyd_native_extension_is_not_pycache` 已同时覆盖根目录与 `.venv/Lib/site-packages`，并断言 `.pyc` 仍命中。修复来自模板源 `61b6c11`，随同步 `9f56cc1`（manifest `502513b`）落地，本仓无实现增量。
- 测试先行（红）：把同步前 `9f56cc1^` 的 `repo_cleanup.py` 放入 `.scratch/t029_red/.repo_template/scripts/` 副本，运行同一行为测试，`classify("ext.pyd", False)` 返回 `pycache`，`1 failed`。用例能捕获原缺陷。
- 转绿：worktree 内 `pytest .repo_template/tests/test_repo_cleanup.py -q`，`31 passed`。
- AC-002 行为检查：`.scratch/t029_probe_pyo.py` 断言 `classify` 对 `.pyd` 返回 `None`、`.pyc`/`.pyo` 返回 `pycache`，并在临时 Git 仓库核对 `collect(["pycache"])` 只命中 `pkg/a.pyc`、`pkg/a.pyo`，排除 `pkg/a.pyd`；输出 `probe OK`。
- 交付仅含验证证据与 task 文档：`.repo_template/` 是模板演进资产，消费仓改动会被下次同步覆盖，故不修改模板副本。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T15:41:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t029_test_f001|minor|遗留|`.pyo` 缺正式回归断言；模板测试属上游资产，消费仓不改，探针已验证行为|p029|

代码轴 Round 1 零 finding。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`pytest .repo_template/tests/test_repo_cleanup.py -q` → 31 passed；`.scratch/t029_probe_pyo.py` → probe OK（`.pyd` 不分类，`.pyc`/`.pyo` 仍为 pycache）
- 黑盒：不适用（无设备侧与用户交互路径改动）；替代验收为上述清理器行为测试与分类探针
- review：full 级 code + test 双审阅，见 `review_code.md` / `review_test.md`（PASS）
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 模板清理器 `.pyd` 分类与行为测试已随模板同步 `9f56cc1` 落地；本 task 以验证证据闭环，未修改代码。遗留：无。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 该 task 无关联长期 spec，修复契约记录于 `task.md`
