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
- 2026-12-03T04:19:00+08:00 t043 纯鼠标默认模式补记：默认固件已移除实体键盘（`ENABLE_KEYBOARD=0`、`status.keyboard=false`），魅族 20 蓝牙重连且「输入设备」常开下系统搜索框已实测搜狗完整软键盘正常弹出（`d002`，`-keyb/v/h`）。按开发测试防封号围栏本轮未触碰真实第三方 App；本条目同步承接 `t043` AC-003 的真实第三方 App 输入框搜狗软键盘弹出抽查（结合 `t044` 免键盘文字输入落地后一并复验）。
- 2026-12-03T07:02:00+08:00 t044 免实体键盘输入落地补记：App 侧文本输入已重构为免键盘四级路由（直填 → 剪贴板 + 鼠标长按点「粘贴」浮窗 → 页面数字盘 → 短文本屏幕键盘），彻底移除 `type`/`Ctrl+V` 依赖；魅族 20 已实测原生表单直填（`NODE_SET_TEXT`）、原生备注框/WebView `<input>`/Flyme 设置搜索框鼠标粘贴菜单上屏（`MOUSE_PASTE_MENU`，见 `d004`）及页面/软键盘右下角动作键提交，全程搜狗软键盘可用且 `-keyb/v/h`。本条目剩余项收敛为 USB/BLE 两路对比、第三方真实输入框抽查、指针加速曲线与截图指针核验。
- 2026-12-03T10:15:00+08:00 t041/t042 补记：`StandaloneAgentHost` 生产入口已完整接入双模指针与免键盘文字输入，魅族 20 `ble_abs` 路径 7 步中文表单任务与 `test_testapp.py` 11/11 全过；同步承接 `t041_test_f007`（minor：`BleBridgeSession.close()` 阻塞建连中断边界单测细化）。
- 2026-12-03T10:41:00+08:00 纯代码细化闭环：已落地 `t041_test_f007`（`BleBridgeSession` 暴露 `internal` 重连延迟与建连接缝，`StandaloneRuntimeWiringTest` 补齐阻塞 `connectTransport` 阶段被 `close()` 中断、完整等待超重连周期零脏回调及 `StandaloneAgentHost.handleLinkTransition` 丢弃过期会话单测，同步清理 `StandaloneStandbyUiTest`/`OnDemandCaptureTest` 线程安全与未用导入），全量门禁与魅族 20 回归全绿。
- 未完成：物理 USB OTG / BLE 两路点击、拖动和落点对比，人工操作第三方真实输入框免键盘上屏与搜狗软键盘弹出抽查，指针加速曲线与截图指针核验。继续挂账。
