---
pid: "p036"
slug: "app_ble_hid_device_verification"
status: "todo"
---
# p036 t036 BLE 桥接与中文输入真机补验

- 来源：t036 遗留（用户硬约束：魅族 20 与 ESP32 板正被其他会话占用，本 task 禁上真机）
- 内容：t036 已离线交付 App BLE GATT 客户端、USB 绝对/BLE 相对双模执行器与三层文本路由，并通过 JVM 单测、离线构建与独立复审。[deploy] AC-004 未上真机，待设备空闲后在魅族 20 分别以插线（USB 绝对）与拔线（BLE 相对）连接 N16R8，在测试 App 表单、画板、WebView 与第三方真实输入框实测定位点击、拖动和中文上屏；同时补验两项真机契约：无障碍截图是否包含鼠标指针及默认速度下的指针加速曲线，瞬态透明页写剪贴板并退回原 App 后焦点是否需要补点一次再发物理 `Ctrl+V`。
- 处理：未开；待设备空闲后按 `docs/blueprint/testing.md` 的「BLE 桥接与中文输入真机验收」用例补验，结果回填 t036 `progress.md` 并闭环本条。
