# AI 飞 (ai_fei) 项目交接文档 (Handoff)

> 更新于 `2026-12-02T01:51:40+08:00`


## 当前目标

Android App 负责采集和传输画面。Mac 接收画面，供模型和任务编排读取。手机上的点击、滑动、输入和启动应用由 ESP32 HID 外设执行。

## 已完成（0.3.0 + ADB 端到端测试 + ESP32 HID 实现）

- **Android 取屏**。无障碍服务仅声明截图能力，移除了 App 内直接执行手机操作、录音、调用模型和读取控件树的路径。锁屏或熄屏时暂停采集，App 和通知栏均提供停止入口。
- **Mac 接收端**。HTTPS 画面接收器使用配对文件鉴权，App 绑定 Wi-Fi 向配对的 Mac 发送 JPEG。接收端提供 `POST /frame` 和 `GET /frame`，只在内存保留最近一帧，约 5 秒后过期。[接收脚本](scripts/screen_receiver.py) · [配对与运行说明](README.md)
- **NFC 拉起**。`MainActivity` 注册 `NDEF_DISCOVERED`，匹配 `aifei://wake`，同时保留 `VIEW` 深链入口。用 ADB 模拟 NFC Intent 验证了 App 已打开时的触发。
- **USB 拉起**。注册 `USB_DEVICE_ATTACHED`，按 Espressif 厂商 ID `0x303A` 过滤。用 ADB 模拟 USB 附着 Intent 验证了拉起和自动共享。固件若使用其他 VID，需要同步修改 [`usb_device_filter.xml`](app/src/main/res/xml/usb_device_filter.xml)。
- **自动共享**。配件触发后，在已启用取屏权限且已导入配对文件时自动开始共享；服务未连接或未配对时显示提示，条件就绪后自动继续。锁屏或熄屏时共享保持开启但暂停取帧，解锁后继续。停止共享后，新的 NFC/USB 触发会重新开始共享。
- **构建与验证**。取屏 App 与测试 App 的 `assembleDebug`、`lintDebug` 通过。手机解锁后：模拟 HID 桥跑通列表和表单两条完整 E2E；`scripts/test_testapp.py` 的 11 类能力全部通过。输入检测页采样 ADB 注入为 `TOUCHSCREEN`/`FINGER`；真实 ESP32 的 `MOUSE` 事件待硬件。ESP32 固件尚未编译或烧录：临时目录的 `arduino-cli` 已可用，但 ESP32 core 下载速度过慢（约 1.5 小时）已停止，未写入用户目录。
- **测试 App**。新增独立模块 [`testapp`](testapp)，集中常见 App 能力：列表滚动/搜索/多选/长按菜单/拖动排序/滑动删除/下拉刷新/加载更多、表单、上传、CameraX 相机、输入检测、标签页、控件与弹窗（Spinner/RadioGroup/SeekBar/Switch/对话框/BottomSheet/PopupMenu/日期时间/Snackbar/Toast/通知/剪贴板/系统分享）、WebView、视频音频与相册选图、画板与多指手势。支持 `aifei-test://<页面>` 深链。测试 App 通过专用广播导出界面控件树和写入输入框文本；E2E 仍用 `uiautomator`，但每次 dump 控制在数秒内，不会像以前那样长时间挂起取屏服务。
- **ADB 端到端测试**。新增 [`scripts/e2e_agent.py`](scripts/e2e_agent.py)：自动启动 Mac 接收端、用 NFC Intent 开始共享、读取最新画面、调用 WorkBuddy 产出 JSON 动作、由 ADB 执行点击/滑动/输入，再回读新画面。只在测试 App 和系统界面内操作，遇到第三方应用立即停止。已真机跑通列表、表单、上传（内置示例文件）、相机和状态栏五条场景。每次动作后比较测试 App 控件树签名，把「屏幕变化：是/否/未知」带回模型。系统文件选择器目前缺少控件树，模型容易在 DocumentsUI 中迷路，暂未纳入稳定回归。
- **ESP32 HID 固件实现**。新增 [`firmware/hid_bridge`](firmware/hid_bridge)：ESP32-S3 USB HID 鼠标/键盘/Consumer Control，Wi-Fi TCP 命令通道，支持绝对/相对鼠标、tap/swipe/flick/press_for/scroll/type/key/reset、回复缓存、1 秒状态心跳、看门狗和断链释放。实现了参考项目的绝对鼠标描述符与安全输入策略。Mac 端新增 [`scripts/hid_client.py`](scripts/hid_client.py) 和 `local.properties` 的 `hid.host/port/token` 配置。
- **输入检测页**。测试 App 新增「输入检测」，记录 `MotionEvent` 的 source、toolType、buttonState、压力、尺寸、pointerCount、flags 和输入设备，写入 `files/input_probe.jsonl`，用于比较 ADB 注入与真实 HID 鼠标的可检测性。
- **HID 执行器与模拟桥**。E2E 新增 `--executor hid`，手势走 HID 协议，取屏、UI 树、打开测试 App 和停止共享仍走 ADB。新增 [`scripts/mock_hid_bridge.py`](scripts/mock_hid_bridge.py)，把 HID 命令翻译成 ADB 动作，可在没有 ESP32 时跑通 HID 协议；已用 `hid_client` 验证握手、tap 坐标换算和 status。
- **测试 App 全量回归**。新增 [`scripts/test_testapp.py`](scripts/test_testapp.py)，不依赖模型，直接读取控件树逐项验证 11 类页面能力。手机解锁后在魅族 20 上全部通过。期间修复了 Bitwarden 自动填充遮挡表单、输入框被输入法挡住、WebView JS 弹窗文案、画板可访问性标识、长按拖动与滑动删除冲突等问题。
- **现场状态**。魅族 20（Android 16）已安装 0.3.0 取屏 App 和 0.1.0 测试 App，配对文件仍有效。测试后已停止共享，Mac 测试接收端已关闭。重装取屏 App 后 Flyme 可能保留无障碍开关但服务未绑定，E2E 脚本会自动重新绑定。其他应用的无障碍状态未改动。0.2.0 取屏版和 0.3.0 入口改动已提交，测试 App 与 E2E 脚本尚未推送。

