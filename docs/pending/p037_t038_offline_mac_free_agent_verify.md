---
pid: "p037"
slug: "t038_offline_mac_free_agent_verify"
status: "todo"
---
# p037 t038 脱离 Mac 端侧 Agent 全链路真机验收

- 来源：t038 AC-004；执行期魅族 20 与 ESP32 板被其它会话占用，按用户硬约束本 task 只做离线部分（`t036` 集成接缝亦待设备空闲后对齐）。
- 内容：设备空闲且 `t036` 合入后，断开 Mac（不启动任何 PC 脚本与 Wi-Fi 接收端），用已供电 ESP32-S3 + 硅麦在魅族 20 上跑至少 2 个端到端闭环：(1) 测试 App 多步表单/列表操作与中文输入；(2) 通过系统 Intent 或桌面打开应用并返回。逐项记录语音发起、第 0 层直达、VLM 视觉执行、新帧回读、离线 TTS 播报完成，以及微信/媒体声音并发时是否冲突；同时核对 `t036` 的 HID 执行与中文输入接缝、`AgentStopHub` 安装的真实 `HidControl` 在硬急停时释放全部按键。
- 2026-12-02 真机记录：最新 `t036`/`t037`/`t038` 代码已随 `:app:assembleDebug` 构建并安装到魅族 20；同一设备上确定性回归 11/11 通过；NFC 意图模拟唤醒后 App 可自动取帧（180540 字节 JPEG）。
- 2026-12-03T01:05:37+08:00 补充：独立 BLE GATT/HID 链路已由手机 debug 入口走通，见 `p036`。生产入口仍没有装配 `LocalAgentController`、`VoiceBridge`，也未调用 `AgentStopHub.installHid()` 接上真实执行器。
- 2026-12-03T10:19:26+08:00 t041/t042 生产总装与真机复验补记：`StandaloneAgentHost`、`StandaloneVoiceRuntime`、`PeripheralActuator`、`OnDemandFrameSource`、`AccessibilityUiObserver`、`AgentScopeMode`（日常默认/开发测试双模式）及 `AgentStopHub.installHid()` 已全部在生产入口完成总装并合入本地 `main`（`690c5f2`）；魅族 20 脱离电脑（无配对文件、无 `screen_receiver.py`）已实测 62 秒空闲待命零截图（`captures=0->0`）、7 步含中文「你好，独立助手」上屏与滑动、任务后恢复零截图、`HardStopReceiver` 42–56ms 硬急停释放按键、离线中文 TTS（`d006`）与同连接加密 BLE `'m'`→`'u'`→`'l'` 全通、`test_testapp.py` 11/11 通过。同步承接 `t042_code_f007`（minor：动作执行中急停优先判 `stop.isStopped()`）。
- 2026-12-03T10:41:00+08:00 纯代码细化闭环：已落地 `t042_code_f007`（`LocalAgentRuntime.run()` 在决策返回后、动作执行 `!result.ok` 分支及 `runFastPath` 优先判定 `stop.isStopped()` 返回 `STATUS_STOPPED`，不再误报「任务受阻：已急停」，并新增 `VoiceDialogCoordinatorTest` 回归单测），全量门禁与魅族 20 回归全绿。
- 未完成：INMP441 物理硅麦到货且独立供电 + 填入外部 ASR/VLM Key 后的真机人声唤醒发起、多轮免唤醒口头续答、日常模式下真实第三方应用人工现场验证、微信/媒体并发。继续挂账。
- 处理：未开；离线实现已随主线合入，真机全链路待补。
