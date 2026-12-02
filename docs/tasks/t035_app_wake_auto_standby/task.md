# Task spec

## 背景

当前 `src/app` 收到 NFC（`aifei://wake`）或 USB（`USB_DEVICE_ATTACHED`）拉起后停留在主界面等待用户手动点击「开始共享画面」，且在 Flyme 等国产系统清理后台进程后，无障碍权限开关可能看似开启但服务实际未绑定，导致退出后无法自动恢复后台取屏待命。最终目标要求被硬件连接或 NFC 唤醒后，App 自动完成自愈并直接进入无障碍后台待命。

## 契约区

### 范围

- 完善 `aifei://wake` NFC 与 `USB_DEVICE_ATTACHED` 物理拉起流程：冷启动或从后台唤醒后自动检测无障碍服务绑定状态，并在用户预授权 `WRITE_SECURE_SETTINGS` 权限时自动尝试重绑恢复服务，无需人工反复进系统设置开关。
- 唤醒完成就绪检查后，自动开启静默取屏待命状态与前台保活通知，并自动将界面退回后台/桌面（交还当前屏幕给用户或目标应用），不再要求每次唤醒后手点「开始共享画面」。
- 保留清晰的手动控制能力：通知栏保留一键「暂停/停止待命」操作，主界面保留权限状态自检引导（含首次一次性 ADB 授 `WRITE_SECURE_SETTINGS` 指引与蓝牙权限申请）与显式开关。
- 严格维持 `canPerformGestures=false`，仅使用 Android 11+ 无障碍取屏与窗口信息能力；锁屏或熄屏时继续自动暂停取帧，解锁后自动恢复待命。

### 非范围

- 蓝牙 GATT 客户端通信、相对鼠标校准与中文输入（由 `t036` 负责）。
- 语音识别、本地 TTS 与多模态大模型编排逻辑（由 `t037`、`t038` 负责）。
- 删除原有手动启动/停止测试按钮（可作为诊断开关保留）。

### 验收标准

<!-- 规范（门禁必留，不得删除） -->

只写可观察、可独立验证的行为；每条使用稳定且不复用的 `AC-NNN`。需真实部署或人工环境验证时在编号前加 `[deploy]`。创建时均为未勾选（`- [ ]`）；实施验证通过后由实施 Agent 就地打勾（`- [x]`）；由 Review Agent 独立复核打勾真实性。技术选型不作为行为 AC。review 判 FAIL 且需修改交付内容时，实施 Agent 撤回全部打勾，修复并重验后重新打勾；reviewer 用 `TICK-VALID` / `TICK-VOID` 逐条判定。

<!-- /规范 -->

- [ ] AC-001：通过 NFC URI（`aifei://wake`）或 USB 设备接入广播拉起 App 时，若前置权限就绪，无需人工点击屏幕上的「开始共享画面」按钮，自动进入共享待命状态并启动前台保活通知，随后自动切回后台交还屏幕。
- [ ] AC-002：检测到系统设置中本应用无障碍已登记但服务实例未绑定（或被关闭且已持有 `WRITE_SECURE_SETTINGS` 权限）时，自愈模块自动刷新启用列表并重绑 `AiFeiAccessibilityService`；未持有该权限或缺少关键权限时停止自动退回后台并清晰展示缺失项引导。
- [ ] AC-003：锁屏或熄屏期间暂停无障碍截图采样但不退出待命会话，屏幕解锁后自动恢复采样；点击通知栏停止按钮时立即终止待命、停止取屏并释放会话状态。
- [ ] [deploy] AC-004：在魅族 20 真机将 App 从最近任务划掉或触发系统后台清理后，分别通过贴近 `NTAG215` NFC 标签和插拔 ESP32 USB 设备拉起 App，App 自动恢复无障碍服务绑定、进入后台待命并可立即向测试组件提供最新屏幕帧。

### 可测试性声明

<!-- 规范（门禁必留，不得删除） -->

逐条说明不可自动测试的 AC 及替代验证；全部可测则写“全部 AC 可自动测试”。

<!-- /规范 -->

- AC-004：依赖国产 ROM（Flyme）进程清理/强杀语义以及真实 NFC 硬件读取与 USB Host 接入拉起行为，无法仅靠 Robolectric/JVM 单测覆盖；通过真机杀进程后实测 NFC 碰卡与 USB 插拔拉起，结合 `adb shell dumpsys accessibility` 核验服务绑定与取屏恢复。

## 上下文区

- 关联 spec：无
- 说明：当前仓库无已登记的长期 spec（`task.py specs list --json` 为空），交付契约记录在本 task。
- 来源：用户需求（2026-12-02 明确“通过 ESP32 硬件连接唤醒 APP 或者 NFC 唤醒 APP，退出后能唤醒且唤醒后自动待命”）；补充自 [handoff.md](../../handoff.md) 记录的 Flyme 重装/杀后台无障碍未绑定陷阱。

### 有意不测

- 手机未解锁锁屏状态下的静默绕过拉起（受系统安全限制，硬件/NFC 唤醒默认在解锁亮屏态使用）。

### 测试策略

- JVM 单测：验证拉起 Intent 路由状态机、无障碍自愈条件判断（有/无 `WRITE_SECURE_SETTINGS`）、缺失权限防死循环退避及通知栏停止动作。
- 真机回归：先授予 `WRITE_SECURE_SETTINGS`，强杀/清理 App 后使用 `aifei://wake` 与真机 NFC/USB 触发拉起，验证服务自愈与锁屏暂停恢复。

### 未知契约清单

<!-- 规范（门禁必留，不得删除） -->

未核实的外部契约标为 `UNVERIFIED-BLOCKING` 或 `UNVERIFIED-SPIKE`；核实后改写为结论和验证方式。无则写“无”。

<!-- /规范 -->

- Flyme 后台强杀后物理拉起与无障碍自愈：`UNVERIFIED-SPIKE`，需在魅族 20 上实测经系统清理及「强行停止」状态下，NFC 与 USB 插入分别能否直接拉起 `MainActivity`，以及持有 `WRITE_SECURE_SETTINGS` 时刷新 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` 能否免人工干预重新拉起绑定 `AiFeiAccessibilityService`。

### 风险与回退

- 风险：部分系统在「强行停止」状态下会屏蔽非用户手点的 USB 广播，或对后台启动前台服务做时间限制。
- 回退：优先推荐 NFC（系统级前台用户触发事件）作为强杀唤醒主通道；当未授权 `WRITE_SECURE_SETTINGS` 或自愈失败时，弹窗引导用户一次点击系统无障碍开关，不静默卡死。

### 依赖与约束

- 无前置 task；可与 `t033` 并行开发。
- 严格保持 `AccessibilityService` 不声明 `canPerformGestures`，不退化为纯无障碍手势执行。

### Finalization 时更新的 blueprint

- `docs/blueprint/architecture.md`：更新 App 物理唤醒自愈流程、自动待命授权语义与后台保活边界。
- `docs/blueprint/testing.md`：记录 `WRITE_SECURE_SETTINGS` 一次性授权命令与唤醒自愈真机验收用例。
