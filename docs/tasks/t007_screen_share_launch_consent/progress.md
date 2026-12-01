---
tid: "t007"
slug: "screen_share_launch_consent"
title: "取屏启动与共享授权"
status: "done"
branch: "t007_screen_share_launch_consent"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "7b592a4c001754b3d009a7cfa264b6dca245abd9"
spec_source_sha: "7b592a4c001754b3d009a7cfa264b6dca245abd9"
depends_on: ""
conflicts_with: ""
note: "来源 p003"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先验失败。ADB 启动替身测试 5 项按预期失败。使用实际 MainActivity 和共享服务的 JVM 生命周期测试 3 项按预期失败，分别覆盖外部冷启动、停止后重入和取屏服务晚到。
- 移除公开入口和就绪回调中的自动启动。Manifest 保留 NFC、USB 和唤醒链接入口。用户按开始按钮才授权本次共享，通知权限继续由显式启动触发。
- 已授权的 ADB 回归通过取屏 App 前台页面上的可用按钮开始共享。已经共享时保持会话，控件缺失或前台变化时拒绝点击。
- 验证覆盖外部及配件冷启动、重入、Activity 重建、服务及配对延迟就绪，另验证手动开始及停止。配对夹具只含公共证书，Token 由测试随机生成。
- 来源 p003 按用户要求保留原文件状态。
- ADB 启动路径改为打开取屏 App 后读取前台界面并点击「开始共享画面」，控件不可用或前台变化时拒绝点击。`start_sharing` 单测覆盖控件状态与前台校验。
- 测试类按项目测试文件命名惯例改为 `SharingLaunchTest.kt`。
- 魅族 20 连接但处于 Dozing 锁屏，真机回归未执行，按 `testing.md` 用离线门禁替代验收。
- 评审后补强测试：记录共享状态发射序列，断言未授权路径全程不出现 `sharing=true`；导入配对用例改为等待文件读取完成再断言；ADB dump 命令增加内容断言。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round N (YYYY-MM-DDThh:mm:ss+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t000_code_f001|critical/important/minor|已修/遗留/撤回|一句话|文件:行 / pNNN / tid|

无 finding 时写“Round N 零 finding”。

### Round 1 (2026-12-02T04:52:55+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t007_code_f001|minor|已修|交接记录与实现矛盾，改为用户点按钮后共享|docs/handoff.md:11|
|t007_test_f001|minor|已修|记录状态发射序列，断言未授权路径全程无 `sharing=true`，并补按钮文案断言|src/app/src/test/java/com/aifei/agent/ui/SharingLaunchTest.kt|
|t007_test_f002|minor|已修|等待文件读取完成信号，超时改为 10 秒有界等待|src/app/src/test/java/com/aifei/agent/ui/SharingLaunchTest.kt|
|t007_test_f003|minor|已修|新增 dump 命令包含 `uiautomator dump` 与 `cat` 的断言|tests/unit/test_sharing_start.py:20|

### Round 2 (2026-12-02T05:01:45+08:00)

Round 2 零 finding。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 语法、47 项 Python 单测（含 9 项 `start_sharing` 用例）、14 项 Android JVM 测试（含 4 项 `SharingLaunchTest`）、Android Debug 构建与 lint 通过，模板契约 389 通过 / 1 跳过。
- 黑盒：魅族 20 已连接但处于 Dozing 锁屏，无法执行 `tests/e2e/test_testapp.py`；按 `testing.md` 用离线的 JVM 生命周期测试、Python 单测与构建/lint 替代验收，ADB 授权点击路径由单测覆盖控件状态与前台校验。
- review：第 2 轮代码与测试 review 均 PASS，零 finding，reviewed_scope=`29c12f954b929e5c`。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 共享授权修复、测试和文档保留在 t007 worktree。来源 p003 按用户要求不闭环，保持原内容与状态。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec。已更新 README、架构和领域说明。
