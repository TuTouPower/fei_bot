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
- 未完成：物理 NTAG215 贴卡与 USB 设备接入无法远程执行；`USB_DEVICE_ATTACHED` 广播由 shell 发送被系统拒绝，故 USB 通道未验；通知「暂停/停止待命」的广播未使通知消失，需 UI 点按复验。按「通过才销账」保持 todo。
- 处理：未开；NFC 主通道以意图模拟通过，物理通道与 USB 回退待补。
