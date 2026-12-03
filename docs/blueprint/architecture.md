# 架构

fei_bot 是 Android 取屏 + Mac 决策 + ESP32 HID 执行的混合手机助手。手机只负责采集和传输画面，操作全部由外接 HID 设备完成。最终目标是把观察、决策、记忆与语音交互全部收进手机 App：Mac 退居开发期调试与回归辅助角色，外部只保留 OpenAI 兼容 ASR 与多模态大模型两个接口。

## 分层

|层|位置|职责|
|---|---|---|
|取屏 App|`src/app`|无障碍服务截图，HTTPS 把 JPEG 发给配对的 Mac；NFC/USB 物理拉起后自检并自愈无障碍绑定，权限就绪时自动进入前台保活待命并交还屏幕；语音链路把 BLE 音频流重组解码为 WAV，交外部 ASR 转写并用系统离线 TTS 播报；端侧 Agent 在本地完成加密配置、任务记忆、第 0 层 Intent 直达、OpenAI 兼容多模态闭环与安全护栏|
|测试 App|`src/testapp`|常见手机能力的回归靶场：列表、表单、上传、相机、标签页、弹窗、WebView、媒体、画板、输入检测|
|ESP32-S3 合一固件|`src/firmware/hid_bridge`|USB 绝对 HID、BLE 多点直驱绝对触控 + 相对鼠标回退、私有 BLE 控制与音频服务。核心 0 负责采音、WakeNet9、VAD 和 ADPCM，核心 1 负责 HID。Wi-Fi TCP 由开发开关启用|
|Mac 编排|`scripts/`|画面接收端（`screen_receiver.py`）、HID 客户端（`hid_client.py`）、决策编排运行时（`agent_runtime.py`，观察复核、动作与回读、模型客户端分列 `agent_runtime_*.py`）与中文输入路由（`chinese_input.py`）|
|测试|`tests/`|`unit/` 离线单测；`e2e/` 设备回归（`test_testapp.py`、`run_regression.py`）、兼容入口（`e2e_agent.py`）、模拟桥（`mock_hid_bridge.py`）|
|模板工具链|`.repo_template/`|task 状态机、模板同步、hooks、契约测试|

## 数据流

1. 手机开启共享，无障碍服务默认按约 1 帧/秒截图；连续静止时自动拉长采集间隔并跳过重复编码上送（保留 3.5 秒保底心跳帧避免接收端 5 秒过期），画面变化后立即恢复正常帧率。
2. JPEG 经 HTTPS `POST /frame` 发到 Mac，接收端只在内存保留最近一帧；上送失败时按指数退避重连并更新界面状态，网络恢复后自动恢复发帧。接收端的 TLS 握手在连接线程执行，主循环继续接纳新连接；握手有超时与并发上限，失败或超时即释放连接。
3. Mac 读取最新帧，并用 `uiautomator` 读取当前活动窗口的控件树，交给 WorkBuddy 产出动作 JSON。
4. 动作下发前重新读取前台、锁屏与屏幕几何，与决策时不一致就丢弃旧动作；分段输入在点击与发送之间再复核一次。恢复用的 back 同样先复核。动作经 HID 协议下发给 ESP32（当前用 ADB 或模拟桥代替）；请求行上限 512 字节，参数需完整且越界即拒绝，`type` 文本按原样保留空白，超限或非法请求不产生 HID 报告。
5. 执行后只接受序号前进、且在动作完成后才到达接收端的新帧作为回读；无法证明新鲜时等待到超时并报告失败，不把动作前的缓存帧当作结果，形成「观察 → 决策 → 操作 → 回读」闭环。

控件提示取自当前活动窗口：系统窗口和测试 App 的独立对话框、BottomSheet 以当前可交互层为准，底层 Activity 的遮挡内容不会替代前景窗口。纯视觉模式仍读取控件树用于高风险拦截，但不注入模型上下文；控件树读取失败或为空时保守停止，不回退到旧控件或把变化当作未知。

坐标统一用 0..1000 归一化值，由执行端换算成屏幕像素或 HID 绝对坐标。

## 边界

