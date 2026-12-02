# 项目交接记录（最新）

本文件只维护当前有效上下文，历史由 Git 保存。

## 2026-12-02T02:40:00+08:00 karson → 接手 agent

- 当前焦点：按模板约定把源码收进 `src/`、文档收进 `docs/`，并复核模板同步后的门禁。
- branch：`main`
- head_commit：以当前 `git rev-parse HEAD` 为准（历史已重写，哈希与旧记录不同）。
- 已完成：
    - 取屏 App（`src/app`，0.3.0）：无障碍截图，HTTPS 把 JPEG 发到配对的 Mac；NFC `aifei://wake` 与 USB `USB_DEVICE_ATTACHED` 拉起 App，用户点「开始共享画面」后才开始共享；锁屏暂停取帧；通知栏停止。
    - Mac 接收端（`scripts/screen_receiver.py`）：TLS + Bearer 鉴权，`POST /frame` 与 `GET /frame`，内存只留最近一帧，约 5 秒过期。
    - 测试 App（`src/testapp`，0.1.0）：列表、表单、上传、相机、输入检测、标签页、控件与弹窗、WebView、媒体、画板；支持 `aifei-test://<页面>` 深链。
    - 确定性回归（`tests/e2e/test_testapp.py`）：网页弹窗、媒体播放完成、画廊换页、高级列表操作与首页入口可见性；相机与普通列表只检查首页入口可见。魅族 20 解锁后运行。
    - 端到端编排（`tests/e2e/e2e_agent.py`）：接收端 → WorkBuddy 决策 → ADB/HID 执行 → 回读；支持 `--executor hid` 与屏幕变化反馈。
    - HID 固件（`src/firmware/hid_bridge`）：ESP32-S3 USB HID 鼠标/键盘，Wi-Fi TCP 命令通道，回复缓存、状态心跳、断链释放、看门狗与 type 预算；Mac 客户端 `scripts/hid_client.py`；模拟桥 `tests/e2e/mock_hid_bridge.py`。
    - 历史重写：清除全部旧文档与提交信息中的第三方项目署名，`LICENSE` 换为本项目 MIT。
    - 门禁：`assembleDebug`、`lintDebug` 通过；单元测试 16 passed；模板契约 389 passed / 1 skipped；`md_format --check` 一致；`py_compile` 通过。
- 未完成：
    - ESP32 固件未编译、未烧录：`arduino-cli` 可用，但 ESP32 core 3.3.12 下载过慢中止。待验证 USB 枚举、绝对 HID、断链释放与看门狗。
    - HID E2E 只跑过模拟桥，未接真实硬件。
    - 输入检测只采到 ADB 注入的 `TOUCHSCREEN`/`FINGER`；真实 HID 鼠标事件待采样。
    - NFC 实物碰卡、USB 首次枚举弹窗、重复拔插未验。
    - 中文输入：HID 固件只支持 ASCII。
    - Mac 决策闭环仍是原型，未做生产级编排与失败重试。
- 陷阱：
    - 根目录没有 `gradlew`，必须 `./src/gradlew -p src`。
    - `local.properties`、`secrets.h` 在 `src/` 下，仍在 `.gitignore` 内。
    - 重装取屏 App 后 Flyme 可能保留无障碍开关但服务未绑定；`tests/e2e/e2e_agent.py` 会自动重新绑定。
    - 测试 App 输入框必须保持 `importantForAutofill="no"`，否则 Bitwarden 弹窗会遮挡自动化。
    - 回归只操作 `com.aifei.testapp` 与系统界面，禁止触碰第三方 App。
    - 用户明确要求：未经要求不提交、不推送，改动留在工作区。
- 下一步：安装 ESP32 core 后编译并烧录固件；接真机验证 HID 输入；把 E2E 执行器从模拟桥切到真实固件；补齐中文输入与 NFC/USB 实物验收。
