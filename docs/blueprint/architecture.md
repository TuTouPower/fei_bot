# 架构

fei_bot 是 Android 取屏 + Mac 决策 + ESP32 HID 执行的混合手机助手。手机只负责采集和传输画面，操作全部由外接 HID 设备完成。

## 分层

|层|位置|职责|
|---|---|---|
|取屏 App|`src/app`|无障碍服务截图，HTTPS 把 JPEG 发给配对的 Mac；NFC/USB 拉起，用户确认后共享|
|测试 App|`src/testapp`|常见手机能力的回归靶场：列表、表单、上传、相机、标签页、弹窗、WebView、媒体、画板、输入检测|
|ESP32 固件|`src/firmware/hid_bridge`|USB HID 鼠标/键盘/Consumer Control，Wi-Fi TCP 命令通道，状态心跳与安全释放|
|Mac 编排|`scripts/`|画面接收端（`screen_receiver.py`）、HID 客户端（`hid_client.py`）、决策编排运行时（`agent_runtime.py`）与中文输入路由（`chinese_input.py`）|
|测试|`tests/`|`unit/` 离线单测；`e2e/` 设备回归（`test_testapp.py`、`run_regression.py`）、兼容入口（`e2e_agent.py`）、模拟桥（`mock_hid_bridge.py`）|
|模板工具链|`.repo_template/`|task 状态机、模板同步、hooks、契约测试|

## 数据流

1. 手机开启共享，无障碍服务默认按约 1 帧/秒截图；连续静止时自动拉长采集间隔并跳过重复编码上送（保留 3.5 秒保底心跳帧避免接收端 5 秒过期），画面变化后立即恢复正常帧率。
2. JPEG 经 HTTPS `POST /frame` 发到 Mac，接收端只在内存保留最近一帧；上送失败时按指数退避重连并更新界面状态，网络恢复后自动恢复发帧。
3. Mac 读取最新帧，交给 WorkBuddy 产出动作 JSON。
4. 动作经 HID 协议下发给 ESP32（当前用 ADB 或模拟桥代替）。
5. 执行后重新取帧，形成「观察 → 决策 → 操作 → 回读」闭环。

坐标统一用 0..1000 归一化值，由执行端换算成屏幕像素或 HID 绝对坐标。

## 边界

- 取屏 App 不执行点击、输入或启动应用；这些能力已从 App 内移除。
- 新共享会话由取屏 App 的「开始共享画面」按钮授权。配件、唤醒链接、权限连接及配对就绪均只负责打开界面或更新状态。
- 锁屏或熄屏时暂停取帧，共享保持开启。
- 回归只操作 `com.aifei.testapp` 与系统界面，不触碰第三方应用。
- Mac 编排按精确包名放行前台与 `open_app`：测试 App、桌面、状态栏、文件选择器、权限弹窗与系统设置；前缀相似的包一律拒绝。
- 文字输入只对测试 App 执行。系统界面上的 `input_text` 在点击目标控件前即被拒绝，ADB 与 HID 执行器各自复核目标包名。
- ESP32 固件的绝对 HID 坐标是否被 Android 接受，需真机验证；不可用时改用相对鼠标模式。
