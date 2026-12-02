---
tid: "t035"
slug: "app_wake_auto_standby"
title: "Android App 物理唤醒自愈与后台自动待命"
status: "done"
branch: "t035_app_wake_auto_standby"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "31548127dcfd2430ad09f47ca2334630c1ba4e78"
spec_source_sha: "31548127dcfd2430ad09f47ca2334630c1ba4e78"
depends_on: ""
conflicts_with: ""
note: "路线3脱离Mac改造：NFC/USB拉起自愈无障碍并自动待命"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-02T22:05:00+08:00：用户硬约束——魅族 20 与 ESP32 板被其他会话占用，本 task 只做离线部分；`[deploy] AC-004` 不上真机，按流程登记 `p032`，设备空闲后补验。
- 2026-12-02T22:08:00+08:00：新增 `WakeIntentRouter` / `AccessibilitySelfHeal` / `SelfHealRetryPolicy` / `CaptureGate`，把 Intent 路由、自愈判定、限次冷却与取屏门槛抽为可单测逻辑；`MainActivity` 处理 `onCreate` 与 `onNewIntent` 的物理唤醒，前置条件齐备时自动待命并 `finish()` 交还屏幕。
- 2026-12-02T22:12:00+08:00：前台保活改为 `startForeground`（`specialUse` 类型，manifest 声明权限与用途）；通知动作文案改为「暂停/停止待命」，`StopSharingReceiver` 终止会话并移除前台通知。
- 2026-12-02T22:14:00+08:00：旧 `SharingLaunchTest` 两条用例（唤醒只打开界面不共享、后续唤醒不得重启共享）的预期被 AC-001 直接推翻，按仓库规则整体删除、未就地把预期改成当前实现输出；新语义由新增 `WakeAutoStandbyTest` 独立覆盖。
- 2026-12-02T22:16:00+08:00：自查修复两处问题——已登记服务写入相同启用列表不会触发系统重绑，改为先移除再恢复强制刷新；冷启动物理唤醒时无障碍服务异步绑定导致待命未续接，改为绑定就绪后自动续接。两处均补了回归单测。
- 2026-12-02T22:19:00+08:00：`pytest tests/unit -q` 352 passed；`:app:testDebugUnitTest` 50 tests 全通过（新增 16 条）；`assembleDebug`、`lintDebug`、`pytest .repo_template/tests -q -m contract` 393 passed / 1 skipped 均通过。黑盒真机用例按硬约束未执行，登记 `p032`。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T22:20:55+08:00)

Round 1 零 finding。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足（离线范围）；`[deploy] AC-004` 真机复验按用户硬约束登记 `p032` 待补
- 测试：`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`pytest tests/unit -q` 352 passed；`:app:testDebugUnitTest` 50 tests、`:testapp:testDebugUnitTest`、`assembleDebug`、`lintDebug` 通过；`pytest .repo_template/tests -q -m contract` 393 passed / 1 skipped
- 黑盒：`docs/blueprint/testing.md` 的确定性设备回归需魅族 20 且需解锁，设备被其他会话占用，按用户硬约束未执行；AC-004 真机补验登记 `p032`，离线侧以 Robolectric 覆盖 Intent 路由、自愈判定、异步绑定续接与通知停止状态机
- review：Round 1 独立 code/test 双轴审查 PASS（零 finding，`reviewed_scope` `575ef3f3183b689e`）；AC-001/003 为 `re_verified`，AC-002/004 为 `trust_prior`（部署态真机行为待 `p032` 补验）
- AC 判定：见 `task.md` 行内打勾；AC-004 勾选仅表示实现侧交付完成，真机复验未执行且已登记 `p032`

### 结果摘要

- 交付 NFC/USB 物理唤醒自愈、自动待命与前台保活：路由与自愈判定纯逻辑化并补 16 条单测；权限缺失时停在引导界面不循环重试；锁屏暂停取帧不退出会话，解锁由同会话恢复；保留手动按钮与通知停止入口；`canPerformGestures` 未声明。
- 遗留：`p032`——AC-004 真机强杀/NFC/USB 拉起与取帧恢复补验。

### 长期文档闭环

- `docs/blueprint/architecture.md`：更新取屏 App 职责与「边界」中的唤醒自愈、自动待命授权语义和前台保活约束。
- `docs/blueprint/testing.md`：新增 `WRITE_SECURE_SETTINGS` ADB 授权命令与「唤醒自愈真机验收」用例。
- specs_index: not_applicable: `task.md` 关联 spec 为无，无长期 spec 变更。

## 真机补验记录（2026-12-02）

- 最新 App/测试 App 已安装并授予 `WRITE_SECURE_SETTINGS`；`am force-stop` 后 `enabled_accessibility_services` 清空，发送 NFC 主通道意图（`android.nfc.action.NDEF_DISCOVERED` + `aifei://wake`）后服务自动恢复绑定、前台通知出现、App 退回桌面；`screen_receiver.py serve` 后 `fetch` 获得 180540 字节 JPEG；熄屏 `Dozing`→解锁 `Awake` 正常。
- 未完成：物理 NTAG215 贴卡与 USB 设备接入不可远程执行，shell 发送 `USB_DEVICE_ATTACHED` 被系统拒绝；通知停止广播未使通知消失，需 UI 点按复验。AC-004 继续挂 `p032`，不销账。

## 真机补验记录（2026-12-03）

- 模拟 NFC 后短暂出现前台通知 `id=1201`，通知栏未定位到停止按钮，配对接收端无近期帧。物理 NFC、USB 唤醒和通知停止继续挂 `p032`。
