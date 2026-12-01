# AI 飞 (ai_fei) — Android Accessibility + ESP32 混合手机助手


*(如公开发布演示、视频或文章，请注明基于上述项目构建。)*

## 功能架构（Phase 1：安卓无障碍直连版）

- **系统要求**：Android 11+（已在魅族 20 / Android 16 目标机对齐适配），无需 Root。
- **无障碍截图与操作 (`AiFeiAccessibilityService`)**：
  - 使用 Android 11+ 原生 `takeScreenshot()`，**无系统录屏确认弹窗**。
  - 同时读取当前屏幕 `AccessibilityNodeInfo` 控件树，结合截图发给多模态模型精准点击/输入/滑动。
  - 支持 `WRITE_SECURE_SETTINGS` 无障碍保活自愈（通过 ADB 授权一次后，系统杀死或关闭无障碍时尝试自动恢复）。
- **语音输入与播报**：
  - 按住说话录入 `16kHz Mono PCM WAV`，调用 Groq `whisper-large-v3` 转写中文语音（对齐 `omni_media` 的调用协议，支持配置代理/VPN 直连）。
  - 内置系统中文 `TTS` 实时播报执行进度与最终回复。
- **视觉大模型循环 (`AgentCoordinator`)**：
  - 默认对接本地 `workbuddy` OpenAI 兼容接口（模型 `hy4flash-free`，1M 上下文，支持图片输入）。
  - 内置 `SafetyGuard`：遇到付款、转账、输入密码、删除等高风险画面自动暂停，语音+大字弹窗确认。
- **硬件扩展预留**：
  - 抽象 `InputDriver` 接口：默认走无障碍手势，已预留 `Esp32BleStub`（BLE HID 接管）及 `NTAG215` NFC 一碰唤醒（`aifei://wake`）、USB OTG 插入唤醒通道。

## 本地联调快捷命令（魅族 20 USB 连接 Mac）

0. 首次克隆仓库后，复制示例配置并填入自己的密钥与本地 SDK 路径：
   ```bash
   cp local.properties.example local.properties
   ```
   > `local.properties` 已被 `.gitignore` 忽略，不会提交到 Git。

1. 在电脑上确认手机已开启「开发者选项 -> USB 调试」并连接：
   ```bash
   adb devices
   ```
2. 端口转发（让手机用 `127.0.0.1` 直接访问 Mac 上的 `workbuddy:7864` 与本地代理 `:7890`）：
   ```bash
   adb reverse tcp:7864 tcp:7864
   adb reverse tcp:7890 tcp:7890
   ```
3. （可选，一次授权无障碍自愈与安全设置权限）：
   ```bash
   adb shell pm grant com.aifei.agent android.permission.WRITE_SECURE_SETTINGS
   ```
4. 编译并安装 Debug APK：
   ```bash
   ./gradlew installDebug
   ```
