# d005 魅族 20 无障碍按需截图相邻调用最小冷却间隔约 333ms（限频码 3）

- 来源：t041 task
- 结论：魅族 20（Android 16 / Flyme）上 `AccessibilityService.takeScreenshot` 执行约 333ms 的最小调用间隔限制：间隔 `<= 250ms` 时在 3–4ms 内直接回调 `onFailure(ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT = 3)`，间隔 `>= 350ms` 时稳定成功（单次耗时 16–41ms）。按需画面源在相邻取帧间保持 `>= 360ms` 平滑节拍，并在收到错误码 `3` 时（兼容 Android 11–12 的 1000ms 冷却）按有界退避自动重试，即可避免快速回读误报无可用帧且无需常驻轮询。
- 证据：2026-12-03 魅族 20 真机 `AiFeiAccessibilityService.takeScreenshot` 实测：`gap=0ms` `second=err(3,3ms)`，`gap=100ms` `second=err(3,3ms)`，`gap=250ms` `second=err(3,4ms)`，`gap=350ms` `second=ok(25ms)`，`gap=500ms` `second=ok(16ms)`，`gap=1000ms` `second=ok(36ms)`，`gap=1100ms` `second=ok(36ms)`。
- 影响：`t041` 按需取屏画面源采用「空闲零轮询 + 步内最小节拍 360ms + 错误码 3 有界退避重试」策略，兼顾省电与快速动作回读稳定性。
- 现状：有效
