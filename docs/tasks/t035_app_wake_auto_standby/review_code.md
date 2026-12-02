# Code Review — t035 Android App 物理唤醒自愈与后台自动待命

reviewed_scope: 575ef3f3183b689e

## 范围

相对 `diff_anchor` 的完整交付：`AndroidManifest.xml`、`MainActivity.kt`、`AiFeiAccessibilityService.kt`、`sharing_notification.kt`、新增 `wake_intent.kt` / `accessibility_self_heal.kt` / `capture_gate.kt`，以及 blueprint 文档与 task spec。

## Findings

本轮零 finding。

实施阶段自查发现并已修复两处问题，均已进入当前被审内容：已登记服务写入相同启用列表不会触发系统重绑，改为先移除再恢复强制刷新；冷启动物理唤醒时无障碍服务异步绑定导致待命未续接，改为绑定就绪后自动续接。

## 结论

verdict: PASS

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`MainActivity.handleWakeIntent/autoStandby` 对 NFC、NDEF 与 USB 附件 Intent 在权限齐备时调用 `startSharing` 并 `finish()`；服务侧 `showForeground()` 以 `startForeground` 发布前台通知。
- AC-002：TICK-VALID，trust_prior。`AccessibilitySelfHeal.decide/applyRebind` 与 `SelfHealRetryPolicy` 已实现判定、列表刷新写入和限次冷却；系统真实重绑效果属部署态，依赖实施侧单测与 `p032` 真机补验。
- AC-003：TICK-VALID，re_verified。`CaptureGate.shouldCapture` 要求 interactive 且未锁屏，服务循环在暂停分支不取消 `sharingJob`；`StopSharingReceiver` 调用 `stopSharing` 并 `stopForeground`。
- AC-004：TICK-VALID，trust_prior。`[deploy]` 真机强杀/NFC/USB 拉起与取帧恢复按用户硬约束未上真机；依赖实现侧离线交付与 `p032` 登记，待设备空闲后补验。

coverage = 2 / 4

建议合并前人工抽查 trust_prior 项（AC-002、AC-004）。