## 未完成

### 待实物验证的 App 入口

| 项目 | 现在的状态和验收条件 |
| --- | --- |
| NFC 碰一碰 | 代码与 ADB 模拟已通过。用 NTAG215 写入 `aifei://wake`，在魅族 20 上验证息屏、锁屏、冷启动和重复碰卡。 |
| USB 插入拉起 | 代码与 ADB 模拟已通过。待 ESP32-S3 固件确定 VID／PID 后验证设备枚举、首次系统确认弹窗、重复拔插，以及纯 HID 设备是否触发入口。 |
| 自动共享 | 已实现。待解锁手机验证真实取帧，以及锁屏触发后解锁继续传输。 |
| 文本输入 | ADB E2E 通过测试 App 广播写入文本，绕过了中文输入法。ESP32 固件当前只支持 ASCII，真实中文输入仍需验证拼音输入、候选选择和中文上屏。 |
| ESP32 HID 固件 | 代码已实现，未编译/烧录。临时 `arduino-cli` 已下载，但 ESP32 core 3.3.12 下载过慢中止；待完整安装后在 N16R8 上验证 USB 枚举、绝对 HID、断链释放和看门狗。 |
| HID E2E | `--executor hid` + 模拟桥已跑通列表和表单场景；待接真实 ESP32 验证 USB HID。 |
| Android 输入检测 | 已采样 ADB 注入：`TOUCHSCREEN`/`FINGER`。待接 ESP32 后采样真实 HID 鼠标事件，对比 `SOURCE_MOUSE`、`toolType`、`buttonState`。 |

### 待联调的系统闭环

- **ESP32 输入**。ESP32-S3 固件、BLE／USB HID 配对及点击、滑动、输入尚未完成实物联调。
- **Mac 决策与回读**。已用 WorkBuddy + 接收端 + ADB 跑通端到端原型。ESP32 HID 固件和 Mac 客户端已实现但未联调；仍需把 E2E 执行器从 ADB 切到 HID，并补齐指针闭环、生产级任务编排、失败重试和输入法处理。

