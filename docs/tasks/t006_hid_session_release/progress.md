---
tid: "t006"
slug: "hid_session_release"
title: "固件 HID 会话交接与输入释放"
status: "done"
branch: "t006_hid_session_release"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "7b592a4c001754b3d009a7cfa264b6dca245abd9"
spec_source_sha: "7b592a4c001754b3d009a7cfa264b6dca245abd9"
depends_on: ""
conflicts_with: ""
note: "来源 p002"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先将生产固件编译进离线 transport/HID 替身，修复前绝对与相对模式共 8 项按预期失败，覆盖 TCP/Wi-Fi 掉线、待认证连接和认证接管。
- 按 TCP 会话所有权释放输入，认证候选使用独立缓冲、长度上限和超时时间。候选通过认证后释放旧输入并移交控制。合法请求编号与回复缓存语义保留。
- 独立预审发现 USB 暂停、交接确认顺序和固件测试夹具缺口。先补测试，两种模式各在 USB 暂停用例失败一次。固件等待 USB 就绪再释放，释放待处理期间不确认新会话。测试验证握手确认时的 HID 状态，使用隔离的编译配置，并检查 C++20 编译器依赖。
- 实现后 16 项固件会话测试通过，均运行实际固件控制流。Python 单测共 54 项通过。Android 两模块构建与 lint 通过。ESP32 core 4.0.0 的绝对与相对模式各完成一次离线编译，构建未烧录。模板契约最终 389 通过、1 跳过，首跑临时目录改至 Git 仓库外后通过。
- 来源 p002 仍按用户要求保留原文件状态。
- 真机门禁重跑：魅族 20 解锁并无线 ADB 连接，`python3 tests/e2e/test_testapp.py` 11 项全部通过。首轮失败为宿主机累积的 uiautomator UiAutomation 注册泄漏，重启设备后清除，非代码问题。
- 第一轮 review 后修复 USB 挂起自唤醒：释放待处理期间调用 `tud_remote_wakeup()`，替身记录唤醒次数并新增断言；暂停/恢复各重复进入一次 loop 覆盖清理幂等。变异移除唤醒调用后 `usb_suspended` 用例失败。
- 第二轮 review 后补 `reset_while_suspended` 用例：暂停期 `reset` 的释放报告丢失，恢复后断开时相对模式必须额外发一次空移动才能清除主机按键状态。变异删除该相对分支后相对模式失败、绝对模式通过，覆盖差异明确。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T13:56:12+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t006_code_f001|minor|已修|USB 挂起时释放待处理项请求远程唤醒，总线恢复后继续释放，不再无限拒绝新会话|src/firmware/hid_bridge/hid_bridge.ino:320 / tests/unit/hid_session/session_cases.cpp:55|
|t006_test_f001|minor|已修|新增 `reset_while_suspended`：暂停期 reset 释放报告丢失，恢复后断开必须重新发出释放；变异删除相对模式 `move(0,0)` 后该用例失败|tests/unit/hid_session/session_cases.cpp:64|
|t006_test_f002|minor|已修|暂停与恢复后各增加一次 loop，重复清理路径进入用例|tests/unit/hid_session/session_cases.cpp:54|

### Round 2 (2026-12-02T14:01:40+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t006_test_f003|minor|已修|暂停期两次 loop 的唤醒计数断言改为精确 `== 1`、`== 2`，第二次进入 pending 分支有可失败证据|tests/unit/hid_session/session_cases.cpp:55|

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 语法及 56 项单测通过（含固件会话 9 场景 × 绝对/相对两模式）。模板契约 389 通过、1 跳过。Android assembleDebug、lintDebug 通过。ESP32 双模式离线编译通过。
- 黑盒：魅族 20 解锁并无线 ADB 连接，`python3 tests/e2e/test_testapp.py` 11 项全部通过。
- review：code/test 双路三轮独立评审，最终 `review_scope=ok`、`overall=PASS`，f001/f002/f003 全部闭环，零遗留 finding。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 固件会话交接与输入释放已收敛到 TCP 断开、Wi-Fi 掉线、认证失败、合法接管和 USB 挂起五类路径，配套双模式离线会话测试与真机回归。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec。已更新架构边界和固件协议说明。
