---
tid: "t016"
slug: "relative_hid_agent_support"
title: "相对固件与编排兼容范围"
status: "done"
branch: "t016_relative_hid_agent_support"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "9d240e6b99f1ef2746c8a1b2a868461e73b08c5a"
spec_source_sha: "9d240e6b99f1ef2746c8a1b2a868461e73b08c5a"
depends_on: ""
conflicts_with: ""
note: "来源 p012"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先红：新增模式协商与手势能力用例先红（构造参数缺失、相对/未知模式未拦截、状态读取失败未包装）。
- 实现：`HidGestures` 构造时读取 `status.mode`；仅接受 `abs`。`rel` 在发出任何手势前抛 `E2EError`，提示改用绝对构建或手动 `hid_client` 命令；未知模式与状态读取失败也给出明确错误。
- 启动路径：`execute_goal` 构造执行器即完成模式校验，成功时打印当前模式。
- 文档：根 README、固件 README 与架构边界写明相对构建不支持编排 tap/长按/swipe，手动 `move`/`scroll` 仍可用。
- 验证：245 项 Python 单测（新增模式协商与 abs 手势执行用例，原 input_text 用例显式传 `mode="abs"`）、Python 语法、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查。
- mutation：接受 rel、跳过模式探测、接受未知模式、tap 不转发，均使对应用例判红。
- 第 1 轮代码 important：模拟桥 `status` 未返回 `mode`，导致 README 的 mock e2e 入口启动即失败；已补 `"mode": "abs"` 并加用例。
- 其余修复：状态读取失败同时包装 `BridgeError`/`OSError`/`ValueError`；移除 `mode` 构造参数，模式探测不可绕过；固件 README 的 scroll 说明与支持矩阵对齐（绝对构建 vertical-only）。
- 测试补强：相对模式错误信息断言包含 `USE_ABS_MOUSE=1` 与 `hid_client`；新增 README/架构一致性用例与模拟桥 mode 用例。
- mutation：跳过状态错误包装、模拟桥缺 mode、固件 README 恢复错误说明，均判红。
- 第 2 轮修复：`mode` 非字符串（list/dict）也按未知模式拒绝，避免 `TypeError` 穿透；架构文档区分 `rel` 提示改用绝对构建与未知模式直接拒绝；文档断言锁定限制子句本身。
- mutation：还原非字符串守卫、把固件 README 改成支持 rel 手势、架构重新混淆未知模式，均判红。
- 第 3 轮测试 minor：固件 README 的 `omits tap/hold/swipe` 未入断言；已补，改成 supports 判红。
- 真机黑盒未执行：ADB 无设备；模式协商以替身覆盖。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T17:20:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t016_code_f001|important|已修|模拟桥 `status` 返回 `mode: abs`，mock e2e 启动恢复；新增用例|tests/e2e/mock_hid_bridge.py、tests/unit/test_e2e_agent.py|
|t016_code_f002|minor|已修|状态读取失败同时包装 `BridgeError`/`OSError`/`ValueError`|tests/e2e/e2e_agent.py|
|t016_code_f003|minor|已修|移除 `HidGestures(mode=...)` 旁路，构造时强制探测|tests/e2e/e2e_agent.py、tests/unit/test_e2e_agent.py|
|t016_code_f004|minor|已修|固件 README 的 scroll 说明改为跟随支持矩阵（绝对 vertical-only）|src/firmware/hid_bridge/README.md|
|t016_test_f001|minor|已修|错误信息断言锁定 `USE_ABS_MOUSE=1` 与 `hid_client` 指引|tests/unit/test_e2e_agent.py|
|t016_test_f002|minor|已修|新增 README/固件 README/架构三处模式兼容性断言|tests/unit/test_e2e_agent.py|

### Round 2 (2026-12-02T17:40:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t016_code_f005|minor|已修|`mode` 非字符串按未知模式拒绝，新增 list/dict 状态用例|tests/e2e/e2e_agent.py、tests/unit/test_e2e_agent.py|
|t016_code_f006|minor|已修|架构文档区分 `rel`（提示绝对构建）与未知模式（直接拒绝启动）|docs/blueprint/architecture.md|
|t016_test_f003|minor|已修|文档断言锁定「不编译 tap/hold/swipe」「refuses to run gestures」「未知模式直接拒绝」等限制子句|tests/unit/test_e2e_agent.py|

### Round 3 (2026-12-02T18:00:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t016_test_f004|minor|已修|固件 README 断言加入 `omits tap/hold/swipe`；改成 supports 即判红|tests/unit/test_e2e_agent.py|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：245 项 Python 单测（新增模式协商与 abs 手势用例）、Python 语法、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查通过。
- 黑盒：真机 `tests/e2e/test_testapp.py` 未执行（ADB 无设备）；模式协商与手势转发由替身覆盖。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：固件模式协商属 ESP32 与执行器行为；本机无 HID 串口或桥接配置，`test_testapp.py` 无对应用例，未运行真机 HID 探针。设备基线见 t009 全量 11/11 通过；AC 由 host 端真实 `.ino` 探针覆盖。
- review：共 4 轮。第 1 轮代码 FAIL（mock e2e 启动失败，important），修复后逐轮收敛；第 4 轮代码与测试均 PASS（`47f94e18d05c13cb`），零新增 finding，AC 全部 TICK-VALID。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 编排启动即校验固件模式：`rel`/未知模式在零手势下失败；绝对构建的 tap、长按、swipe 保持可用；文档记录支持边界。
- 遗留：相对坐标的自动校准未实现（非本 task 范围）。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec；已更新 README 与架构的模式兼容性说明。
