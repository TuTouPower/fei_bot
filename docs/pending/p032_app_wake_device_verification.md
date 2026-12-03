---
pid: "p032"
slug: "app_wake_device_verification"
status: "todo"
---
# p032 t035 AC-004 真机唤醒自愈补验

- 来源：t035 遗留（用户硬约束：魅族 20 与 ESP32 板正被其他会话占用，本 task 禁上真机）
- 内容：t035 已离线交付 NFC（`aifei://wake`）与 USB（`USB_DEVICE_ATTACHED`）拉起后的无障碍自愈、自动待命、前台保活通知、锁屏暂停/解锁恢复与通知停止逻辑，并通过 JVM/Robolectric 单测与离线构建。AC-004 仍待真机补验：在魅族 20 授予 `WRITE_SECURE_SETTINGS` 后将 App 从最近任务划掉或触发 Flyme 后台清理，分别贴近 `NTAG215` NFC 标签与插拔 ESP32 USB 设备拉起，核验 `AiFeiAccessibilityService` 自动恢复绑定、进入后台待命、测试组件可立即取得最新屏幕帧；同时覆盖熄屏暂停与解锁恢复。Flyme「强行停止」状态下 USB 广播可能被屏蔽，若复现则按 NFC 主通道回退。
- 2026-12-02 真机记录：已构建并安装最新 `app-debug.apk` 与 `testapp-debug.apk`；授予 `WRITE_SECURE_SETTINGS`；`am force-stop com.aifei.agent` 后 `enabled_accessibility_services` 变为 `null`，发送 `android.nfc.action.NDEF_DISCOVERED` + `aifei://wake` 意图后服务自动恢复绑定（`dumpsys accessibility` 显示 Bound services）、前台通知 `id=1201` 出现、App 退回桌面；本机启动 `screen_receiver.py serve` 后 `fetch` 得到 180540 字节 JPEG，确认可立即取得最新帧。熄屏/解锁状态从 `Dozing` 恢复 `Awake` 正常。
- 2026-12-03T01:12:37+08:00 真机复验：模拟 NFC 后系统短暂记录前台通知 `id=1201`，打开通知栏时未定位到「暂停/停止待命」按钮。配对接收端查询无近期帧，通知停止与本轮取帧均未形成可复现的通过证据。
- 2026-12-03T10:20:47+08:00 真机复验（合入 `t041`/`t042` 后）：授予 `WRITE_SECURE_SETTINGS`、`am force-stop com.aifei.agent` 后确认 `Bound services:{}`，发送 `NDEF_DISCOVERED` + `aifei://wake` 意图后 `AiFeiAccessibilityService` 自动恢复绑定（`Bound services:{Service[label=AI 飞画面采集, ...]}`）；独立待命启动后系统通知 `id=1201` 确认常驻且携带 2 个动作按钮（`暂停/停止待命` 与 `急停释放`，`StopSharingReceiver` 设为 `exported=false` 防外部广播误停，已由 Robolectric 单测覆盖点击清除逻辑）。
- 未完成：物理 `NTAG215` 贴卡、物理 USB OTG 插拔拉起（`USB_DEVICE_ATTACHED`）与人工下拉通知栏手点「暂停/停止待命」复核。按「通过才销账」保持 todo。
- 处理：未开；NFC 主通道以意图模拟通过，物理通道与 USB 回退待补。