- 取屏 App 不执行点击、输入或启动应用；这些能力已从 App 内移除。
- 新共享会话由取屏 App 的「开始共享画面」按钮授权；NFC（`aifei://wake`）与 USB 接入广播同样可拉起 App，并在前置权限（无障碍已绑定、已配对、通知已启用）齐备时免点击自动进入待命。权限缺失时停在引导界面，不自动退回后台，也不循环重试。
- 无障碍自愈：`WakeIntentRouter` 只识别物理唤醒 Intent；`AccessibilitySelfHeal` 读取 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` 判定服务是否已登记，服务未绑定且持有 `WRITE_SECURE_SETTINGS` 时刷新启用列表并重绑；无该权限或通知未启用时展示缺失项引导。重试由 `SelfHealRetryPolicy` 限次（3 次）与冷却（60 秒）约束，成功待命后计数清零。
- 自动待命以 `startForeground` 保活，通知保留「暂停/停止待命」入口；`canPerformGestures` 始终不声明，App 不执行手势。锁屏或熄屏时 `CaptureGate` 暂停取帧但保持待命会话，解锁后同一会话自动恢复取帧。
- 语音链路：`VoiceStreamAssembler` 校验 BLE 音频帧序号并解码 IMA ADPCM 为 16kHz 单声道 PCM，`WavEncoder` 封装标准 WAV；`AsrClient` 以 OpenAI 兼容 multipart 提交，`SpeechCoordinator` 在播报前后经 `MuteControl` 下发 ESP32 静音/恢复，异常路径必定释放。`MuteControl` / `TtsEngine` 是集成接缝，BLE GATT 音频与连接管理的具体绑定待 t034/t036 合入后在集成阶段核对。
- 回归只操作 `com.aifei.testapp` 与系统界面，不触碰第三方应用。
- Mac 编排按精确包名放行前台与 `open_app`：测试 App、桌面、状态栏、文件选择器、权限弹窗与系统设置；前缀相似的包一律拒绝。
- 文字输入只对测试 App 执行。系统界面上的 `input_text` 在点击目标控件前即被拒绝，ADB 与 HID 执行器各自复核目标包名。
- ESP32 仅在候选 TCP 会话完成认证后交接控制权。交接、活动 TCP 断开与 Wi-Fi 掉线均释放 HID 输入。USB 暂不可用时，恢复后先释放，再接受新控制端。
- BLE 构建模拟普通相对鼠标和键盘，手机独立配对，板子独立供电。BLE 断开或报告不可用时拒绝输入，恢复后先发中性报告。Mac 可在 BLE 未就绪时查询状态。
- ESP32 固件的绝对 HID 坐标是否被 Android 接受，需真机验证；不可用时改用相对鼠标模式。
- 语音经已配对手机的加密 BLE GATT 连接回传，保留手机系统音频路由。GPIO 4/5/6/7 分别接 I2S 和 PTT。板载 `model` 分区（自定义 6 MiB 布局）保存多套预训练 WakeNet9（当前打包 13 套无品牌名中英文常用词），运行时只对当前词持续推理。BLE 控制协议通过 `wake_list` 查询和 `wake_set <word-id>` 切换，候选模型加载且 NVS 落盘后才切换。静音指令结束录音并暂停唤醒，恢复指令或 15 秒保护超时后恢复；BLE 断开立即丢弃录音。每条音频数据通知携带一个可独立解码的 IMA ADPCM 块。
- 取屏 Bitmap 通过 `CaptureSink` 交接：截图超时或共享停止时，回调已创建但未交付的 Bitmap 由 `onCancellation` 释放；同一实例重复交付不再释放，所有权只移交一次；不同实例各自释放一次。成功交付后所有权经 `withCapturedScreenshot` 的 `consume` 块交给编码逻辑，块结束（含异常）即回收。
- App BLE 执行桥（`com.aifei.agent.bridge` / `.executor` / `.input`）：`BleGattTransport` 负责发现/绑定记忆、GATT 写入与通知回复、超时有上限重传、断连回调；`BleHidClient` 负责 `hello` 鉴权、编号指令、待发队列上限、状态能力读取（`statusInfo()` 解析 `mode` 与 `ble_abs`）与重连后 `reset` 释放；`PointerExecutor` 支持 `usb_abs` / `ble_abs` / `ble_rel` 三路径统一调度——有线优先 `usb_abs`，无线默认优先 `ble_abs` 直驱触控并在首轮经 `BleAbsProbe`（Android 真机由 `AndroidBleAbsProbe` 检查外接 `SOURCE_TOUCHSCREEN` 枚举与坐标范围）校验目标机型是否响应，若不支持则自动下发 `ble_mode rel` 回退至 `ble_rel` 相对鼠标归零步进并由 `SharedPrefsBlePointerPreferenceStore` 按设备持久化偏好；`AgentSettingsActivity` 保留「自动 / 强制绝对 / 强制相对」手动开关；每次路径切换均清空相对光标记忆并释放按下状态，防止未校准相对状态误当绝对盲点；`TextInputRouter` 采用免实体键盘四级文字输入路由（全程零外设 `type`/`Ctrl+V` 键盘指令）：(1) 优先无障碍节点直填完整中英文且零剪贴板污染；(2) 直填不可用时经 `TransientClipboardActivity` 写入剪贴板并交还焦点，在聚焦与软键盘稳定后重读最新输入框坐标并驱动外设长按，经 `AccessibilityService.windows`（配置启用 `canRetrieveWindowContent` 与 `flagRetrieveInteractiveWindows`，仍严禁 `canPerformGestures`，见 `d004`）定位「粘贴」气泡菜单由鼠标点击上屏，未出现菜单绝不盲点；(3) 页面自带数字盘时依次点击页面按键；(4) 仅对短英文/数字/常用符号点击屏幕软键盘兜底，超长或非短文本安全中止并提示用户。无实体回车键时，提交/确认优先点击页面按钮，其次点击可见软键盘右下角动作键。开发期回归脚本（`e2e_agent.py` / `chinese_input.py` / `mock_hid_bridge.py`）在 `status.keyboard=false` 纯鼠标模式下同步走免外设键盘通道。
- 双模坐标统一 0..1000 归一化：`usb_abs` 与 `ble_abs` 线性映射到 0..32767 直接下发 `tap`/`hold`/`swipe`；`ble_rel` 按开环步距表换算为有界 `move` 序列，纠偏阅读器缺失时不进入闭环。
- HID 编排手势与客户端（`tap`/长按/`swipe`）在启动时读取 `status.mode`：`abs` 直接下发绝对坐标手势；`rel` 通过 `RelativePointer` 自动换算为线性区相对移动序列（归零并追踪光标偏移）再执行点击、按住或拖动，以保留手机可见光标；未知或缺失模式直接报错拒绝启动。
- 双模固件（构建默认 `DUAL_MODE=1`、`ENABLE_KEYBOARD=0`、`ENABLE_BLE_TOUCH=1`）在同一镜像内启用 USB 绝对指针、BLE 多点直驱触控屏（Report ID 4，`Contact Count Maximum=2` 触发 MT Protocol B 避免水平滑动丢失不变轴，见 `d003`）、BLE 相对鼠标（Report ID 2，置于 `Consumer Control` 应用集合内嵌 `Mouse` 物理集合以避免 Linux `hid-multitouch` 吞掉相对指针，见 `d003`）及返回/回桌面功能键（Consumer Control，Report ID 3）。默认不注册实体键盘描述符，BLE 广播外观使用 `BLE_APPEARANCE_HID_MOUSE`（`0x03C2`），确保常连手机时搜狗等屏幕软键盘正常弹出且不出现外接物理键盘提示条（见 `d002`）。`status` 显式汇报 `"mode"`（`usb_abs` / `ble_abs` / `ble_rel`）、`"ble_abs":true` 与 `"keyboard":false`；收到 `type`/`key` 立即返回 `err keyboard disabled` 且不发送报告，断连、急停或路径热切换立即释放触摸、鼠标与功能键。可选编译开关 `ENABLE_KEYBOARD=1` 保留作临时键盘后备与 Mac 单模调试兼容。运行时按 OTG 挂载就绪态与 `ble_mode abs|rel` 指令路由：OTG 挂载优先 `usb_abs`，拔线后已订阅直驱触控报告时优先 `ble_abs`（支持无归零直点、长按与平滑滑动），未订阅时相对鼠标照常就绪，切回 `ble_rel` 时拒绝绝对跳转、仅执行有界分段相对移动与功能键。BLE GATT 私有服务复用编号指令语义，强制 `hello <HID_TOKEN>` 加密会话、512 字节帧上限与参数校验。急停可在长按或滑动等待回复期间单独发出，固件鉴权后中止手势并释放输入。手机端给复合手势保持同一取消代次，ATT 发送前复核；支持路径保护的固件逐步校验预期模式，避免已校准的相对动作因插拔误发为有线点击。Mac 编排使用的 `abs`/`rel` 单模构建由 `DUAL_MODE=0 ENABLE_WIFI_DEBUG=1` 启用，避免旧执行器误判新状态字段。真机 USB/BLE 插拔共存验收见 `docs/pending/p033_t033_dual_mode_device_verify.md`。
- 编排启动按所有权清理：HID 连接与自启接收端由 `execute_goal` 拥有，任一启动或就绪阶段失败都回收；单项清理失败不阻断其余资源，原始失败保持可见，借用中已运行的接收端不终止。`HidBridge.connect` 在握手异常时关闭已创建的 socket 与 reader。

## 端侧自承载闭环

`src/app/agent` 把编排从 Mac 迁到手机：

- `LocalAgentStore` 用 `AndroidKeystoreSecretStore`（AES-GCM + Android Keystore）保存 ASR/VLM API Key 与外设鉴权口令（`hid_token`），普通 SharedPreferences 只存非敏感字段（含所选板载唤醒词）；任务历史按条数与天数裁剪，缓存帧按天数清理。
- `LocalAgentRuntime` 实现「状态检查 → 第 0 层 `IntentFastPath` 直达 → 按需取帧 → `VlmClient` 决策 → 前台/风险复核 → 执行 → 按需等新帧回读」状态机。决策必须带当前帧序号，执行后拿不到更新帧即以 `blocked_stale` 停止，绝不把动作前旧帧当结果。
- 独立待命与按需取屏省电（`t041`）：`MainActivity` 默认以「脱离电脑独立助手」为主入口（无需电脑配对、无需 Wi-Fi，原 Mac 画面共享收折为可选开发调试区）；NFC/USB 物理唤醒在本地模型配置就绪时直接调用 `AiFeiAccessibilityService.startStandaloneStandby()` 进入前台保活待命并退回后台交还屏幕。独立待命空闲期不启动任何定时截图协程（严守零轮询截图）；仅在本地任务步内经 `OnDemandFrameSource` 按需调用 `captureOnDemandShot()` 实时截取单帧（内置 `>=360ms` 节拍及限频码 `3` 有界退避重试，见 `d005`），并经 `AccessibilityUiObserver` 实时读取当前活动窗口包名、控件摘要、密码框与防截屏受保护状态；任务结束或急停后立即恢复零截图休眠。
- 生产入口全模块总装（`StandaloneAgentHost` / `PeripheralActuator`）：将 `LocalAgentController` 与真实 `BleBridgeSession` / `PointerExecutor` / 免键盘四级 `TextInputRouter`（`t044`）及 `AgentStopHub` 全局急停绑定；`AndroidManifest.xml` 声明标准 `<queries>`（`ACTION_MAIN`/`CATEGORY_LAUNCHER`）以支持 Android 11+ 应用拉起，并注册通知栏 `HardStopReceiver`（点按设置页或通知栏急停即取消在途请求并向已连接外设下发 `reset`）；`AgentSettingsActivity` 提供外设连接态、加密口令保存与板载唤醒词（`wake_list` / `wake_set`）下拉切换。
- `RiskGuard` 与日常/测试双模式围栏（`t042`）：`AgentScopeMode` 提供「日常使用模式（`DAILY`，默认）」与「开发测试模式（`DEV_TEST`）」并在设置页可切；日常模式允许操作常规第三方应用，仍强制守住锁屏、`FLAG_SECURE`、密码框与支付/转账/密码/删除等高风险关键词；开发测试模式严格锁定只放行系统界面与 `com.aifei.testapp`（自动化回归入口强制启用），防止自动化测试触碰第三方账号。
- 端侧语音交互闭环（`StandaloneVoiceRuntime` / `VoiceDialogCoordinator` / `BleVoiceGatt`，`t042`）：`BleGattTransport` 同连接订阅固件语音服务（`e6e2f001`）音频通知并经 `attWriteLock` 串行发送单字节语音控制（`'m'` 静音、`'u'` 解除静音、`'l'` 免唤醒续听 6s 窗口）；`FilteredVoiceFeedback` 默认对执行中间步骤静音（设置页可开「执行步骤语音提示」），完成、受阻、高风险暂停与提问始终走系统离线中文 TTS；`SpeechCoordinator` 在 `UtteranceProgressListener.onDone` 后内置 `220ms` 扬声器尾音防回声保护窗（见 `d006`）再按严格 FIFO 顺序解除静音并发送 `'l'` 开启免唤醒续听，收到口头回答后合并上下文续跑（上限 3 轮），续听超时无语音安静退回待命，任意阶段识别到取消/停止口令即触发 `AgentStopHub.hardStop()` 释放外设并取消播报。真机脱离电脑接麦长链路与其余历史真机抽查挂账见 `docs/pending/p034_t034_device_audio_verify.md`、`docs/pending/p035_app_voice_device_verification.md` 与 `docs/pending/p037_t038_offline_mac_free_agent_verify.md`。
