# 架构

fei_bot 当前以「脱离电脑的端侧随身语音 AI 助手」为默认生产形态：手机 App 在本机完成按需无障碍看屏、状态/历史/偏好加密持久化、意图直达、多模态模型决策、安全护栏与离线语音交互，所有触控/指针动作经 BLE/USB 下发 ESP32-S3 单板外设硬件执行，外部仅连接用户配置的 OpenAI 兼容 ASR 与多模态大模型接口。开发期同时保留可选的「Mac 画面共享与自动化回归」拓扑，Mac 仅承担研发调试、固件构建与测试靶场回归辅助。

## 分层

|层|位置|职责|
|---|---|---|
|手机端 App|`src/app`|默认独立助手形态：NFC/USB 物理拉起后自检并自愈无障碍绑定，进入零轮询独立待命；任务期按需无障碍取帧与读窗口，经 `LocalAgentRuntime` / `StandaloneAgentHost` 完成端侧加密存储、第 0 层 Intent 直达、VLM 决策、安全护栏、`PeripheralActuator` 外设执行与免键盘文字输入，以及 `StandaloneVoiceRuntime` 语音收发与离线中文 TTS 播报；开发调试区可选开启 HTTPS 画面推流供 Mac 回归|
|测试 App|`src/testapp`|常见手机能力的回归靶场：列表、表单、上传、相机、标签页、弹窗、WebView、媒体、画板、输入检测|
|ESP32-S3 合一固件|`src/firmware/hid_bridge`|USB Digitizer 多点直驱触控屏与独立滚轮通道、BLE 多点直驱绝对触控 + 相对鼠标回退、私有 BLE 控制与音频服务。核心 0 负责采音、WakeNet9、VAD 和 ADPCM，核心 1 负责 HID。Wi-Fi TCP 由开发开关启用|
|Mac 编排|`scripts/`|画面接收端（`screen_receiver.py`）、HID 客户端（`hid_client.py`）、决策编排运行时（`agent_runtime.py`，仅暴露编排循环；常量/配置、观察复核、动作与回读、模型客户端分别从 `agent_runtime_common.py` / `agent_runtime_observation.py` / `agent_runtime_action.py` / `agent_runtime_model.py` 直接导入）与中文输入路由（`chinese_input.py`）|
|测试|`tests/`|`unit/` 离线单测；`e2e/` 设备回归（`test_testapp.py`、`run_regression.py`）、设备编排入口（`e2e_agent.py`）、共享 ADB 层（`adb_common.py`）与模拟桥（`mock_hid_bridge.py`）|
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

