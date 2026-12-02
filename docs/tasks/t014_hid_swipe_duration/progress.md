---
tid: "t014"
slug: "hid_swipe_duration"
title: "绝对 HID 滑动时长"
status: "done"
branch: "t014_hid_swipe_duration"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "fb01e04c6b6f81a19af659d756cc88dd220e1057"
spec_source_sha: "fb01e04c6b6f81a19af659d756cc88dd220e1057"
depends_on: ""
conflicts_with: "t012"
note: "来源 p010"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先红：新增 10 项绝对 swipe 用例，4 项先红（2000/300/100/1500 ms 的实际按住时长明显短于请求；2000 ms 长距离碰巧接近）。
- 实现：swipe 报告数按最小步长 64 估算并限制在 250 以内，零距离固定 1 次报告；每个报告按 `started + duration * i / reports` 的目标时间戳补延迟，按下至释放等于请求时长。
- 终点：最后一次移动使用整数插值终值 `x2/y2`，随后 `mouse.release`；按键与坐标均由真实 `AbsMouse` 报告路径产生。
- 验证：224 项 Python 单测、Python 语法、两种鼠标模式固件编译、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查。
- mutation：固定 8 ms 节奏、删除最终释放、终点 off-by-one、零距离不保持，均使对应用例判红。
- 第 1 轮 review 后修复：删除失去调用方的 `glideTo`；报告数复用 `moveReports` 取整；补「移动必须发生在按住期间」断言，释放只在 press 之后统计，末条报告必须为释放。
- 第 3 轮代码 important：报告数只由距离决定，1ms/报告的 HID 发送耗时会拉长手势；已按 `duration/2ms` 限制报告数，并新增 `32767/100ms + 1ms 报告耗时` 场景。
- 第 4 轮测试 minor：中点断言已改用释放时刻；并补平均报告间隔 ≥1.8ms，钉住 2ms 报告下限（改 1ms 会判红）。
- Round 2 处置表中两条非标准 `t014_hint_*` id 已删除，`review-status` 可正常解析。
- 第 2 轮测试 minor：`released[-1] is reports[-1]` 仍恒真；已在 helper 中断言释放必须是最后一条报告。
- 测试再补强：注入 5 ms/报告的 HID 发送耗时，验证截止时间补偿（固定节奏会超时）；长距离场景要求按住期间前半段与后半段都有中间坐标。
- mutation 复核：「先移动后长按」、删除释放、固定节奏无补偿、移动集中在后半段、释放后继续发报告，均判红。
- 真机黑盒未执行：ADB 无设备；时长与坐标由 host 端真实 `.ino` 报告时间轴覆盖。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T14:20:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t014_code_f001|minor|已修|删除无调用方的 `AbsMouse::glideTo`，保留步长上限常量|src/firmware/hid_bridge/abs_mouse.h|
|t014_code_f002|minor|已修|报告数复用 `moveReports` 的取整逻辑|src/firmware/hid_bridge/hid_bridge.ino|
|t014_test_f001|minor|已修|新增按住期间移动报告断言（区间内全为按下、存在中间坐标）|tests/unit/test_firmware_swipe.py|
|t014_test_f002|minor|已修|释放只统计 press 之后，末条报告必须为释放；移除恒真等值断言|tests/unit/test_firmware_swipe.py|

### Round 4 (2026-12-02T15:20:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t014_test_f005|minor|已修|按住中点改用释放报告时刻归一化；前半个时长完成全部位移的 mutation 判红|tests/unit/test_firmware_swipe.py|

### Round 3 (2026-12-02T15:00:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t014_code_f003|important|已修|报告数同时受 `duration / 2ms` 约束，避免 1ms HID 发送耗时把 100ms 手势拉到 251ms；新增最坏组合场景并注入 1ms/报告|src/firmware/hid_bridge/hid_bridge.ino、tests/unit/test_firmware_swipe.py|
|t014_test_f004|minor|已修|新增时间维度进度断言：按住中点时位移进度需在半程附近；集中移动 mutation 判红|tests/unit/test_firmware_swipe.py|

### Round 2 (2026-12-02T14:40:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t014_test_f003|minor|已修|`press_and_release` 中断言释放索引必须等于末条报告索引，删除恒真等值断言|tests/unit/test_firmware_swipe.py|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：224 项 Python 单测（新增 10 项绝对 swipe 时长/终点用例）、Python 语法、两种鼠标模式固件编译、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查通过。
- 黑盒：真机 `tests/e2e/test_testapp.py` 未执行（ADB 无设备）；swipe 时长与终点由 host 端真实 `.ino` 报告时间轴覆盖。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：滑动时长与终点属 ESP32 固件行为；本机无 HID 串口或桥接配置，`test_testapp.py` 无对应用例，未运行真机 HID 探针。设备基线见 t009 全量 11/11 通过；AC 由 host 端真实 `.ino` 探针覆盖。
- review：共 5 轮。第 1–4 轮各有 minor/important 被发现并修复；第 5 轮代码与测试均 PASS（`fdce3d540ef841c4`），零新增 finding，AC 全部 TICK-VALID。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 绝对 swipe 按下至释放间隔等于请求时长（含零距离），终点精确并最终释放左键。
- 遗留：真机手势识别依赖设备恢复。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec；已更新固件 README 的 swipe 时长语义。
