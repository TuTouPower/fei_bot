---
tid: "t040"
slug: "ble_abs_touch_hid_fallback"
title: "蓝牙无线绝对触控坐标直点与相对鼠标自动降级"
status: "done"
branch: "t040_ble_abs_touch_hid_fallback"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "0d6cf2e0e398dde664dba36a4b6164f3432470a7"
spec_source_sha: "0d6cf2e0e398dde664dba36a4b6164f3432470a7"
depends_on: "t039,t043"
conflicts_with: ""
note: "无线体验升级：优先蓝牙绝对坐标直点，不支持机型自动回退相对鼠标"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 接续 Neon 会话 c7d3afc5-f35e-46c6-8221-b7e1782db391 的 attempt 1。保留现有实现、TDD 验证、固件烧录及真机数据，严格 preflight 通过。

- 原会话工具回执 774 记录合一固件编译和刷写校验。回执 826 记录全量门禁退出码 0（Python 441 通过，Android 单测、构建与 lint 通过，模板契约 393 通过、1 跳过）。回执 830 记录魅族 20 无线 ADB 确定性真机回归 11/11 通过、退出码 0。

- AC-004 使用魅族 20 纯蓝牙实机证据（原会话工具回执 796、802）：原生 TOUCHSCREEN/FINGER 事件，三处直点、长按和水平滑动，画板画线与清空，表单打开与提交反馈，网页 JS 按钮触发，绝对/相对热切换与 reset 成功。

- 网页滑动补验（2026-12-03T05:56:55+08:00）：无弹窗时，状态报告为 ble_abs 且 usb=asleep。网页表单按钮 Y 轴位置随双向外设滑动从 448 px 变至 845 px，再回到 448 px。

- 首轮双轴复审后先撤回 AC 勾选。4 项新增固件场景重现回退、报告混发、路由快照和急停失败，3 项新增 Android 场景重现未订阅触控仍发送绝对指令、重复光标归零和急停未越过等待。修复后逐项转绿。

- 修订后全量门禁通过。模板契约需使用仓外临时目录，放在 `~/kar/code/.scratch` 下重验。合一固件离线打包成功，刷写前备份 3 MiB 应用区，只更新应用区并通过哈希校验。配对和 13 套唤醒词保留。

- 修订后真机回归 11/11。魅族 20 无线直点三处误差不超过 1 px，水平滑动 Y 轴漂移 0.00 px，表单点击、画板画线清空、网页滑动和弹窗点击通过。App 急停回执 65 ms，5 秒长按在真机触控记录中于 204 ms 抬起。

- 第二轮代码复审发现跨命令插拔与急停竞态，重新撤回全部 AC 勾选。新增宿主机 GATT 与 Android 复现，覆盖插线后旧相对点击、已领到序号的指令、复合手势后续步骤。

- 第三轮全量门禁通过，446 项 Python 单测通过，其余门禁保持通过。魅族 20 确定性回归 11/11。只更新应用分区并校验，配对与 13 套唤醒词保持。真机回报 path_guard=true，错误路径编号命令被拒且零触控事件，急停与三处直点、水平滑动、相对模式继续通过。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T06:00:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t040_code_f001|important|已修|鼠标及 Consumer 报告可独立就绪，触控订阅后先发送中性报告|`ble_hid.h`|
|t040_code_f002|important|已修|原始移动与按钮命令均走鼠标，只有绝对坐标手势发触控|`dual_hid.h`|
|t040_code_f003|important|已修|每条命令先同步路径，插拔后终止先前手势并抬起|`hid_bridge.ino`|
|t040_code_f004|important|已修|GATT 急停越过正常回复等待，固件鉴权后中断手势并释放|`ble_gatt_transport.kt` 与 `hid_bridge.ino`|
|t040_code_f005|minor|已修|相对模式保留光标，路径变化或断连时清空|`pointer_executor.kt`|
|t040_test_f001|important|已修|真实 GATT 入口模拟仅订阅鼠标及 Consumer，验证移动和按住|`dual_relative_without_touch_subscription`|
|t040_test_f002|important|已修|同场景验证相对按住后断连重连先释放|`dual_relative_without_touch_subscription`|
|t040_test_f003|important|已修|向 GATT 写入越界帧，断言错误回复且零新增 HID 报告|`dual_ble_abs_touch_gestures_and_bounds`|

### Round 2 (2026-12-03T06:19:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t040_code_f006|important|已修|待发身份在 ATT 发报前重验，取消代次覆盖整组手势|`ble_hid_client.kt` 与 `ble_gatt_transport.kt`|

首轮 t040_code_f003 在本轮补充路径保护。手机发送带预期模式的分步指针命令，固件在发出报告前拒绝已切换路径的动作。旧固件维持原命令兼容。

### Round 3 (2026-12-03T06:29:00+08:00)

Round 3 零 finding。代码、测试双轴 PASS，全部四项 AC 为 TICK-VALID。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 446 项通过，Android 单测、构建、lint 和 release 清单通过，模板契约 393 项通过、1 项跳过，ESP32-S3 合一固件离线构建及模型打包通过。
- 黑盒：魅族 20 确定性回归 11/11 通过。纯蓝牙原生触控、画板、表单、网页、双模式切换与 5 秒长按急停实测通过。有线热插拔由宿主机固件用例验证，实体 OTG 补验见 p033。
- review：第三轮代码及测试均 PASS，范围指纹 87987b69e486c8bc，AC 复核完整。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 外设按实际订阅优先提供无线绝对触控。相对鼠标可独立就绪，插拔和急停释放原路径的按下态。
- 跨 task 证据：d003。实体 OTG 补验：p033。t041 装配时同一执行器串行运行手势，急停通过独立控制调用。

### 长期文档闭环

- specs_index: `docs/specs/standalone_voice_assistant.md` 的 `tasks` 已登记 `t040`。
- 架构蓝图、测试入口和固件使用说明已更新。
