---
tid: "t024"
slug: "device_regression_empty_filter"
title: "设备回归拒绝空筛选结果"
status: "done"
branch: "t024_device_regression_empty_filter"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "660bb1fca37d35af0d376fc8b437ccc80ed95dfe"
spec_source_sha: "660bb1fca37d35af0d376fc8b437ccc80ed95dfe"
depends_on: ""
conflicts_with: ""
note: "来源 p020; review single -> full: 用户要求独立代码和测试双审阅"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 实现前 3 个离线 CLI 用例按预期失败，确认零匹配退出成功且缺少数量汇总。
- CLI 解析后先筛出用例。零匹配通过 argparse 报错并退出 2，在 ADB 初始化前返回。有匹配时逐项执行，汇总选中、执行、通过、失败，失败时退出 1。
- 5 个专项离线用例覆盖零匹配无 ADB、单项通过、无筛选和空字符串筛选的混合结果、用例启动失败。实际 CLI 零匹配退出 2，标准输出为空，标准错误说明无匹配。
- 按用户要求升级为 full，代码与测试独立评审。保留来源 p020 原样。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T12:46:40+08:00)

Round 1 零 finding。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：两项 AC 均满足。
- 测试：Python 语法、254 项 Python 单测、Android Debug 构建和 lint 通过。模板契约 389 通过、1 跳过。
- 黑盒：魅族 20 锁屏，真机回归未执行。按用户授权用实际零匹配 CLI 调用和隔离 ADB 的 CLI 测试离线验收。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：`test_testapp.py --only 高级列表` 1/1 通过，真机搜索/多选/长按/滑动删除链路正常；零匹配筛选结果的空态断言由离线 CLI 与隔离 ADB 测试覆盖。
- review：独立代码与测试评审 Round 1 均 PASS，0 条 finding，两项 AC 均由两位 reviewer 独立复验。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 设备回归 CLI 拒绝零匹配并输出数量汇总。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec。已更新设备回归测试说明。
