---
tid: "t045"
slug: "encrypted_agent_storage"
title: "端侧加密存储、迁移与可恢复备份"
status: "done"
branch: "t045_encrypted_agent_storage"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "fe71c6b6ece1204242c4262b8f62eda3c879f7a6"
spec_source_sha: "fe71c6b6ece1204242c4262b8f62eda3c879f7a6"
depends_on: ""
conflicts_with: ""
note: "来源全仓开发铁律审阅，问题 7,12,22–28,36,40,45,46"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 对应审阅编号 7、12、22–28、36、40、45、46。端侧配置和记录采用设备密钥保护的快照。唤醒词由固件 NVS 持久化，截图留在内存。
- 迁移先严格解析旧配置、记录、偏好与配对。密文候选验证后提交，已提交快照回读并同步目录后才清理旧字段。用独立口令导出恢复文件。恢复校验失败时保留当前状态。
- 首轮红灯复现明文落盘、成功迁移后仍保留旧值、损坏历史和偏好可被覆盖。新增测试覆盖真实加密文件、认证失败、迁移、备份拒绝与恢复。
- 旧存储测试整体移除按单个明文/密钥键依赖的断言方法。内存截图没有落盘端，移除两条过期文件清理测试。旧唤醒词双写契约的主机和设置测试整体替换，板上权威、急停和任务阻断状态分别验证。保存切换至 IO 线程后，用已完成保存并重新打开的测试替换依赖同步保存的用例。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T14:00:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|

无 finding 时写“Round N 零 finding”。

Round 1 零 finding。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：4 条 AC 均通过本地自动检查
- 测试：Python 456 通过。Android App 196、测试 App 19 通过，Debug 构建和 lint、测试 App Release 清单合并通过。模板契约 393 通过、1 跳过。
- 黑盒：按备份设置页按钮执行文件导出、实际回读、错口令阻断和恢复，Robolectric 通过。项目设备门禁已执行，ADB 可达但设备锁屏，11 项进入靶场超时，按设备不可用分支完成软件门禁，整批真机门禁待解锁复跑。
- review：独立代码与测试复审均 PASS，4 项 AC 各自复验，scope fe3bbdb0aa15b3c3。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 端侧加密状态、旧布局迁移、备份导出和恢复接入生产入口。板载唤醒词不再与手机配置双写。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本项实现既有长期规格，用户要求原文件逐字保留。
