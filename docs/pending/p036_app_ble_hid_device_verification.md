---
pid: "p036"
slug: "app_ble_hid_device_verification"
status: "todo"
---
# p036 t036 BLE 桥接与中文输入真机补验

- 来源：t036 遗留（用户硬约束：魅族 20 与 ESP32 板正被其他会话占用，本 task 禁上真机）
- 内容：t036 已离线交付 App BLE GATT 客户端、USB 绝对/BLE 相对双模执行器与三层文本路由，并通过 JVM 单测、离线构建与独立复审。[deploy] AC-004 未上真机，待设备空闲后在魅族 20 分别以插线（USB 绝对）与拔线（BLE 相对）连接 N16R8，在测试 App 表单、画板、WebView 与第三方真实输入框实测定位点击、拖动和中文上屏；同时补验两项真机契约：无障碍截图是否包含鼠标指针及默认速度下的指针加速曲线，瞬态透明页写剪贴板并退回原 App 后焦点是否需要补点一次再发物理 `Ctrl+V`。
- 2026-12-02 真机记录：最新 App 与测试 App 已安装，确定性设备回归 11/11 通过，确认测试 App 表单/画板/WebView 等页面可操作；手机系统保留 `AI Fei Bluetooth HID` 配对记录。
- 2026-12-03T01:05:37+08:00 真机复验：`90bdcad` 恢复手机 App 直连 ESP32。`status` 返回 `ble_rel` 和 `ble=ok`，连续 10 次 `home` 成功。通过 App GATT 发送 `type BLE-OK` 后，测试 App 表单从真实 HID 键盘收到 `BLE-OK`。
- 未完成：USB/BLE 两路点击、拖动和落点对比，中文上屏三条路由，指针加速曲线、截图指针和瞬态页焦点恢复。继续挂账。
