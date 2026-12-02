---
pid: "p032"
slug: "app_wake_device_verification"
status: "todo"
---
# p032 t035 AC-004 真机唤醒自愈补验

- 来源：t035 遗留（用户硬约束：魅族 20 与 ESP32 板正被其他会话占用，本 task 禁上真机）
- 内容：t035 已离线交付 NFC（`aifei://wake`）与 USB（`USB_DEVICE_ATTACHED`）拉起后的无障碍自愈、自动待命、前台保活通知、锁屏暂停/解锁恢复与通知停止逻辑，并通过 JVM/Robolectric 单测与离线构建。AC-004 仍待真机补验：在魅族 20 授予 `WRITE_SECURE_SETTINGS` 后将 App 从最近任务划掉或触发 Flyme 后台清理，分别贴近 `NTAG215` NFC 标签与插拔 ESP32 USB 设备拉起，核验 `AiFeiAccessibilityService` 自动恢复绑定、进入后台待命、测试组件可立即取得最新屏幕帧；同时覆盖熄屏暂停与解锁恢复。Flyme「强行停止」状态下 USB 广播可能被屏蔽，若复现则按 NFC 主通道回退。
- 处理：未开；待设备空闲后按 `docs/blueprint/testing.md` 的真机唤醒自愈用例补验，结果回填 t035 `progress.md` 并闭环本条。
