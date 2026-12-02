---
tid: "t032"
slug: "rel_mouse_auto_move"
title: "相对鼠标模式支持自动移动与目标手势"
status: "done"
branch: "t032_rel_mouse_auto_move"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "ae6e8a3fe4494763f8884de770d8b8cdf85009dd"
spec_source_sha: "ae6e8a3fe4494763f8884de770d8b8cdf85009dd"
depends_on: ""
conflicts_with: ""
note: ""
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-02T21:56:15+08:00，完成 `UNVERIFIED-SPIKE` 真机实验（魅族 20 `1080x2400` / `density=450` / `Pointer Speed: 0` + 已烧录 BLE HID 固件）。确认：`1)` 固件 `home` 以 `delay(2)` 连发 50 份报告会溢出 BLE 通知队列（0/10 成功，另案登记 pending），Mac 侧改用两次 `move -656 -656 40` 可稳定从屏幕右下角归零至 `(0, 0)`；`2)` 轴向分离 `step=4`（`move dx 0 4` 后 `move 0 dy 4`）与对角 `step=2` 处于线性区（增益 `2.04167 px/count`），单次跨区点击 `(200,500)`、`(540,750)`、`(900,1050)` 误差 `<= 1.04 px`，连续 5 步增量移动误差 `<= 1.8 px`；`3)` 实测首页点击表单按钮与 `TestTabsActivity` 左滑切页均准确生效。开始 TDD 实施。
- 2026-12-02T22:10:20+08:00，完成 `scripts/hid_client.py` 中 `RelativePointer` 与 CLI `tap`/`swipe`/`hold` 的相对模式自动移动支持，以及 `tests/e2e/e2e_agent.py` 中 `HidGestures` 的 `rel` 模式支持，并同步更新 `README.md`、`src/firmware/hid_bridge/README.md` 与 `docs/blueprint/architecture.md`。因 `t032` 取代了 `t016`“拒绝 `rel` 模式”的旧语义，按 TDD 规范整体删除两条失效旧测试（`test_hid_gestures_relative_mode_fails_before_any_gesture`、`test_mode_compatibility_is_documented_in_readmes_and_architecture`），新增 10 项覆盖 `rel` 模式移动、分块、钳位、校准超限、断链释放、CLI 调度与 `input_text` 聚焦点击的测试；已先红后绿并全部通过。另将固件 `home` BLE 连发溢出登记为 [`p031`](../../pending/p031_ble_home_notify_overflow.md)。真机验证在魅族 20 + BLE 固件上实测 CLI `tap`/`type`/`swipe`/`hold` 全部命中，且 `AgentRuntime` + `WorkBuddyClient` + `HidGestures(rel)` 4 步完成「点击打开表单 → 聚焦姓名框 → 输入 `Fei99` → 结束」；全套 `test_cmd` 与 `blackbox_verify`（11/11）均通过。
- 2026-12-02T22:16:30+08:00，主动修复 Round 1 代码评审提出的 4 条 minor finding（提取 `_dispatch_gesture`/`_run_cli_command` 降低 `main` 圈复杂度、将 `press` 纳入 `try` 使失败重置 `_cursor_counts`、`_calibrate` 亚步长提前退出改 `break` 以执行最终容差校验、校验 `status` 为 `dict`），并补充对应单测（共 362 项单测），准备重跑全套门禁与 Round 2 review。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T22:14:21+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t032_code_f001|minor|已修|提取 `_dispatch_gesture` 与 `_run_cli_command` 并以表驱动处理无参命令，降低 `main` 圈复杂度|scripts/hid_client.py:398-446|
|t032_code_f002|minor|已修|将 `press` 纳入 `hold`/`swipe` 的 `try` 块，失败时重置 `_cursor_counts = None` 且未按下时不误发 `release`|scripts/hid_client.py:313-348|
|t032_code_f003|minor|已修|`_calibrate` 在 `cdx == 0 and cdy == 0` 时改为 `break`，确保仍执行最终容差校验|scripts/hid_client.py:277-284|
|t032_code_f004|minor|已修|`_dispatch_gesture` 增加 `isinstance(status, dict)` 守卫，非字典回复明确报未知模式错误|scripts/hid_client.py:406-416|

### Round 2 (2026-12-02T22:25:14+08:00)

Round 2 零 finding

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足，Round 2 独立 review 双 PASS
- 测试：Python 语法、362 项单测（含新增相对鼠标 `RelativePointer`、CLI `tap`/`swipe`/`hold` 及 `HidGestures` `rel` 模式 11 项测试）、Android JVM 单测与 Debug 构建/lint、模板契约 393 通过 / 1 跳过。
- 黑盒：魅族 20 确定性黑盒回归 `test_testapp.py` 11/11 通过；魅族 20 + 独立 BLE HID 板子实测 `hid_client.py` `tap`/`type`/`swipe`/`hold` 与 `AgentRuntime` 4 步完成「打开表单并输入 `Fei99`」均准确命中。
- review：code 与 test 双路 Round 2 均 PASS，Round 1 的 4 条 minor finding 已全部修复验证，Round 2 零新 finding，5 条 AC 均为 TICK-VALID。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 在不改变蓝牙普通键鼠固件交互形态的前提下，为 `scripts/hid_client.py` 与 `tests/e2e/e2e_agent.py` 新增相对鼠标自动移动与目标手势支持（`RelativePointer`），可自动归零、追踪坐标、按线性步长分块移动到目标点再执行点击/长按/滑动；将固件 `home` BLE 连发溢出另案登记为 [`p031`](../../pending/p031_ble_home_notify_overflow.md)。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec；已更新 `README.md`、`src/firmware/hid_bridge/README.md` 与 `docs/blueprint/architecture.md`，并登记 `p031`。
