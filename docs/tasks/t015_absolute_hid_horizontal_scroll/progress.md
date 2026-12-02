---
tid: "t015"
slug: "absolute_hid_horizontal_scroll"
title: "绝对 HID 水平滚轮反馈"
status: "done"
branch: "t015_absolute_hid_horizontal_scroll"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "1af3a8dac2eea18c44ed2b62fe8cb958be1ff6f4"
spec_source_sha: "1af3a8dac2eea18c44ed2b62fe8cb958be1ff6f4"
depends_on: ""
conflicts_with: "t012,t014"
note: "来源 p011"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先红：3 项用例先红（绝对模式纯水平仍 ok 且无报告、混合请求静默丢水平、README 无支持矩阵）；相对模式由替身记录 wheel/pan 后验证。
- 实现：绝对模式 `H != 0` 直接返回 `err scroll horizontal unsupported in absolute mode`，不发送部分滚轮报告；`H == 0` 时按垂直滚轮发报告。相对模式继续用 `mouse.move(0, 0, V, H)` 一次报告携带两分量。
- 文档：固件 README 增加按构建的滚轮支持矩阵与失败语义。
- 验证：233 项 Python 单测、Python 语法、两种鼠标模式固件编译、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查。
- mutation：绝对接受水平、仅混合时丢水平、相对丢 pan、绝对不发垂直报告，均使对应用例判红。
- 第 1 轮测试 minor：README 矩阵断言只检查错误串，已改为逐格校验 absolute/relative 两行；docstring 改为如实说明相对构建断言的是替身 `move()` 的 wheel/pan 入参；矩阵改错 mutation 判红。
- 真机黑盒未执行：ADB 无设备；滚轮行为由 host 端真实 `.ino` 报告与返回码覆盖。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T16:20:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t015_test_f001|minor|已修|README 矩阵逐格断言 absolute/relative 两行，改错即判红|tests/unit/test_firmware_scroll.py|
|t015_test_f002|minor|已修|docstring 如实区分绝对模式真实报告与相对模式替身入参|tests/unit/test_firmware_scroll.py|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：233 项 Python 单测（新增 9 项两种构建的滚轮能力用例）、Python 语法、两种鼠标模式固件编译、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查通过。
- 黑盒：真机 `tests/e2e/test_testapp.py` 未执行（ADB 无设备）；滚轮能力由 host 端真实 `.ino` 报告与返回码覆盖。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：滚轮分量与绝对/相对模式属 ESP32 固件行为；本机无 HID 串口或桥接配置，`test_testapp.py` 无对应用例，未运行真机 HID 探针。设备基线见 t009 全量 11/11 通过；AC 由 host 端真实 `.ino` 探针覆盖。
- review：共 2 轮。第 1 轮代码 PASS（0 finding）、测试 PASS（2 条 minor）；修复后第 2 轮代码与测试均 PASS（`1e9a5b11aaaae972`），零新增 finding，AC 全部 TICK-VALID。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 绝对模式仅支持垂直滚轮，含水平分量时明确失败且不发部分报告；相对模式两分量均生效；支持矩阵已入文档。
- 遗留：宿主对水平滚轮的响应依赖设备。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec；已更新固件 README 的 scroll 支持矩阵。