---

## 历史快照（0.1.0）

以下记录用于追溯旧版无障碍执行原型。0.2.0 的构建和运行按 README 操作。

### 1. 旧版已完成事项

#### 1.1 代码与仓库
- **本地工程目录**：`ai_fei`
- **GitHub 公开仓库**：https://github.com/TuTouPower/fei_bot （分支 `main`，初始提交 `1c76b37`）
- **构建产物**：`./gradlew assembleDebug` 已通过（零 Kotlin 编译警告），产物 `app/build/outputs/apk/debug/app-debug.apk`（`13M`）。
- **已实现模块（Phase 1 Android 无障碍闭环）**：
  - `service/AiFeiAccessibilityService.kt`：Android 11+ `takeScreenshot()` 静默截图（无录屏确认弹窗）、`AccessibilityNodeInfo` 控件树摘要、归一化 `[0..1000]` 坐标 `tap` / `longPress` / `swipe` / `inputText`、`openApp`（优先常用中文应用包名映射，回落 `PackageManager` 查询）。
  - `net/LlmVisionClient.kt`：OpenAI `/chat/completions` 多模态视觉决策客户端，接入 `workbuddy` 的 `hy4flash-free`（1M 上下文，支持图片输入）。
  - `audio/WavAudioRecorder.kt` + `net/GroqWhisperClient.kt`：录制 `16kHz Mono 16-bit PCM WAV`，按 `omni_media` 项目的 Groq 客户端实现上传 Groq `whisper-large-v3`（`response_format=verbose_json`、`language=zh`、`temperature=0`、标点引导 `prompt`，支持可选 HTTP 代理）。
  - `audio/VoiceTtsManager.kt`：系统中文 `TTS` 播报操作进度与最终回答。
  - `agent/AgentCoordinator.kt` + `agent/SafetyGuard.kt`：完整「截图 → 决策 → 风险校验 → 执行」循环；支付/转账/输密码/删除类界面触发 `SafetyGuard` 暂停并在悬浮窗弹窗确认。
  - `service/FloatingOverlayService.kt`：跨应用可拖动悬浮条（按住说话、中途停止、高风险确认）。
  - `config/PermissionHealHelper.kt`：无障碍/悬浮窗/录音体检，支持在 ADB 授予 `WRITE_SECURE_SETTINGS` 后自动自愈重启无障碍服务。
  - `ui/NfcTriggerActivity.kt`：支持写入 `aifei://wake` 的 `NTAG215` 标签一碰唤醒。
  - `hardware/InputDriver.kt` + `hardware/Esp32BleStub.kt`：输入驱动抽象层与 ESP32 BLE HID 占位接口。

#### 1.2 本地敏感配置隔离（重要）
- 真实 API Key 与本地代理配置保存在 **`local.properties`**（已加入 `.gitignore`，**未提交到 GitHub**）。
- 公开仓库提供占位模板 `local.properties.example`。
- 关键参数已实测验证：
  - **WorkBuddy Base URL**：`http://127.0.0.1:7864/v1`（本机 Mac `OrbStack` 监听 `*:7864`，同一 Wi-Fi 下可用 Mac 的局域网地址直连）。
  - **真实免费模型 ID**：`hy4flash-free`（用户口头简称 `hy4-free`，通过 `GET /v1/models` 核实实际 `id` 为 `hy4flash-free`，`credits: x0.00`）。
  - **Groq Whisper**：`https://api.groq.com/openai/v1/audio/transcriptions`，`model=whisper-large-v3`；密钥与调用细节参考 `omni_media` 项目的 Groq 转写实现。注意中国大陆直连 Groq 会返回 `403`，需通过本地代理（Mac `127.0.0.1:7890` + `adb reverse tcp:7890 tcp:7890`）或手机端境外 VPN。

---

### 2. 旧版联调环境

