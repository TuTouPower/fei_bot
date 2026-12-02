---
tid: "t013"
slug: "relative_hid_move_budget"
title: "相对 HID 移动执行预算"
status: "done"
branch: "t013_relative_hid_move_budget"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "208f30ec9e3dd3dbe58cbab072531c3741daa3f9"
spec_source_sha: "208f30ec9e3dd3dbe58cbab072531c3741daa3f9"
depends_on: ""
conflicts_with: "t012"
note: "来源 p009"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先红：新增相对构建用例 8 项，其中 6 项在实现前失败（超预算未拒绝、边界未拒绝、flick 仍按下、断链未止损、后续会话断言不成立）。
- 扩展 host shim：相对构建可编译；鼠标替身记录 move/press/release，客户端替身可按假时钟断链，报告可注入单次耗时。
- 实现：`REL_MOVE_BUDGET_MS=1500`（8 ms/报告），按 `ceil(max(|dx|,|dy|)/step)` 预估，超预算在发报告前返回 `err move/flick exceeds budget`；循环内再按墙钟检查预算。
- 断链：`movePaced` 每步检查 `client.connected()`，中断返回 `MOVE_ABORTED`；move/flick 调用 `releaseAll()` 后返回 `err disconnected`，flick 不会留下按下的左键；新连接重置会话后可继续执行。
- 验证：204 项 Python 单测、Python 语法、两种鼠标模式固件编译、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查。
- mutation：删除预估校验、预算改 5000、删除断链检查、删除 flick 中断释放、屏蔽循环内预算检查，均使对应用例判红。
- 第 1 轮 review 后修复：flick 在按下前检查会话；预检与循环内 step 均先 clamp；预算常量改 `uint32_t`；README 补齐运行期超预算与断链错误。
- 测试补强：移动中断断言 `releaseAll`、Consumer/键盘释放与 `err disconnected` 回复；新增成功 flick 路径与「断链后 flick 不按下」场景；鼠标替身记录按键编号（press:1 / release:255）。
- 复验：204 项单测；删除 flick 预检、成功释放、中断 `releaseAll` 的 mutation 均判红。
- 真机黑盒未执行：ADB 无设备；相对移动行为由 host 端编译真实 `.ino` 的固定时钟探针覆盖。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T13:10:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t013_code_f001|minor|已修|flick 在按下左键前检查 `client.connected()`，断链直接回 `err disconnected`|src/firmware/hid_bridge/hid_bridge.ino|
|t013_code_f002|minor|已修|调用方先 clamp step 再做预算预检；`movePaced` 保留内部 clamp 与预检作为防御|src/firmware/hid_bridge/hid_bridge.ino|
|t013_code_f003|minor|已修|预算常量改为 `uint32_t`，比较显式转换|src/firmware/hid_bridge/hid_bridge.ino|
|t013_code_f004|minor|已修|README 写明运行期超预算与断链的 `err` 回复|src/firmware/hid_bridge/README.md|
|t013_test_f001|minor|已修|move 中断断言 `releaseAll`（鼠标释放、Consumer/键盘释放计数）|tests/unit/test_firmware_relative_move.py|
|t013_test_f002|minor|已修|新增预算内 flick 成功路径；删除成功释放的 mutation 判红|tests/unit/test_firmware_relative_move.py|
|t013_test_f003|minor|已修|鼠标替身记录按键编号，区分左键与全释放|tests/unit/firmware_stubs/USBHIDMouse.h|
|t013_test_f004|minor|已修|中断场景断言完整回复序列含 `err disconnected`|tests/unit/test_firmware_relative_move.py|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：204 项 Python 单测（新增 8 项相对构建预算/中断用例）、Python 语法、两种鼠标模式固件编译、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查通过。
- 黑盒：真机 `tests/e2e/test_testapp.py` 未执行（ADB 无设备）；相对移动预算与断链释放由 host 端真实 `.ino` 探针覆盖。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：相对移动预算与断链释放属 ESP32 固件行为；本机无 HID 串口或桥接配置，`test_testapp.py` 无对应用例，未运行真机 HID 探针。设备基线见 t009 全量 11/11 通过；AC 由 host 端真实 `.ino` 探针覆盖。
- review：共 2 轮。第 1 轮代码与测试均 PASS（各 4 条 minor），修复后第 2 轮均 PASS（`a1f4c942fdd42d47`），零新增 finding，AC 全部 TICK-VALID。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 相对 move/flick 受 1500 ms 执行预算约束，超限显式失败且不产生移动报告；断链时停止推进并释放已按下输入，新会话可继续。
- 遗留：真机 USB HID 物理表现依赖设备恢复。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec；已更新固件 README 的相对移动预算与失败条件。
