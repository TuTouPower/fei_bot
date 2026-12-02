# d004 魅族 20 Flyme 长按「粘贴」悬浮菜单在跨窗口无障碍树中可见且可直点

- 来源：t044 task
- 结论：无障碍服务在配置中声明 `android:canRetrieveWindowContent="true"` 与 `android:accessibilityFlags="flagRetrieveInteractiveWindows|flagReportViewIds"`（仍不声明 `canPerformGestures`）后，通过 `AccessibilityService.windows` 可直接枚举到魅族 20 Flyme 上原生表单框、WebView 输入框与系统设置搜索框长按弹出的「粘贴」悬浮气泡；该菜单位于同包名但 `isActive=false` 的 `TYPE_APPLICATION` 浮窗内（不在 `rootInActiveWindow` 中），其「粘贴」节点 `clickable=true` 且屏幕坐标准确，经纯鼠标 BLE HID 点击中心点可直接将剪贴板内容粘贴上屏。
- 证据：2026-12-03 魅族 20 真机实测（`AiFeiAccessibilityService.windows` 采样）：WebView `TestWebActivity` 长按 `<input id="name">` 后返回 7 个窗口，非活跃应用浮窗（`type=1, active=false, package=com.aifei.testapp`）含 `label=粘贴`、`bounds=Rect(71, 582 - 226, 706)`、`clickable=true`，同时搜狗软键盘保持弹出（`type=2, package=com.sohu.inputmethod.sogou.meizu`），经 BLE HID 绝对直点中心 `(138, 268)` 后 `uiautomator` 读回 `<input id="name" text="keyboardless">`；原生 `TestFormActivity` `etName` 长按在 `type=1, active=false, package=com.aifei.testapp` 检出 `label=粘贴`、`bounds=Rect(45, 411 - 200, 535)`；Flyme 系统设置搜索框长按在 `type=1, active=false, package=com.android.settings` 检出 `label=粘贴`、`bounds=Rect(45, 319 - 200, 443)`。
- 影响：`t044` 第 2 级粘贴链路可直接用 `AccessibilityService.windows` 毫秒级定位系统/网页「粘贴」气泡坐标并驱动纯鼠标点击，自绘不可读菜单保留视觉定位注入接缝；同时 `t041` 的活动窗口观察器可直接复用该多窗口无障碍读取配置。
- 现状：有效
