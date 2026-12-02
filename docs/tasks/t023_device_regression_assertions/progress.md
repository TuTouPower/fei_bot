---
tid: "t023"
slug: "device_regression_assertions"
title: "确定性设备回归行为断言"
status: "done"
branch: "t023_device_regression_assertions"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "660bb1fca37d35af0d376fc8b437ccc80ed95dfe"
spec_source_sha: "660bb1fca37d35af0d376fc8b437ccc80ed95dfe"
depends_on: ""
conflicts_with: ""
note: "来源 p019; review single -> full: 用户明确要求代码与测试双审阅"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 新增离线 ADB 控件树替身并先跑旧实现。基线为 8 失败、1 通过，其中网页按钮缺失仍被旧脚本报告为 PASS。实现后 9 项全部通过。
- 视频与音频等待播放器完成回调。画廊通过滑动结束后发布的当前页码复验换页。相机与普通列表的确定性覆盖仅为首页入口检查。
- Round 1 发现播放器错误可冒充正常完成，以及覆盖分辨率下纵向手势越界。追加 3 项离线用例，先复现播放错误只报超时和媒体控件因手势越界而无法找到。修复后 12 项全部通过。
- 用户确认手机锁屏，以离线测试替代本次真机黑盒。来源 p019 文件和状态按 task 契约保留。
- Round 2 测试 review 指出 `domain.md` 与 `handoff.md` 仍保留「11 类能力逐项覆盖」承诺。撤回 AC 后同步全部文档覆盖范围，重跑离线用例 12 项通过，再重新打勾并送 Round 3 双审阅。
- 集成前核对 main 上已合入的 t024 把 `Suite.run(only)` 改为 `run(cases)`。离线用例按签名选择调用形态，同时保留 `Suite.run` 的分派与失败聚合覆盖；用合并后版本模拟验证，离线 12 项通过。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T12:46:20+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t023_code_f001|important|已修|处理播放器错误并发布独立失败状态|src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt|
|t023_code_f002|important|已修|按可见 ScrollView 边界生成纵向手势|tests/e2e/test_testapp.py|
|t023_test_f001|important|已修|离线用例验证音频与视频错误诊断|tests/unit/test_device_regression_assertions.py|

### Round 2 (2026-12-02T13:06:23+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t023_test_f002|important|已修|domain.md 与 handoff.md 同步为实际断言范围，仅保留网页弹窗、媒体完成、画廊换页、高级列表与首页入口可见性|docs/blueprint/domain.md、docs/handoff.md|

### Round 3 (2026-12-02T13:19:44+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t023_test_f003|minor|已修|离线用例按 `Suite.run` 参数形态适配旧 `only` 与 t024 的 `cases`，恢复 `Suite.run` 分派及失败聚合覆盖，并在实施笔记记录归因|tests/unit/test_device_regression_assertions.py|

### Round 4 (2026-12-02T13:31:47+08:00)

代码与测试双轨均无新增 finding，两份报告 verdict 均为 PASS，reviewed_scope 均为 `693b21b10094568f`。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：离线专项 12 项通过，单元测试 261 项通过；按合并 main 后版本模拟跑单元测试 286 项、离线专项 12 项通过。Python 语法、Android Debug 构建和 lint 通过，模板契约 389 项通过、1 项按项目验证策略跳过。
- 黑盒：手机锁屏，真机黑盒未执行。按用户授权，以离线控件树测试验收网页弹窗、播放器完成与失败状态、画廊换页及滚动坐标。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：`test_testapp.py --only 网页`、`--only 视频` 2/2 通过，真机覆盖网页弹窗、播放器完成回调与画廊换页；失败状态与滚动坐标断言由离线控件树测试覆盖。
- review：代码 Round 3 与测试 Round 4 均 PASS，finding 全部处置，review scope 与最终交付内容一致（`review_code.md` / `review_test.md`）。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 弹窗按钮、弹窗结果或画廊缺失时判败，横滑后必须确认当前为第 2 页。视频和音频均须实际播放完成，播放错误报告明确失败。
- README 与测试蓝图记录相机和普通列表的确定性覆盖范围为首页入口可见。

### 长期文档闭环

- specs_index: not_applicable: 本次修复契约记录于 t023，未关联长期 spec。