#### 2.1 Mac 工具链（已通过 Homebrew 安装就绪）
- JDK 17：`openjdk@17` (`17.0.21.1`) -> `/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home`（keg-only，未软链覆盖 `/usr/bin/java`，命令行构建需显式带 `JAVA_HOME`）
- Android SDK：`android-commandlinetools` (`15859902`) -> `/opt/homebrew/share/android-commandlinetools`（已装 `platform-tools`、`platforms;android-35`、`build-tools;35.0.0`、`build-tools;34.0.0`）
- Gradle：`9.9.3` 已安装，项目内带 Gradle `8.7` Wrapper (`./gradlew`)
- `adb`：`/opt/homebrew/bin/adb`

编译命令示例：
```bash
cd ai_fei
JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home" \
ANDROID_HOME="/opt/homebrew/share/android-commandlinetools" \
./gradlew assembleDebug
```

#### 2.2 魅族 20 真机状态（已无线 ADB 在线）
- 设备标识与局域网 IP 不写入文档
- 机型 / 系统：`MEIZU 20` / **Android 16 (SDK 36)**
- 分辨率：`1080x2400`

---

### 3. 原订购硬件清单

| 物品 | 规格与注意事项 |
| :--- | :--- |
| **ESP32-S3 开发板** | `ESP32-S3-DevKitC-1 N16R8`（16MB Flash / 8MB OPI PSRAM / 双 Type-C / CH343 / 已焊排针） |
| **INMP441 I2S 麦克风** | 已焊排针。**接线避坑**：卖家详情页标的是旧款 ESP32 的 `GPIO32`，而 **ESP32-S3 N16R8 的 GPIO26~32 被 Flash/PSRAM 占用，绝对不能接！** 请改用空闲引脚（如 GPIO 4/5/6 或 4/15/16） |
| **杜邦线** | `10cm` 公对公 + 母对母 + 公对母 共 120 根 |
| **NFC 标签** | `NTAG215` 抗磁贴片 10 张，无需读卡器，手机装「NFC Tools」写入 `aifei://wake` 即可 |

---

### 4. 旧版待办记录

#### P0：魅族 20 真机联调与适配（立刻可做）
1. **一键安装并打通端口转发**：
   ```bash
   scripts/dev_meizu.sh
   ```
   确认无线 ADB 下 `adb reverse tcp:7864 tcp:7864` 与 `tcp:7890` 正常工作（如无法转发可改用 Mac 的局域网地址）。
2. **首次权限配置与 Flyme/Android 16 实测**：
   - 在手机上开启「AI 飞无障碍助手」与「悬浮窗」。
   - 验证点「测试截图」能否拿到 `1080x2400` 截图与控件树。
   - 验证「设置 -> 测试视觉大模型连通性」返回 `hy4flash-free` 的 `OK`。
   - 测试「按住说话 -> Groq Whisper 转写 -> 自动执行打开微信/浏览/返回桌面」全链路。
   - 测试 `WRITE_SECURE_SETTINGS` 自愈在 Flyme Android 16 上被杀后台后是否能自动拉起，并在 Flyme 手机管家中锁定后台与关闭电池优化。

#### P1：Agent 稳定性与防卡死打磨
2. **输入兜底**：部分第三方 App 禁用 `AccessibilityNodeInfo.ACTION_SET_TEXT`，补充剪贴板 `ClipboardManager` + 长按/点击粘贴兜底。
3. **测试补全**：为 `LlmVisionClient.parseDecision` 和 `SafetyGuard.evaluateRisk` 增加 JUnit 单元测试；在设置页补一个「测试 Whisper 连通性」按钮。
4. **NFC 标签验证**：用手机写入 `aifei://wake` 到 `NTAG215` 贴片，测试息屏/桌面一碰拉起悬浮条监听。

#### P2：ESP32-S3 + INMP441 到货后硬件联调
2. 将 Android 端 `Esp32BleStub` 实现为可配对、可自动切换的 `Esp32BleDriver`（无障碍正常时优先无障碍；遇到禁止无障碍截图/点击的页面或无障碍失效时由硬件接管）。

---

### 5. 开源合规提醒
