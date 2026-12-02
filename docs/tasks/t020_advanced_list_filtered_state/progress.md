---
tid: "t020"
slug: "advanced_list_filtered_state"
title: "高级列表筛选与排序一致性"
status: "done"
branch: "t020_advanced_list_filtered_state"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "660bb1fca37d35af0d376fc8b437ccc80ed95dfe"
spec_source_sha: "660bb1fca37d35af0d376fc8b437ccc80ed95dfe"
depends_on: ""
conflicts_with: ""
note: "来源 p016; review single -> full: 用户要求代码与测试双审阅"
---

# Task 进展

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先在原实现执行 4 条 Robolectric 回归。清除筛选后恢复成交换顺序、隐藏行顺序变化、隐藏选项干扰全选和重筛文案滞后均触发断言失败。
- 拖动后按可见顺序替换全量列表中匹配筛选的位置，隐藏项保留原位置。全选按钮通过可见项勾选状态决定操作与文案，空结果显示「全选」。
- 首轮代码审阅发现同名行会使按值删除误删另一实例。先补回归复现拖动越界，再让全量列表删除与可见行同一实例。
- 按用户授权，以本地 JVM 行为测试替代锁屏设备黑盒。改动范围限 Android 测试 App，适用 Gradle 构建、lint、JVM 单测及项目 Python 门禁。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T12:41:59+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t020_code_f001|important|已修|按实例删除，回归覆盖同名行删除后拖动及清筛|src/testapp/src/main/java/com/aifei/testapp/AdvancedListAdapter.kt:84|

### Round 2 (2026-12-02T12:44:53+08:00)

Round 2 零 finding。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`assembleDebug lintDebug :app:testDebugUnitTest :testapp:testDebugUnitTest` 通过，Android JVM 共 38 项通过（含 t020 回归 5 项）。Python 语法检查通过，项目单测 249 项通过，模板契约 389 项通过、1 项跳过。
- 黑盒：魅族 20 手机锁屏，未运行 ADB 真机黑盒。按用户授权用 Robolectric 离线验收，覆盖重筛与清筛后的排序、隐藏行顺序、可见项全选与取消、手动勾选、重筛和空结果文案。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：`test_testapp.py --only 高级列表` 1/1 通过，真机覆盖搜索、多选、长按与滑动删除；重筛/清筛后的排序、隐藏行顺序、全选与空结果文案由 t020 的 Robolectric 用例覆盖。
- review：代码与测试独立审阅 Round 2 PASS，两条 AC 均复验通过。首轮同名行阻断已修复。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 高级列表保留跨筛选的拖动结果，全选按钮随可见勾选状态更新。

### 长期文档闭环

- specs_index: not_applicable: 仓库无已登记长期 spec，此次修复契约记录于 t020。
