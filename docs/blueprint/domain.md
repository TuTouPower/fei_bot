# 领域

## 术语

|术语|含义|
|---|---|
|取屏|手机通过无障碍服务截图，编码成 JPEG|
|配对文件|Mac 接收端生成的 JSON，含 URL、Token 与自签证书；手机导入后才能发帧|
|帧|一张 JPEG 与原始屏幕尺寸，接收端只在内存保留最近一帧|
|共享|取屏 App 的传输会话；开始后约 1 帧/秒上送，锁屏或熄屏暂停|
|拉起|由 NFC 或 USB 配件打开取屏 App。前置权限齐备时自动进入待命并交还屏幕，否则停在引导界面|
|语音会话|ESP32 外接麦采集的一次完整 utterance：BLE 音频帧 → IMA ADPCM 解码 → 16kHz/16-bit 单声道 PCM → WAV → 外部 ASR 转写|
|音频帧|BLE GATT 上传的压缩分包，含连续序号与 ADPCM 载荷；乱序、空段、溢出或超时整段丢弃，不污染下一次会话|
|ASR 接口|OpenAI 兼容 `POST /v1/audio/transcriptions`，multipart 提交 WAV、模型与语言；配置缺失、非 2xx、超时、空文本映射为可区分错误|
|半双工静音|TTS 播报前经 `MuteControl` 关闭 ESP32 麦克风，播报完成/失败/取消均保证恢复监听，异常路径不永久静音|
|执行器|真正发出点击/滑动/输入的一端；当前是 ADB 或模拟桥，目标是 ESP32|
|HID 桥|ESP32-S3 固件，作为 Android 的 USB 鼠标和键盘|
|归一化坐标|0..1000 的相对坐标，执行端换算成像素或 HID 绝对坐标|
|动作|模型输出的一步操作：tap、swipe、input_text、open_app、finish 等|
|回读|动作执行后重新取帧，供模型确认效果|
|测试 App|`src/testapp`，常见手机能力的回归靶场，不是业务 App|
|能力回归|`tests/e2e/test_testapp.py` 验证网页弹窗、媒体实际播放完成、画廊换页、高级列表操作与首页入口可见性；相机与普通列表只检查首页入口可见。`tests/e2e/run_regression.py` 验证多步长任务与纯视觉模式|
|中文输入策略|`scripts/chinese_input.py` 按字符集路由：纯 ASCII 走快速 `type` 路径；含中文或中文标点时按策略分段（`testapp_broadcast`、`segmented_ime` 或 `ime_pinyin` 拼音上屏），不再直接拒绝|

## 角色

|角色|职责|
|---|---|
|手机 App|采集画面；在本地完成加密配置、任务记忆、意图直达、多模态决策、安全复核、语音播报与硬急停；通过 BLE HID 执行操作|
|Mac|开发期调试与回归辅助：接收画面、调用 WorkBuddy、跑 HID 客户端与端到端测试；最终产品不依赖 Mac|
|ESP32|执行点击、滑动、输入；不做决策|

## 边界

- 手机不执行操作，操作能力已从取屏 App 移除（由独立执行端经 BLE HID 完成）。
- 端侧 Agent 的 API Key 只经 Android Keystore 加密后落盘，普通 SharedPreferences 与日志不出现明文；任务历史与截图缓存按容量/天数自动清理。
- 语音反馈只用系统自带离线 TTS；外部云服务仅 OpenAI 兼容 ASR，不引入私有语音后端。
- 语音会话期间本地音频仅按单次会话暂留，转写完成或丢弃后立即清理；不接管手机内置麦克风与蓝牙耳机 HFP/SCO。
- 回归只碰测试 App 与系统界面，不碰第三方应用。
- 支付、转账、密码、删除等高风险动作必须停下。