- 手机 App 严禁声明 `canPerformGestures`，绝不经无障碍手势直接注入触控。开发期 Mac 画面共享模式仅采集并上送画面；生产独立助手模式下，由 `PeripheralActuator` 经 ESP32 硬件外设执行点击/长按/滑动、经免键盘四级路由完成文字输入，并按当前运行模式围栏（`DAILY` / `DEV_TEST`）由手机拉起许可应用；自动化回归只操作 `com.aifei.testapp` 与系统界面。
- 新共享会话由取屏 App 的「开始共享画面」按钮授权；NFC（`aifei://wake`）与 USB 接入广播同样可拉起 App，并在前置权限（无障碍已绑定、已配对、通知已启用）齐备时免点击自动进入待命。权限缺失时停在引导界面，不自动退回后台，也不循环重试。
- 无障碍自愈：`WakeIntentRouter` 只识别物理唤醒 Intent；`AccessibilitySelfHeal` 读取 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` 判定服务是否已登记，服务未绑定且持有 `WRITE_SECURE_SETTINGS` 时刷新启用列表并重绑；无该权限或通知未启用时展示缺失项引导。重试由 `SelfHealRetryPolicy` 限次（3 次）与冷却（60 秒）约束，成功待命后计数清零。
- 自动待命以 `startForeground` 保活，通知保留「暂停/停止待命」入口；`canPerformGestures` 始终不声明，App 不执行手势。锁屏或熄屏时 `CaptureGate` 暂停取帧但保持待命会话，解锁后同一会话自动恢复取帧。
- 语音链路：`StandaloneAgentHost` 将 `BleGattTransport.onAudioPacket` 与语音控制特征绑定到 `StandaloneVoiceRuntime` 与 `VoiceDialogCoordinator`；`VoiceStreamAssembler` 校验 BLE 音频帧序号并解码 IMA ADPCM 为 16kHz 单声道 PCM，`WavEncoder` 封装标准 WAV；`AsrClient` 复用单个 `OkHttpClient` 以 OpenAI 兼容 multipart 提交并接入会话取消生命周期；`OfflineTtsEngine` 仅选择已安装且不依赖网络的离线中文 `Voice`；`SpeechCoordinator` 在确认外设静音（`'m'`）后才开始播报，完成后经 220ms 尾音保护窗确认解除静音（`'u'`），异常与取消路径必定释放。
- 回归只操作 `com.aifei.testapp` 与系统界面，不触碰第三方应用。
- Mac 编排按精确包名放行前台与 `open_app`：测试 App、桌面、状态栏、文件选择器、权限弹窗与系统设置；前缀相似的包一律拒绝。
- 文字输入只对测试 App 执行。系统界面上的 `input_text` 在点击目标控件前即被拒绝，ADB 与 HID 执行器各自复核目标包名。
- ESP32 仅在候选 TCP 会话完成认证后交接控制权。交接、活动 TCP 断开与 Wi-Fi 掉线均释放 HID 输入。
- ESP32 蓝牙配对安全窗与受控重绑定（`t050`）：`BleHid` 通过纯政策头 `pairing_window.h`（`PairingWindow` / `PairingResetButton`）与 NVS `"phone"` 强约束主人唯一性——未绑定时通电起开放 180 秒（`180000ms`）配对窗口，超时后停止可被陌生设备接入的广播并拒绝任何未绑定连接/加密尝试；首个加密且已绑定设备登记为主人后立即锁闭窗口并持久豁免主人断连重连，非主人设备均在建连/身份核验阶段断开并清理未经授权的 bond；同时由主循环 `BleHid::service()` 监管广播自恢复，防止异常断连或控制器抢占后配对广播静默中断。`status` 新增 `ble_paired`、`pairing_window_open` 与 `pairing_window_remaining_sec`；只有已鉴权 `unpair` 控制指令或空闲状态下物理按键长按 8 秒（与语音唤醒/录音互斥）才执行释放输入、断开控制链路、清空 NVS 与 BLE 绑定并重开 180 秒配对窗；Android 端 `BleHidClient`、`StandaloneAgentHost` 与 `AgentSettingsActivity` 同步解析配对态并暴露受控解绑入口。
- 魅族 20 已真机验证原生接受 ESP32 合一固件的 BLE 多点直驱绝对触控（`SOURCE_TOUCHSCREEN`、`INPUT_PROP_DIRECT`、落点误差 `<= 1 px`，见 `d003`）；对不兼容蓝牙绝对触控的 Android 机型，端侧首轮探测自动切换 `ble_mode rel` 回退至蓝牙相对鼠标。
- 语音经已配对手机的加密 BLE GATT 连接回传，保留手机系统音频路由。GPIO 4/5/6/7 分别接 I2S 和 PTT。板载 `model` 分区（自定义 6 MiB 布局）保存多套预训练 WakeNet9（当前打包 13 套无品牌名中英文常用词），运行时只对当前词持续推理。BLE 控制协议通过 `wake_list` 查询和 `wake_set <word-id>` 切换，候选模型加载且 NVS 落盘后才切换；空词表或读取失败由手机端显式报错，不以内置列表覆盖。静音指令结束录音并暂停唤醒，恢复指令或 15 秒保护超时后恢复；BLE 断开立即丢弃录音。每条音频数据通知携带一个可独立解码的 IMA ADPCM 块。
- 取屏 Bitmap 通过 `CaptureSink` 交接：截图超时或共享停止时，回调已创建但未交付的 Bitmap 由 `onCancellation` 释放；同一实例重复交付不再释放，所有权只移交一次；不同实例各自释放一次。成功交付后所有权经 `withCapturedScreenshot` 的 `consume` 块交给编码逻辑，块结束（含异常）即回收。
- App BLE 执行桥（`com.aifei.agent.bridge` / `.executor` / `.input`）：`BleGattTransport` 负责发现/绑定记忆、记录当前已连接外设身份、GATT 写入与通知回复、超时有上限重传、断连回调；`BleHidClient` 负责 `hello` 鉴权、编号指令、待发队列上限、基于 `JSONObject` 的严格状态解析（`statusInfo()` 要求统一三路径 `mode` 及显式布尔 `ble_abs`/`path_guard`/`keyboard`）与重连后 `reset` 释放；`PointerExecutor` 支持 `usb_abs` / `ble_abs` / `ble_rel` 三路径统一调度——强制要求固件 `path_guard=true` 并以 `in_mode` 下发每步指针指令，有线优先 `usb_abs`，无线默认优先 `ble_abs` 直驱触控并在首轮经 `AndroidBleAbsProbe` 结合当前已连接外设身份核验系统外接直驱触控屏枚举，若不支持则自动下发 `ble_mode rel` 回退至 `ble_rel` 相对鼠标并按「手机型号 + 外设地址」持久化偏好；`AgentSettingsActivity` 保留「自动 / 强制绝对 / 强制相对」手动开关；每次路径切换或屏幕尺寸/旋转变化均清空相对光标记忆并调用固件 `home` 归零，不保留未接线的闭环光标纠偏；`TextInputRouter` 采用免实体键盘四级文字输入路由（全程零外设 `type`/`Ctrl+V` 键盘指令）：(1) 优先无障碍节点直填完整中英文且零剪贴板污染；(2) 直填不可用时经 `TransientClipboardActivity` 写入剪贴板并交还焦点，在聚焦与软键盘稳定后重读最新输入框坐标并驱动外设长按，经 `AccessibilityService.windows`（配置启用 `canRetrieveWindowContent` 与 `flagRetrieveInteractiveWindows`，仍严禁 `canPerformGestures`，见 `d004`）定位「粘贴」气泡菜单由鼠标点击上屏，未出现菜单绝不盲点；(3) 页面自带数字盘时依次点击页面按键；(4) 仅对短英文/数字/常用符号点击屏幕软键盘兜底，超长或非短文本安全中止并提示用户。无实体回车键时，提交/确认优先点击页面按钮，其次点击可见软键盘右下角动作键。开发期回归脚本（`e2e_agent.py` / `chinese_input.py` / `mock_hid_bridge.py`）在 `status.keyboard=false` 纯鼠标模式下同步走免外设键盘通道。
- 双模坐标统一 0..1000 归一化：`usb_abs` 与 `ble_abs` 线性映射到 0..32767 直接下发 `in_mode <path> tap|hold|swipe`；`ble_rel` 读取当前真实显示几何并经固件 `home` 归零与有界 `move` 序列执行。
- Mac HID 客户端与 E2E 执行器（`scripts/hid_client.py`、`tests/e2e/e2e_agent.py`）共享同一三路径状态解析器 `parse_hid_status`：每次手势前刷新 `status.mode`（`usb_abs` / `ble_abs` / `ble_rel`）、`path_guard=true` 与 `keyboard`；路径变化立即失效相对光标状态；`usb_abs`/`ble_abs` 下发 `in_mode <path> tap|hold|swipe`，`ble_rel` 使用 `RelativePointer` 经固件 `in_mode ble_rel home` 归零与有界相对移动执行；旧模式名、未知模式或缺失能力字段一律拒绝。
- 单一合一纯指针固件（`src/firmware/hid_bridge`，移除全部旧单模与实体键盘编译开关）在同一镜像内固定启用 USB HID Digitizer 多点直驱触控屏（Report ID 10，`Contact Count Maximum=2` 经 Feature Report ID 11 上报触发直驱触控屏语义；垂直滚轮 Report ID 12 置于独立 `Consumer Control` 应用集合内嵌 `Mouse` 物理集合中，避免主触控屏在 `EventHub` 中被归类为 `ROTARY_ENCODER` 并维持 `-keyb/v/h`，见 `d007`）、BLE 多点直驱触控屏（Report ID 4，`Contact Count Maximum=2` 触发 MT Protocol B 避免水平滑动丢失不变轴，见 `d003`）、BLE 相对鼠标（Report ID 2，置于 `Consumer Control` 应用集合内嵌 `Mouse` 物理集合以避免 Linux `hid-multitouch` 吞掉相对指针，见 `d003`）及返回/回桌面功能键（Consumer Control，Report ID 3），始终以 `BLE_APPEARANCE_HID_MOUSE`（`0x03C2`）广播，绝不注册实体键盘描述符，确保常连手机时搜狗等屏幕软键盘正常弹出且不出现外接物理键盘提示条（见 `d002`）；临时独立蓝牙键盘仅作为长期规格中按实测需求再验证的后备预案，不编入本固件。`status` 固定汇报 `"mode"`（`usb_abs` / `ble_abs` / `ble_rel`）、`"ble_abs":true`、`"path_guard":true` 与 `"keyboard":false`；收到 `type`/`key` 立即返回 `err keyboard disabled` 且不发送报告，断连、急停或路径热切换立即释放触摸、鼠标与功能键。运行时按 OTG 挂载就绪态与 `ble_mode abs|rel` 指令路由：OTG 挂载优先 `usb_abs`，拔线后已订阅直驱触控报告时优先 `ble_abs`（支持无归零直点、长按与平滑滑动），未订阅时相对鼠标照常就绪，切回 `ble_rel` 时拒绝绝对跳转、仅执行由同一节流调度器驱动的 `home`/`move`/`flick` 与功能键。BLE GATT 私有服务与可选 `ENABLE_WIFI_DEBUG=1` 调试 TCP 共用同一编号指令与 `in_mode` 路径保护校验，强制 `hello <HID_TOKEN>` 会话、512 字节帧上限与参数校验；急停可在长按或滑动等待回复期间单独发出，固件鉴权后中止手势并释放输入。真机 USB/BLE 插拔共存验收见 `docs/pending/p033_t033_dual_mode_device_verify.md`。
- 编排启动按所有权清理：HID 连接与自启接收端由 `execute_goal` 拥有，任一启动或就绪阶段失败都回收；单项清理失败不阻断其余资源，原始失败保持可见，借用中已运行的接收端不终止。`HidBridge.connect` 在握手异常时关闭已创建的 socket 与 reader。

## 端侧自承载闭环

`src/app/agent` 把编排从 Mac 迁到手机：

- `LocalAgentStore` 将端侧设置、密钥、任务历史、偏好记忆和调试配对保存为单个带版本的 AES-GCM 快照，由 Android Keystore 密钥保护。旧数据经全量解析，加密快照原子提交并回读后才清理旧值。损坏数据保留供恢复。任务历史按数量和天数裁剪，任务截图在内存处理。板载唤醒词由 NVS 保存，App 从外设读取当前选择。
- `LocalAgentRuntime` / `ActionChaining` 实现「状态检查 → 第 0 层 `IntentFastPath` 直达 → 按需取帧 → `VlmClient` / `ActionParser` 决策（支持单步 `action` 与单轮最多 4 步 `actions` 有界确定性连发，`>4` 步拒绝/截断） → 帧序号与前台/风险/聚焦逐 step 实时复核 → `ActionGuardrailState` 门禁 → 执行 → 按需等新帧回读」状态机。视觉请求携带真实屏幕宽高（`screenWidth`/`screenHeight`）、当次帧序号、上一步动作摘要与「画面是否变化」标记，系统提示按 `scopeMode`（`DAILY`/`DEV_TEST`）同步切换并在日常模式注入超级应用防坑规范（开屏弹窗点外侧 `×`/跳过、列表卡片点中部避开店名/头像、权限弹窗默认拒授、普通列表短滑与短视频流长滑区分）；缺少或错配帧序号的非风险决策在执行前一律以 `blocked_stale` 阻断，执行后拿不到更新帧同样以 `blocked_stale` 停止，绝不把动作前旧帧当结果；连发序列从第 2 步起若发生前台包名跳变或 `Type` 前未获聚焦，立即中止本轮剩余步骤并重取新帧重入下一轮决策，命中高风险/锁屏/急停/执行失败立即终态停止。
- 端侧硬护栏与防呆门禁（`RiskGuard` / `ActionGuardrailState` / `CallScreenDetector`）：仅基于无障碍窗口与节点特征判定（不增加敏感通话权限），发现全屏来电界面立即暂停并提示本人处理来电；检测到顶栏来电悬浮横幅时禁止点击或划入横幅区域；前台落回本助手自身应用（`com.aifei.agent`）时拦截自身点击/输入动作，仅放行 `home`、`launch` 切往目标应用与 `finish`；点击「发送 / 提交 / 发布 / 确认」类控件或执行输入后提交动作前核验文本路由器回执与活动窗口非空状态，未上屏即阻断并反馈原因供重填（无可读编辑节点画布仅凭成功回执放行），并结合控件标签与紧跟输入后的同坐标短窗判定拦截连续重复发送。
- 端侧按需缩图与自适应快等（`ScreenshotScalePolicy` / `PeripheralActuator` / `AccessibilityUiObserver`，`t052`）：端侧 `captureOnDemandShot` 按配置短边上限（`captureMaxShortSide`，默认 `720px`，范围 `480..1080px`、推荐 `540..720px`，小尺寸原图不放大）等比压缩图像并保留原始屏幕宽高供 `0..1000` 归一化坐标零偏移映射；开发期 Mac 画面共享（`encodeBitmapForMacShare`）保持长边 `1600px` 清晰度不变。`AgentAction.Wait` 经 `waitAdaptively` 以 `100ms` 短片轮询 `AccessibilityUiObserver.contentSignature()` 与 `HardStopController`，画面实质更新或急停时立即提前返回，静止时不超过请求等待上限。
- 手动与语音任务入口统一经 `StandaloneAgentHost.runManagedGoal` 共用同一初始化、配置校验、任务互斥、急停复位与外设自动建连门禁；`LocalAgentController` 复用宿主共享的 `OkHttpClient` 与单一 `VlmClient`，所有急停入口统一经 `AgentStopHub` 取消在途 VLM/ASR 请求并释放外设。
- 独立待命与按需取屏省电（`t041`）：`MainActivity` 默认以「脱离电脑独立助手」为主入口（无需电脑配对、无需 Wi-Fi，原 Mac 画面共享收折为可选开发调试区）；NFC/USB 物理唤醒在本地模型配置就绪时直接调用 `AiFeiAccessibilityService.startStandaloneStandby()` 进入前台保活待命并退回后台交还屏幕。独立待命空闲期不启动任何定时截图协程（严守零轮询截图）；仅在本地任务步内经 `OnDemandFrameSource` 按需调用 `captureOnDemandShot()` 实时截取单帧（内置 `>=360ms` 节拍及限频码 `3` 有界退避重试，见 `d005`），并经 `AccessibilityUiObserver` 实时读取当前活动窗口包名、控件摘要、密码框与防截屏受保护状态；任务结束或急停后立即恢复零截图休眠。
- 生产入口全模块总装（`StandaloneAgentHost` / `PeripheralActuator`）：将 `LocalAgentController` 与真实 `BleBridgeSession` / `PointerExecutor` / 免键盘四级 `TextInputRouter`（`t044`）及 `AgentStopHub` 全局急停绑定；`AndroidManifest.xml` 声明标准 `<queries>`（`ACTION_MAIN`/`CATEGORY_LAUNCHER`）以支持 Android 11+ 应用拉起，并注册通知栏 `HardStopReceiver`（点按设置页或通知栏急停即取消在途请求并向已连接外设下发 `reset`）；`AgentSettingsActivity` 提供外设连接态、加密口令保存与板载唤醒词（`wake_list` / `wake_set`）下拉切换。
- `RiskGuard` 与日常/测试双模式围栏（`t042`）：`AgentScopeMode` 提供「日常使用模式（`DAILY`，默认）」与「开发测试模式（`DEV_TEST`）」并在设置页可切；日常模式允许操作常规第三方应用，仍强制守住锁屏、`FLAG_SECURE`、密码框与支付/转账/密码/删除等高风险关键词；开发测试模式严格锁定只放行系统界面与 `com.aifei.testapp`（自动化回归入口强制启用），防止自动化测试触碰第三方账号。
- 端侧语音交互闭环（`StandaloneVoiceRuntime` / `VoiceDialogCoordinator` / `BleVoiceGatt`，`t042`）：`BleGattTransport` 同连接订阅固件语音服务（`e6e2f001`）音频通知并经 `attWriteLock` 串行发送单字节语音控制（`'m'` 静音、`'u'` 解除静音、`'l'` 免唤醒续听 6s 窗口）；`FilteredVoiceFeedback` 默认对执行中间步骤静音（设置页可开「执行步骤语音提示」），完成、受阻、高风险暂停与提问始终走系统离线中文 TTS；`SpeechCoordinator` 在 `UtteranceProgressListener.onDone` 后内置 `220ms` 扬声器尾音防回声保护窗（见 `d006`）再按严格 FIFO 顺序解除静音并发送 `'l'` 开启免唤醒续听，收到口头回答后合并上下文续跑（上限 3 轮），续听超时无语音安静退回待命，任意阶段识别到取消/停止口令即触发 `AgentStopHub.hardStop()` 释放外设并取消播报。真机脱离电脑接麦长链路与其余历史真机抽查挂账见 `docs/pending/p034_t034_device_audio_verify.md`、`docs/pending/p035_app_voice_device_verification.md` 与 `docs/pending/p037_t038_offline_mac_free_agent_verify.md`。
- 手机端 BLE OTA 无线固件升级与双槽回滚（`t056`）：固件侧复用 `partitions.csv` 的双 3 MiB 应用槽（`app0`/`app1`/`otadata`），新增加密私有 GATT OTA 服务 `b2fe0000-...`（写特征 `b2fe0001` 与窗口确认通知 `b2fe0002`）及 `ota_info` / `ota_begin` / `ota_end` / `ota_abort` 控制命令，仅对已鉴权加密 `ownerLink` 开放，写入期间释放 HID 并阻断普通输入、暂停核心 0 语音采集推理，整包 SHA-256 与 ESP-IDF 镜像头校验全部通过后才切换启动分区且绝不擦写 `nvs` 与 `model`；固件通过覆盖 `verifyRollbackLater()` 将 Bootloader 状态确认延迟到外设与语音子系统自检稳定后调用 `esp_ota_mark_app_valid_cancel_rollback()`，失败即自动硬件回滚并通过 NVS 与 `esp_ota_get_last_invalid_partition()` 上报异常槽位。手机端由 `OtaImageValidator`、`BleOtaClient`（496 B 分块配合 4096 B 窗口确认 `WRITE_TYPE_NO_RESPONSE`）、`StandaloneAgentHost`（升级/AI 任务互斥、启动前闲置会话自动续签、关闭自重连避免重启竞态、`pending_verify` 轮询与二次重启捕捉）及 `AgentSettingsActivity` 构成用户显式触发升级闭环。
