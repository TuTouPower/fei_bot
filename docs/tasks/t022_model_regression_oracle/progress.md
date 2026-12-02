---
tid: "t022"
slug: "model_regression_oracle"
title: "多步回归独立验收结果"
status: "done"
branch: "t022_model_regression_oracle"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "660bb1fca37d35af0d376fc8b437ccc80ed95dfe"
spec_source_sha: "660bb1fca37d35af0d376fc8b437ccc80ed95dfe"
depends_on: ""
conflicts_with: ""
note: "来源 p018; review single -> full: 用户要求独立代码与测试双审阅"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先从回归入口接入离线设备与模型替身。旧实现 13 项失败、4 项通过，复现零动作、遗漏里程碑、表单值错误与终态错误造成的假绿。
- 用测试 App 活动窗口中的资源 ID 和原始文本校验顺序里程碑，模型结束后重读最终页。纯视觉决策仍接收截图与既有上下文。
- 用户要求代码与测试双审阅，执行期已将 review level 升为 full。
- 首轮双审发现标题子串和空回复可造成假绿。新增 3 个红测复现后，纯视觉场景改为核对 `finish.reply` 的精确标题。补测双场景汇总和设备未应用输入的情况。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T12:46:20+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t022_code_f001|important|已修|纯视觉场景核对显式回复中的精确标题|tests/e2e/run_regression.py:119|
|t022_test_f001|important|已修|覆盖错误标题、未看清与未填写回复|tests/unit/test_e2e_regression.py:214|
|t022_test_f002|important|已修|覆盖两个场景一通过一失败的聚合|tests/unit/test_e2e_regression.py:263|
|t022_test_f003|minor|已修|覆盖已下发正确文本但设备未写回|tests/unit/test_e2e_regression.py:180|

Round 2 零 finding。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 语法、269 项 Python 单测、Android Debug 构建与 lint 均通过。模板契约 389 项通过、1 项跳过。
- 黑盒：手机锁屏，真机黑盒待补跑，按真机队列另行安排。本轮按用户授权以 `pytest tests/unit/test_e2e_regression.py -q` 离线验收，两条场景共 22 项测试通过。
- 黑盒补跑尝试（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：`run_regression.py --mode all --executor adb` 两个场景均在启动共享前失败，`blocked_reason=无法点击「开始共享画面」，请确认取屏 App 在前台、已配对并启用取屏权限`。设备无障碍服务已启用并在 `dumpsys accessibility` 中绑定，但取屏 App 界面仍显示「开启取屏权限 / 开始共享画面 disabled」；未继续重试，待设备状态恢复后重跑。
- review：第 2 轮独立代码与测试审阅均 PASS，两条 AC 均复验有效。首轮 4 项 finding 已修复并复验。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 多步回归按测试 App 实际页面、表单内容和最终首页判定结果，证据不足时汇总失败原因。
- 纯视觉回归核对列表页、最终首页与显式回复中的精确标题，验收控件证据留在本地。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 当前仓库无已登记长期 spec。已更新测试 blueprint 中多步任务验收口径。
